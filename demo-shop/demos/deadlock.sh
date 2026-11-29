#!/usr/bin/env bash
# ============================================================================================
#  Demo: DEADLOCK
#
#  The nightly refund job takes the payments lock and then the inventory lock; checkout takes
#  them in the opposite order. Run both at once and two threads wait for each other forever.
#  Every other request queues behind them: 0 req/s. Yet the process is "up", with no errors,
#  idle CPU and fine memory.
#
#  Runs the five phases of WALKTHROUGH.md ("Incident C"):
#    1. The Java app runs          (start it, healthy numbers, baseline report)
#    2. Something goes wrong       (start the batch job, watch it freeze, the "old way")
#    3. Run the CLI tool           (./jtriage analyze)
#    4. The CLI tool at work       (its output + the evidence JSON it builds)
#    5. The report                 (summary in the terminal + HTML in the browser)
#
#  Usage:   demo-shop/demos/deadlock.sh
#  Options: AI=openai|ollama|none  MODEL=...  NO_PAUSE=1  NO_OPEN=1  KEEP=1   (see lib.sh)
#  Note:    a deadlock can't be undone at runtime; the app is killed at the end (unless KEEP=1).
# ============================================================================================
source "$(dirname "$0")/lib.sh"
trap finish EXIT
INCIDENT=deadlock
SRC=demo-shop/src/main/java/com/shopflow/OrderService.java


phase "PHASE 1 · The Java app runs"
# ------------------------------------------------------------------------------------------

step "1.1  Build jtriage and the demo service (skipped if already built)"
build_if_needed

step "1.2  Start ShopFlow Orders: 32 HTTP workers + 40 simulated customers, 256 MB heap"
start_app

step "1.3  Let it warm up and watch healthy traffic"
watch_log 15

step "1.4  Find the PID the way you would on a real machine"
run "./jtriage resolve shopflow"

step "1.5  What a monitoring dashboard would show (/stats)"
run "curl -s $URL/stats"; echo

step "1.6  Control run: jtriage on the HEALTHY app (it shouldn't invent problems)"
run "./jtriage analyze --pid $PID $(ai_args) -o demo-shop/reports/$INCIDENT-baseline.html"
note "expected: 'No clear JVM-level root cause' at low confidence, 0 deadlocks"
pause


phase "PHASE 2 · Something goes wrong"
# ------------------------------------------------------------------------------------------

step "2.1  The two code paths in OrderService: each looks fine on its own"
note "checkout (HTTP workers): locks inventory, THEN payments"
run "sed -n '/Stock and payment must change together/,/^        }\$/p' $SRC"
note "refund batch job: locks payments, THEN inventory (opposite order)"
run "sed -n '/^        synchronized (payments) {/,/^        }\$/p' $SRC"

step "2.2  Start the nightly refund batch job while customers are checking out"
run "curl -s -X POST $URL/incident/$INCIDENT"; echo

step "2.3  Watch the service log"
watch_log 15

step "2.4  The dashboard view again"
run "curl -s -m 4 $URL/stats || echo '(no answer within 4 s)'"; echo
note "0 req/s, every customer times out, even /stats hangs: all 32 workers are stuck."
note "But the process is alive, with no exception in the log, idle CPU and fine memory."
note "A health check that only asks 'is the process up?' says OK."
pause

step "2.5  The old way: take a thread dump and find the deadlock section"
run "jstack $PID | wc -l"
run "jstack $PID | sed -n '/Found one Java-level deadlock/,/^Java stack information/p'"
note "the JVM detects it, but only if you know to take a dump and where to look"
pause


phase "PHASE 3 · Run the CLI tool"
# ------------------------------------------------------------------------------------------
say "--pid       → local JVM (LocalExecutionTarget). --host / --pod would use SSH / kubectl"
say "$(ai_desc)"
say "-o          → where to write the HTML report"
say "The app's own HTTP API is frozen; jtriage doesn't need it. It talks to the JVM directly."

step "3.1  Analyze the frozen JVM"
run "./jtriage analyze --pid $PID $(ai_args) -o demo-shop/reports/$INCIDENT.html"


phase "PHASE 4 · The CLI tool at work"
# ------------------------------------------------------------------------------------------
say "The output above shows four steps:"
say "  A. collect: jstack, jcmd GC.class_histogram, jcmd GC.heap_info, jstat -gc"
say "  B. normalize: thousands of raw lines → a small evidence JSON"
say "  C. reason: rules (HeuristicAnalyzer) or an LLM read ONLY that JSON"
say "  D. result: a Diagnosis {summary, rootCause, confidence, evidence, recommendations, nextSteps}"

step "4.1  Step B made visible: the evidence JSON (threads section)"
run "java -cp target/jtriage.jar demo-shop/tools/DumpEvidence.java $PID | python3 -c 'import json,sys; d=json.load(sys.stdin); d[\"threads\"][\"blocked_details\"]=d[\"threads\"][\"blocked_details\"][:4]; print(json.dumps(d[\"threads\"], indent=2))'"
note "deadlocks: 1 → rule 1 fires (checked first: the JVM itself reported it)."
note "blocked_details lists the first 10 BLOCKED threads: mostly ordinary checkouts queued on"
note "InventoryService BEHIND the deadlock (collateral damage). The actual pair stuck on each"
note "other is named in the jstack deadlock section from step 2.5 (one of them is refund-batch-job)."
pause


phase "PHASE 5 · The report"
# ------------------------------------------------------------------------------------------

step "5.1  The report's key sections"
report_summary "demo-shop/reports/$INCIDENT.html"

step "5.2  Open the full HTML report"
open_report "demo-shop/reports/$INCIDENT.html"
say "demo-shop/reports/$INCIDENT.html (baseline: demo-shop/reports/$INCIDENT-baseline.html)"
note "Compare with the FIX comment in OrderService.refund(): take the locks in the same order everywhere."
