#!/usr/bin/env bash
# ============================================================================================
#  Demo: LONG GC PAUSES
#
#  Three changes that are each harmless alone: the JVM is deployed with the single-threaded
#  Serial collector; a new "recommendations" feature keeps ~6 million small objects in memory
#  (a big working set, NOT a leak); and its refresh job calls System.gc(). Every forced Full
#  GC stops ALL threads for seconds, every 8 seconds. Customers get timeouts. Yet the heap is
#  only ~40% full, and averaged dashboards (and even p99) barely show it.
#
#  Runs the five phases of WALKTHROUGH.md:
#    1. The Java app runs          (start it with the deploy's JVM flags, baseline report)
#    2. Something goes wrong       (enable the feature, watch the freezes, the "old way")
#    3. Run the CLI tool           (./jtriage analyze)
#    4. The CLI tool at work       (its output + the evidence JSON it builds)
#    5. The report                 (summary in the terminal + HTML in the browser)
#
#  Usage:   demo-shop/demos/long-gc.sh
#  Options: AI=openai|ollama|none  MODEL=...  NO_PAUSE=1  NO_OPEN=1  KEEP=1   (see lib.sh)
#  Needs:   ~2 GB of free RAM (1.5 GB heap).
# ============================================================================================
source "$(dirname "$0")/lib.sh"
trap finish EXIT
INCIDENT=long-gc
SRC=demo-shop/src/main/java/com/shopflow/RecommendationIndex.java


phase "PHASE 1 · The Java app runs"
# ------------------------------------------------------------------------------------------

step "1.1  Build jtriage and the demo service (skipped if already built)"
build_if_needed

step "1.2  Start ShopFlow Orders with this deploy's JVM flags: Serial GC, 1.5 GB heap"
say "the flags look reasonable and the app runs fine with them, for now"
start_app "-Xms1500m -Xmx1500m -XX:+UseSerialGC"

step "1.3  Let it warm up and watch healthy traffic"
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

step "2.1  The change that ships: the recommendations index and its refresh job"
run "grep -n -A4 'while (!Thread.currentThread().isInterrupted())' $SRC"
note "System.gc() forces a Full GC. With Serial GC, ONE thread must trace millions of"
note "objects while every request thread is frozen"

step "2.2  Enable the recommendations feature"
run "curl -s -X POST $URL/incident/$INCIDENT"; echo

step "2.3  Watch the service log: index build, then a refresh (forced Full GC) every 8 s"
tail -n 0 -f "$LOG" & TAILPID=$!
# Wait for 3 refreshes (max ~90 s): enough Full GCs for a clear average.
for _ in $(seq 1 45); do
  sleep 2
  [ "$(grep -c 'index refreshed' "$LOG")" -ge 3 ] && break
done
sleep 3
kill "$TAILPID" 2>/dev/null || true; wait "$TAILPID" 2>/dev/null || true

step "2.4  The dashboard view again"
run "curl -s -m 8 $URL/stats || echo '(no answer: probably mid-pause)'"; echo
note "symptom: throughput dips every other window (each refresh freezes the JVM for ~2-5 s;"
note "freezes over 3 s also show up as customer timeouts). But p99 stays low: only a few dozen"
note "of ~20,000 requests per window are caught in a freeze. The heap is under half full and"
note "there are only a handful of Full GCs. On a dashboard this barely registers."
pause

step "2.5  The old way: GC counters, the JVM flags and the heap, by hand"
run "jstat -gcutil $PID"
note "FGC = Full GC count, FGCT = total seconds in Full GC. Divide them yourself:"
run "jstat -gc $PID | awk 'NR==1 {for (i=1; i<=NF; i++) col[\$i]=i} NR==2 {printf \"  average Full GC pause: %.0f ms over %d Full GCs\\n\", \$col[\"FGCT\"]/\$col[\"FGC\"]*1000, \$col[\"FGC\"]}'"
run "jcmd $PID VM.flags | tr ' ' '\\n' | grep -E 'UseSerialGC|MaxHeapSize'"
run "jcmd $PID GC.heap_info"
note "you need to know Serial GC is single-threaded and stop-the-world, and that nothing in"
note "the heap numbers looks wrong. The problem is how LONG each collection takes"
pause


phase "PHASE 3 · Run the CLI tool"
# ------------------------------------------------------------------------------------------
say "--pid       → local JVM (LocalExecutionTarget). --host / --pod would use SSH / kubectl"
say "$(ai_desc)"
say "-o          → where to write the HTML report"
say "Nothing is installed in the app and it is not restarted; only JDK tools attach to it."

step "3.1  Analyze the JVM"
run "./jtriage analyze --pid $PID $(ai_args) -o demo-shop/reports/$INCIDENT.html"


phase "PHASE 4 · The CLI tool at work"
# ------------------------------------------------------------------------------------------
say "The output above shows four steps:"
say "  A. collect: jstack, jcmd GC.class_histogram, jcmd GC.heap_info, jstat -gc"
say "  B. normalize: thousands of raw lines → a small evidence JSON"
say "  C. reason: rules (HeuristicAnalyzer) or an LLM read ONLY that JSON"
say "  D. result: a Diagnosis {summary, rootCause, confidence, evidence, recommendations, nextSteps}"

step "4.1  Step B made visible: the evidence JSON (gc + memory sections)"
run "java -cp target/jtriage.jar demo-shop/tools/DumpEvidence.java $PID | python3 -c 'import json,sys; d=json.load(sys.stdin); d[\"memory\"][\"top_classes\"]=d[\"memory\"][\"top_classes\"][:4]; print(json.dumps({\"gc\": d[\"gc\"], \"memory\": d[\"memory\"]}, indent=2))'"
note "no deadlock (rule 1 ✗), heap < 85% (rule 2 ✗), few BLOCKED threads (rule 3 ✗),"
note "avg_full_pause_ms ≥ 1000 → rule 4 fires: long GC pauses"
note "top classes include RecommendationIndex\$Relation: the millions of objects behind it"
pause


phase "PHASE 5 · The report"
# ------------------------------------------------------------------------------------------

step "5.1  The report's key sections"
report_summary "demo-shop/reports/$INCIDENT.html"

step "5.2  Open the full HTML report"
open_report "demo-shop/reports/$INCIDENT.html"
say "demo-shop/reports/$INCIDENT.html (baseline: demo-shop/reports/$INCIDENT-baseline.html)"
note "Compare with the FIX comment in RecommendationIndex.java: drop System.gc(), use G1/ZGC,"
note "store the relations compactly."
