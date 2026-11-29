#!/usr/bin/env bash
# ============================================================================================
#  Demo: MEMORY LEAK
#
#  A feature flag stores every order's PDF receipt in a static map that is never cleared.
#  The heap fills in ~15 s, then the JVM runs dozens of Full GCs per second (GC thrashing)
#  and throughput drops ~60%. The dashboard says "memory", but not which objects or which code.
#
#  Runs the five phases of WALKTHROUGH.md ("Incident B"):
#    1. The Java app runs          (start it, healthy numbers, baseline report)
#    2. Something goes wrong       (flip the flag, watch the heap fill, the "old way")
#    3. Run the CLI tool           (./jtriage analyze)
#    4. The CLI tool at work       (its output + the evidence JSON it builds)
#    5. The report                 (summary in the terminal + HTML in the browser)
#
#  Usage:   demo-shop/demos/memory-leak.sh
#  Options: AI=openai|ollama|none  MODEL=...  NO_PAUSE=1  NO_OPEN=1  KEEP=1   (see lib.sh)
# ============================================================================================
source "$(dirname "$0")/lib.sh"
trap finish EXIT
INCIDENT=memory-leak


phase "PHASE 1 · The Java app runs"
# ------------------------------------------------------------------------------------------

step "1.1  Build jtriage and the demo service (skipped if already built)"
build_if_needed

step "1.2  Start ShopFlow Orders: 32 HTTP workers + 40 simulated customers, 256 MB heap"
start_app

step "1.3  Let it warm up and watch healthy traffic"
say "watch the heap column go UP and DOWN: garbage is created and collected, that's healthy"
watch_log 15

step "1.4  Find the PID the way you would on a real machine"
run "./jtriage resolve shopflow"

step "1.5  What a monitoring dashboard would show (/stats)"
run "curl -s $URL/stats"; echo

step "1.6  Control run: jtriage on the HEALTHY app (it shouldn't invent problems)"
run "./jtriage analyze --pid $PID $(ai_args) -o demo-shop/reports/$INCIDENT-baseline.html"
note "expected: 'No clear JVM-level root cause' at low confidence"
pause


phase "PHASE 2 · Something goes wrong"
# ------------------------------------------------------------------------------------------

step "2.1  The change that ships: OrderService.RECEIPT_CACHE"
run "grep -n 'RECEIPT_CACHE' demo-shop/src/main/java/com/shopflow/OrderService.java"
note "every order puts an 8 KB receipt in a static map; nothing ever removes entries"

step "2.2  Turn on feature flag 'receipt-redownload'"
run "curl -s -X POST $URL/incident/$INCIDENT"; echo

step "2.3  Watch the service log while the heap fills up"
say "stage 1: heap climbs, speed unchanged (leaks are silent at first)"
say "stage 2: heap hits the ceiling; stage 3: Full GCs pile up, throughput drops"
tail -n 0 -f "$LOG" & TAILPID=$!
# Wait until the heap is ≥85% full and the JVM has run ≥12 Full GCs (max ~90 s), then 10 s more.
for _ in $(seq 1 45); do
  sleep 2
  curl -s -m 2 "$URL/stats" | python3 -c 'import json,sys; d=json.load(sys.stdin); sys.exit(0 if d["heap_used_mb"]>=0.85*d["heap_max_mb"] and d["full_gcs"]>=12 else 1)' 2>/dev/null && break
done
sleep 10
kill "$TAILPID" 2>/dev/null || true; wait "$TAILPID" 2>/dev/null || true

step "2.4  The dashboard view again"
run "curl -s $URL/stats"; echo
note "heap pinned at ~99%, Full GC count racing up. Memory problem: but leak or small heap?"
note "and WHICH objects, from WHICH code?"
pause

step "2.5  The old way: GC counters and the class histogram, by hand"
run "jstat -gcutil $PID"
note "O = old generation % full, FGC = Full GC count, FGCT = seconds spent in Full GC"
run "jcmd $PID GC.class_histogram | head -12"
note "you must know [B = byte[], and spot that the Receipt, ConcurrentHashMap\$Node and Long"
note "counts line up (one map entry per receipt, keyed by order id)"
pause


phase "PHASE 3 · Run the CLI tool"
# ------------------------------------------------------------------------------------------
say "--pid       → local JVM (LocalExecutionTarget). --host / --pod would use SSH / kubectl"
say "$(ai_desc)"
say "-o          → where to write the HTML report"
say "Nothing is installed in the app and it is not restarted; only JDK tools attach to it."

step "3.1  Analyze the sick JVM"
run "./jtriage analyze --pid $PID $(ai_args) -o demo-shop/reports/$INCIDENT.html"


phase "PHASE 4 · The CLI tool at work"
# ------------------------------------------------------------------------------------------
say "The output above shows four steps:"
say "  A. collect: jstack, jcmd GC.class_histogram, jcmd GC.heap_info, jstat -gc"
say "  B. normalize: thousands of raw lines → a small evidence JSON"
say "  C. reason: rules (HeuristicAnalyzer) or an LLM read ONLY that JSON"
say "  D. result: a Diagnosis {summary, rootCause, confidence, evidence, recommendations, nextSteps}"

step "4.1  Step B made visible: the evidence JSON (memory + gc sections)"
run "java -cp target/jtriage.jar demo-shop/tools/DumpEvidence.java $PID | python3 -c 'import json,sys; d=json.load(sys.stdin); d[\"memory\"][\"top_classes\"]=d[\"memory\"][\"top_classes\"][:6]; print(json.dumps({\"memory\": d[\"memory\"], \"gc\": d[\"gc\"]}, indent=2))'"
note "the parser already turned [B into byte[]. Rule 2 fires: heap ≥ 85% and Full GCs ≥ 10"
pause


phase "PHASE 5 · The report"
# ------------------------------------------------------------------------------------------

step "5.1  The report's key sections"
report_summary "demo-shop/reports/$INCIDENT.html"

step "5.2  Open the full HTML report"
open_report "demo-shop/reports/$INCIDENT.html"
say "demo-shop/reports/$INCIDENT.html (baseline: demo-shop/reports/$INCIDENT-baseline.html)"
note "Compare with the FIX comment in OrderService.java: a bounded cache (e.g. Caffeine maximumSize)."
note "Its Memory Analysis table lists OrderService\$Receipt in the top classes: that's the leak."
