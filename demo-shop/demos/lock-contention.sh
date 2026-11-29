#!/usr/bin/env bash
# ============================================================================================
#  Demo: LOCK CONTENTION
#
#  A feature flag makes every checkout call a slow external tax API inside a `synchronized`
#  method. All 32 HTTP workers end up queued behind one lock. Throughput collapses, yet CPU,
#  memory and GC all look normal, so the usual dashboards point nowhere.
#
#  Runs the five phases of WALKTHROUGH.md ("Incident A"):
#    1. The Java app runs          (start it, healthy numbers, baseline report)
#    2. Something goes wrong       (flip the flag, watch the symptoms, the "old way")
#    3. Run the CLI tool           (./jtriage analyze)
#    4. The CLI tool at work       (its output + the evidence JSON it builds)
#    5. The report                 (summary in the terminal + HTML in the browser)
#
#  Usage:   demo-shop/demos/lock-contention.sh
#  Options: AI=openai|ollama|none  MODEL=...  NO_PAUSE=1  NO_OPEN=1  KEEP=1   (see lib.sh)
# ============================================================================================
source "$(dirname "$0")/lib.sh"
trap finish EXIT
INCIDENT=lock-contention


phase "PHASE 1 · The Java app runs"
# ------------------------------------------------------------------------------------------

step "1.1  Build jtriage and the demo service (skipped if already built)"
build_if_needed

step "1.2  Start ShopFlow Orders: 32 HTTP workers + 40 simulated customers, 256 MB heap"
start_app

step "1.3  Let it warm up and watch healthy traffic"
say "the first window is slow (JIT warm-up); then thousands of req/s at a few ms"
watch_log 15

step "1.4  Find the PID the way you would on a real machine"
run "./jtriage resolve shopflow"

step "1.5  What a monitoring dashboard would show (/stats)"
run "curl -s $URL/stats"; echo

step "1.6  Control run: jtriage on the HEALTHY app (it shouldn't invent problems)"
run "./jtriage analyze --pid $PID $(ai_args) -o demo-shop/reports/$INCIDENT-baseline.html"
note "expected: 'No clear JVM-level root cause' at low confidence, 0 BLOCKED threads"
pause


phase "PHASE 2 · Something goes wrong"
# ------------------------------------------------------------------------------------------

step "2.1  The change that ships: PricingService.fetchLiveTaxRate()"
run "grep -n -A3 'private synchronized int fetchLiveTaxRate' demo-shop/src/main/java/com/shopflow/PricingService.java"
note "synchronized + a 40 ms network call inside = one checkout at a time for the whole JVM"

step "2.2  Turn on feature flag 'tax-provider-v2'"
run "curl -s -X POST $URL/incident/$INCIDENT"; echo

step "2.3  Watch the service log"
watch_log 15

step "2.4  The dashboard view again"
run "curl -s $URL/stats"; echo
note "req/s fell ~99%, p99 is seconds. But no errors, heap fine, GC fine: the dashboard says"
note "THAT something is wrong, not WHY"
pause

step "2.5  The old way: read the thread dump by hand"
run "jstack $PID | wc -l"
note "that many lines to read. Count thread states:"
run "jstack $PID | grep -o 'java.lang.Thread.State: [A-Z_]*' | sort | uniq -c"
note "one of the BLOCKED threads (the clue, repeated ~30 times):"
run "jstack $PID | grep -B2 -A3 'waiting to lock .*PricingService' | head -7"
note "and the single thread that HOLDS the lock, sleeping inside it:"
run "jstack $PID | grep -B5 'locked .*PricingService' | head -6"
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

step "4.1  Step B made visible: the evidence JSON (threads section)"
run "java -cp target/jtriage.jar demo-shop/tools/DumpEvidence.java $PID | python3 -c 'import json,sys; d=json.load(sys.stdin); d[\"threads\"][\"blocked_details\"]=d[\"threads\"][\"blocked_details\"][:3]; print(json.dumps(d[\"threads\"], indent=2))'"
note "rule 3 fires: blocked_threads ≥ 5, all waiting on the same PricingService lock"
pause


phase "PHASE 5 · The report"
# ------------------------------------------------------------------------------------------

step "5.1  The report's key sections"
report_summary "demo-shop/reports/$INCIDENT.html"

step "5.2  Open the full HTML report"
open_report "demo-shop/reports/$INCIDENT.html"
say "demo-shop/reports/$INCIDENT.html (baseline: demo-shop/reports/$INCIDENT-baseline.html)"
note "Compare with the FIX comment in PricingService.java: move the I/O out of the lock."
