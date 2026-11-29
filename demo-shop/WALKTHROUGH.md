# Walkthrough: diagnosing a live JVM with jtriage, step by step

This document replays the experiment by hand, one command at a time, with the **real output**
of every step. It covers four incidents (lock contention, memory leak, deadlock, long GC pauses), each in the
same five phases:

1. The Java app runs
2. Something goes wrong: what we observe
3. We run the CLI tool
4. The CLI tool at work
5. The report

All logs below were captured on 2026-11-29 on a MacBook (Java 23, 256 MB heap). Your numbers
(PIDs, req/s, GC counts, lock addresses) will differ a little from run to run; the shape of
each incident will not.

---

## 0. Setup (once)

Run everything from the repository root, `jtriage/`.

```bash
# Build jtriage → target/jtriage.jar
mvn -q package -DskipTests

# Build the demo service → demo-shop/target/shopflow-orders.jar
(cd demo-shop && mvn -q package)
```

You need **two terminals**:

- **Terminal 1** runs the service in the foreground, so you see its logs live.
- **Terminal 2** is where you act: break the service, look at it, run jtriage.

> Prefer it automated? `demo-shop/demos/<incident>.sh` runs every step below for one
> incident (see the end of this document).

### How to read the service log

Every 5 seconds the service prints one line from its built-in traffic generator. That line is
your "monitoring dashboard":

```
[traffic]  5,496 req/s   p50     1.0 ms   p99    13.7 ms   errors 0   timeouts 0   | heap 54/256 MB, full GCs 0
           │             │                │                │          │              │                  │
           │             │                │                │          │              │                  └ Full (old-gen) GCs since start
           │             │                │                │          │              └ heap used / max
           │             │                │                │          └ requests that got no answer within 3 s
           │             │                │                └ HTTP 5xx / connection errors
           │             │                └ the slowest 1% of requests took at least this long
           │             └ median response time
           └ completed requests per second (40 simulated customers)
```

---

# Incident A: Lock contention

## Phase 1: The Java app runs

**Terminal 1**: start the service.

```bash
java -Xmx256m -jar demo-shop/target/shopflow-orders.jar
```

```
ShopFlow Orders listening on http://localhost:8085  (pid 60578, 32 HTTP workers, max heap 256 MB)
Simulated customer traffic is ON (set TRAFFIC=0 to disable).
READY
[traffic]    642 req/s   p50    12.5 ms   p99  1611.5 ms   errors 0   timeouts 0   | heap 54/256 MB, full GCs 0
[traffic]  3,439 req/s   p50     3.0 ms   p99    37.9 ms   errors 0   timeouts 0   | heap 82/256 MB, full GCs 0
[traffic]  3,822 req/s   p50     2.1 ms   p99   101.9 ms   errors 0   timeouts 0   | heap 25/256 MB, full GCs 0
```

What is running inside this one JVM:

- An HTTP API on port 8085, served by a pool of **32 worker threads** (`http-worker-1..32`).
- **40 simulated customers** calling that API in a loop: 60% browse `GET /api/products`,
  40% check out `POST /api/orders`.
- A checkout goes `PricingService.quote()` → lock `InventoryService` → lock `PaymentService`
  → done.

The first 5-second window is slow because the JVM is still warming up (JIT compiling the
code). After about 10 seconds it settles at thousands of requests per second with
millisecond latency. In other runs the healthy rate was 5,000–5,500 req/s with p99 around 10 ms.

**Terminal 2**: find the PID and look at the "dashboard" numbers.

```bash
./jtriage resolve shopflow
```
```
60578    /Users/…/jtriage/demo-shop/target/shopflow-orders.jar
```

```bash
curl -s localhost:8085/stats
```
```json
{"traffic":{"req_per_s":3822,"p50_ms":2.1,"p99_ms":101.9,"errors":0,"timeouts":0},"incident":"none","orders_placed":18541,"heap_used_mb":25,"heap_max_mb":256,"full_gcs":0,"blocked_threads":0}
```

### Control run: jtriage on a healthy app

Run jtriage once before breaking anything. This shows that it does not invent problems.

```bash
./jtriage analyze --pid 60578 --ai none -o demo-shop/reports/baseline.html
```
```
Target: local machine (pid 60578)
Collecting diagnostics...
  collecting thread dump (jstack) ...
  collecting class histogram (jcmd GC.class_histogram) ...
  collecting heap info (jcmd GC.heap_info) ...
  collecting GC stats (jstat -gc) ...
Analyzing evidence with built-in heuristics...

Root cause (30% confidence): No clear JVM-level root cause in the collected evidence
Report written to /Users/…/demo-shop/reports/baseline.html
```

The baseline report says:

> **Summary:** No obvious pathology detected: no deadlocks, heap usage and GC activity look
> unremarkable, and thread states are within normal ranges. If the application still
> misbehaves, the issue is likely outside this JVM snapshot (I/O, downstream services, or
> intermittent load).
>
> **Evidence:** 136 threads: 10 RUNNABLE, **0 BLOCKED**, 41 WAITING, 85 TIMED_WAITING ·
> Heap usage: 35.6% · Full GC: 1 collection

Remember **0 BLOCKED**. It's the number that changes next.

## Phase 2: Something goes wrong

**The change that "ships":** feature flag `tax-provider-v2`. Checkout now gets the tax rate
from an external provider on every order. The code (`PricingService.java`):

```java
private synchronized int fetchLiveTaxRate(String sku) throws InterruptedException {
    Thread.sleep(40); // HTTPS call to tax provider  ← made while holding the lock
    return 2000;
}
```

`synchronized` means only one thread in the whole JVM can be inside this method at a time,
and each one stays there for 40 ms. That caps checkout at about 25 orders a second.

**Terminal 2**: switch it on.

```bash
curl -s -X POST localhost:8085/incident/lock-contention
```
```json
{"message":"Feature flag 'tax-provider-v2' enabled: checkout now calls the tax provider live"}
```

**Terminal 1** shows what happens next:

```
[incident] Feature flag 'tax-provider-v2' enabled: checkout now calls the tax provider live
[traffic]  1,055 req/s   p50     1.9 ms   p99   790.6 ms   errors 0   timeouts 0   | heap 15/256 MB, full GCs 1
[traffic]     59 req/s   p50   168.3 ms   p99  2804.8 ms   errors 0   timeouts 0   | heap 28/256 MB, full GCs 1
[traffic]     53 req/s   p50   188.7 ms   p99  2916.4 ms   errors 0   timeouts 2   | heap 39/256 MB, full GCs 1
```

```bash
curl -s localhost:8085/stats
```
```json
{"traffic":{"req_per_s":53,"p50_ms":188.7,"p99_ms":2916.4,"errors":0,"timeouts":2},"incident":"lock-contention","orders_placed":35201,"heap_used_mb":48,"heap_max_mb":256,"full_gcs":1,"blocked_threads":30}
```

### What we observed

| | Healthy | After the change |
|---|---|---|
| Throughput | ~3,800 req/s | **53 req/s** (−99%) |
| Median latency | 2 ms | **189 ms** |
| p99 latency | ~100 ms | **2.9 s** |
| Errors | 0 | 0 |
| Heap | 25 MB | 48 MB (normal) |
| Full GCs | 0 | 1 (normal) |

**This is why we investigate:** the service is almost unusable, but the usual signals don't
say why. There are no errors, memory is fine, GC is fine and the CPU is mostly idle. The
dashboard tells you **that** something is wrong, not **what**. (The `blocked_threads` field in
`/stats` is a hint only this demo has. Real dashboards rarely show it.)

### The old way (optional, to feel the pain)

Without jtriage, the next step is a thread dump read by hand:

```bash
jstack 60578 | wc -l
```
```
    2091
```

That's 2,091 lines. The clue is in there, repeated 31 times among 137 thread stacks, for
example:

```
"http-worker-1" #83 [64771] daemon prio=5 os_prio=31 cpu=254.49ms elapsed=61.33s tid=0x0000000141869600 nid=64771 waiting for monitor entry  [0x0000000290c42000]
   java.lang.Thread.State: BLOCKED (on object monitor)
	at com.shopflow.PricingService.fetchLiveTaxRate(PricingService.java:35)
	- waiting to lock <0x00000007f00670c0> (a com.shopflow.PricingService)
	at com.shopflow.PricingService.quote(PricingService.java:20)
	at com.shopflow.OrderService.placeOrder(OrderService.java:39)
	...
```

…and the one thread that holds the lock, sleeping inside it:

```
"http-worker-19" #112 [51715] daemon prio=5 os_prio=31 cpu=245.69ms elapsed=61.05s tid=0x0000000141874800 nid=51715 sleeping [0x000000029479e000]
   java.lang.Thread.State: TIMED_WAITING (sleeping)
	at java.lang.Thread.sleep(java.base@23.0.1/Thread.java:527)
	at com.shopflow.PricingService.fetchLiveTaxRate(PricingService.java:35)
	- locked <0x00000007f00670c0> (a com.shopflow.PricingService)
	...
```

Counting the states by hand:

```bash
jstack 60578 | grep -o 'java.lang.Thread.State: [A-Z_]*' | sort | uniq -c
```
```
  31 java.lang.Thread.State: BLOCKED
  10 java.lang.Thread.State: RUNNABLE
  87 java.lang.Thread.State: TIMED_WAITING
   9 java.lang.Thread.State: WAITING
```

An experienced engineer gets there in a few minutes. Someone who doesn't read thread dumps
every week may never get there. That is the gap jtriage fills.

## Phase 3: We run the CLI tool

**Terminal 2**:

```bash
./jtriage analyze --pid 60578 --ai none -o demo-shop/reports/lock-contention.html
```

What the arguments mean:

- `--pid 60578`: a local JVM. `TargetResolver` picks `LocalExecutionTarget`.
  - With `--host user@server` it would pick `SshExecutionTarget`.
  - With `--pod name --namespace prod` it would pick `KubernetesExecutionTarget`.
  - Everything after this point is identical for all three targets, because each one
    implements the same `execute(String command)` interface.
- `--ai none`: let the built-in rules (`HeuristicAnalyzer`) decide. With `--ai openai` or
  `--ai ollama`, the same evidence would go to an LLM instead.
- `-o …`: where to write the HTML report (default `report.html`).

Nothing is installed in the app and it isn't restarted. The tool only uses the standard JDK
tools, which can attach to any running HotSpot JVM.

## Phase 4: The CLI tool at work

The console output:

```
Target: local machine (pid 60578)
Collecting diagnostics...
  collecting thread dump (jstack) ...
  collecting class histogram (jcmd GC.class_histogram) ...
  collecting heap info (jcmd GC.heap_info) ...
  collecting GC stats (jstat -gc) ...
Analyzing evidence with built-in heuristics...

Root cause (65% confidence): Lock contention: many threads serialized behind a shared monitor
Report written to /Users/…/demo-shop/reports/lock-contention.html
```

The work happens in four steps, about 1–2 seconds in total.

### Step A: Collect raw data (`DiagnosticCollector`)

It runs four commands through the execution target. You can run them yourself to see the
raw input:

| The tool runs | Run it yourself | What it returns |
|---|---|---|
| `jstack <pid>` | `jstack 60578` | every thread's state, stack and locks (~2,000 lines) |
| `jcmd <pid> GC.class_histogram` | `jcmd 60578 GC.class_histogram \| head -14` | every class in the heap, by bytes |
| `jcmd <pid> GC.heap_info` | `jcmd 60578 GC.heap_info` | heap and metaspace usage |
| `jstat -gc <pid>` | `jstat -gcutil 60578` | GC counts and times |

Raw `jstat` at this moment (FGC = Full GC count, O = old generation % used):

```
  S0     S1     E      O      M     CCS    YGC     YGCT     FGC    FGCT     CGC    CGCT       GCT
     -      -  10.00  58.91  94.44  82.10     66     1.531     2     0.612     0     0.000     2.143
```

If one command fails, the tool prints a `warning:` line and continues with the rest.

### Step B: Turn raw text into structured evidence (`EvidenceNormalizer`)

The parsers (`ThreadDumpParser`, `HistogramParser`, `HeapInfoParser`, `GcStatsParser`) reduce
thousands of lines to a small JSON object. This is the actual evidence from this run
(shortened where marked):

```json
{
  "target" : { "type" : "local", "description" : "local machine", "pid" : 60578,
               "collected_at" : "2026-11-29T01:03:46.644871Z" },
  "threads" : {
    "total_threads" : 137,
    "runnable_threads" : 10,
    "blocked_threads" : 31,
    "waiting_threads" : 10,
    "timed_waiting_threads" : 86,
    "deadlocks" : 0,
    "blocked_details" : [
      { "thread" : "http-worker-1", "waiting_to_lock" : "com.shopflow.PricingService <0x00000007f0066f98>" },
      { "thread" : "http-worker-2", "waiting_to_lock" : "com.shopflow.PricingService <0x00000007f0066f98>" },
      { "thread" : "http-worker-3", "waiting_to_lock" : "com.shopflow.PricingService <0x00000007f0066f98>" }
      // … 7 more, all the same lock
    ]
  },
  "memory" : {
    "heap_used_mb" : 9.6, "heap_total_mb" : 30.0, "heap_used_pct" : 32.0, "metaspace_used_mb" : 10.9,
    "top_classes" : [
      { "class_name" : "byte[]", "instances" : 28180, "size_mb" : 3.4 },
      { "class_name" : "java.lang.String", "instances" : 23709, "size_mb" : 0.5 }
      // … top 15
    ]
  },
  "gc" : {
    "young_gc_count" : 66, "young_gc_total_sec" : 1.53,
    "full_gc_count" : 3, "full_gc_total_sec" : 0.94,
    "avg_young_pause_ms" : 23.2, "avg_full_pause_ms" : 312.7, "total_gc_time_sec" : 2.47
  }
}
```

This is the key design rule of the project: **raw logs never go to the AI, only this
distilled evidence.** It's small, structured, and holds the facts that matter.

> jtriage doesn't print this JSON. To see it yourself, run
> `java -cp target/jtriage.jar demo-shop/tools/DumpEvidence.java <pid>`, which calls the
> jtriage's own classes (`DiagnosticCollector` → `EvidenceNormalizer` → `Json.MAPPER`). The heap % is relative to the heap currently
> *committed* by the JVM (30 MB), not the 256 MB maximum.

### Step C: Reason over the evidence

With `--ai none`, `HeuristicAnalyzer` checks its rules in this order, and the first match wins:

| # | Rule | Diagnosis | Confidence |
|---|---|---|---|
| 1 | `deadlocks > 0` | Deadlock | 95% |
| 2 | heap ≥ 85% **and** Full GCs ≥ 10 | Memory leak / GC thrashing | 75% |
| 3 | BLOCKED ≥ 5, or ≥ 25% of all threads | Lock contention | 65% |
| 4 | average Full GC pause ≥ 1 s | GC pauses / collector problem | 60% |
| 5 | none of the above | No clear root cause | 30% |

Here: no deadlock (rule 1 ✗), heap only 32% (rule 2 ✗), **31 BLOCKED ≥ 5 (rule 3 ✓)**. It
also takes the most common lock from `blocked_details` (`PricingService`) and puts it in
the summary.

With an LLM backend (`--ai openai` / `--ai ollama`), `PromptBuilder` wraps the same JSON in
the "You are a senior JVM performance engineer…" prompt and the model writes the
diagnosis. If the LLM call fails, the tool falls back to these rules and says so in the
report.

### Step D: Package the result (`Diagnosis`)

Whichever "brain" ran, it must fill the same six fields:

```java
public record Diagnosis(String summary, String rootCause, int confidence,
                        List<String> evidence, List<String> recommendations, List<String> nextSteps) {}
```

That record is the contract between the analysis and the report. The report doesn't know
or care whether rules or an LLM produced it.

## Phase 5: The report

```bash
open demo-shop/reports/lock-contention.html
```

A single self-contained HTML file. Its content in this run:

> **Target:** local machine · PID 60578 · Generated 2026-11-29T01:03:51Z
> **65% diagnosis confidence**
>
> **Summary:** 31 of 136 threads are BLOCKED waiting for monitors, which points to heavy lock
> contention limiting throughput. Most blocked threads are waiting on
> `com.shopflow.PricingService <0x00000007f0066f98>`.
>
> **Root Cause Analysis:** Lock contention: many threads serialized behind a shared monitor
>
> **Evidence**
> - 136 threads: 10 RUNNABLE, 31 BLOCKED, 10 WAITING, 85 TIMED_WAITING
> - Heap usage: 32.0% (9.6 of 30.0 MB)
> - Largest class in heap: byte[] (28195 instances, 3.4 MB)
> - Full GC: 4 collections, avg pause 307.3 ms
> - Young GC: 66 collections, avg pause 23.2 ms
>
> **Thread Analysis**
>
> | Total | RUNNABLE | BLOCKED | WAITING | TIMED_WAITING | Deadlocks |
> |---|---|---|---|---|---|
> | 136 | 10 | 31 | 10 | 85 | 0 |
>
> | Blocked thread | Waiting to lock |
> |---|---|
> | http-worker-1 | com.shopflow.PricingService <0x00000007f0066f98> |
> | http-worker-2 | com.shopflow.PricingService <0x00000007f0066f98> |
> | … (10 shown, all the same lock) | |
>
> **Memory Analysis:** Heap 9.6 MB of 30.0 MB (32.0%), top 15 classes (nothing unusual)
>
> **GC Analysis:** Young 66 / Full 4, total GC time 2.5 s (nothing unusual)
>
> **Recommendations**
> - Identify the contended lock from the blocked-thread details and shorten or split the critical section
> - Replace coarse synchronized blocks with finer-grained locks or concurrent data structures
> - Move slow I/O out of synchronized sections
>
> **Next Steps**
> ```
> jstack 60578    # take 3-4 dumps a few seconds apart and compare
> jcmd 60578 Thread.print -l
> ```

**Check it against the truth:** open `PricingService.java`. The bug is a `synchronized`
method doing a 40 ms network call, and its `FIX:` comment says to keep I/O out of the lock.
That matches the third recommendation. The report also named the right class, which tells
you which file to open.

(Small numbers differ between the report and the evidence JSON above, such as 136 vs 137
threads, 4 vs 3 Full GCs, and lock address `…66f98` vs `…670c0` in the hand-run `jstack`. Each
one is a separate snapshot of a live JVM taken a few seconds apart, and GC moves objects
around, which changes their addresses.)

**Clean up:** `Ctrl+C` in terminal 1. (Or `curl -X POST localhost:8085/incident/reset` to
switch the flag off and watch the service recover.)

---

# Incident B: Memory leak

## Phase 1: The Java app runs

**Terminal 1**:

```bash
java -Xmx256m -jar demo-shop/target/shopflow-orders.jar
```
```
ShopFlow Orders listening on http://localhost:8085  (pid 60770, 32 HTTP workers, max heap 256 MB)
Simulated customer traffic is ON (set TRAFFIC=0 to disable).
READY
[traffic]  1,397 req/s   p50     8.8 ms   p99   214.6 ms   errors 0   timeouts 0   | heap 73/256 MB, full GCs 0
[traffic]  4,008 req/s   p50     2.4 ms   p99    40.0 ms   errors 0   timeouts 0   | heap 82/256 MB, full GCs 0
[traffic]  4,906 req/s   p50     1.5 ms   p99    23.0 ms   errors 0   timeouts 0   | heap 32/256 MB, full GCs 0
```

Look at the heap column: it goes **up and down** (73 → 82 → 32 MB). That's healthy. Requests
create short-lived garbage and the GC clears it.

## Phase 2: Something goes wrong

**The change that "ships":** feature flag `receipt-redownload`, so customers can download
their PDF receipt again. The code (`OrderService.java`):

```java
static final Map<Long, Receipt> RECEIPT_CACHE = new ConcurrentHashMap<>();
...
RECEIPT_CACHE.put(order.id(), new Receipt(order.id(), "customer…@example.com", new byte[8 * 1024]));
// nothing ever removes entries
```

That's about 8 KB per order, at ~2,000 orders a second, and nothing is ever evicted.

**Terminal 2**:

```bash
curl -s -X POST localhost:8085/incident/memory-leak
```
```json
{"message":"Feature flag 'receipt-redownload' enabled: every receipt is now cached in memory"}
```

**Terminal 1** over the next 50 seconds:

```
[incident] Feature flag 'receipt-redownload' enabled: every receipt is now cached in memory
[traffic]  5,165 req/s   p50     1.3 ms   p99    19.4 ms   errors 0   timeouts 0   | heap 102/256 MB, full GCs 0
[traffic]  5,478 req/s   p50     1.0 ms   p99    14.2 ms   errors 0   timeouts 0   | heap 181/256 MB, full GCs 0
[traffic]  5,239 req/s   p50     1.0 ms   p99    19.1 ms   errors 0   timeouts 0   | heap 253/256 MB, full GCs 34
[traffic]  1,954 req/s   p50    14.2 ms   p99    48.3 ms   errors 0   timeouts 0   | heap 253/256 MB, full GCs 259
[traffic]  1,884 req/s   p50    13.8 ms   p99    69.6 ms   errors 0   timeouts 0   | heap 254/256 MB, full GCs 481
[traffic]  1,937 req/s   p50    13.5 ms   p99    36.7 ms   errors 0   timeouts 0   | heap 253/256 MB, full GCs 709
[traffic]  1,949 req/s   p50    13.7 ms   p99    36.7 ms   errors 0   timeouts 0   | heap 252/256 MB, full GCs 937
[traffic]  1,950 req/s   p50    13.4 ms   p99    43.9 ms   errors 0   timeouts 0   | heap 253/256 MB, full GCs 1166
[traffic]  2,008 req/s   p50    13.8 ms   p99    30.4 ms   errors 0   timeouts 0   | heap 254/256 MB, full GCs 1398
[traffic]  1,985 req/s   p50    13.4 ms   p99    34.9 ms   errors 0   timeouts 0   | heap 254/256 MB, full GCs 1628
```

It happens in three stages:

1. **0–10 s: nothing looks wrong.** The heap climbs 102 → 181 MB, but speed is unchanged.
   A leak is silent at first, which is why they reach production.
2. **~15 s: the heap hits the ceiling** (253/256 MB) and Full GCs start (34).
3. **From then on: GC thrashing.** About **45 Full GCs per second** (259 → 481 → 709 …).
   The JVM spends its time trying to free memory that's still referenced. Throughput
   drops to ~1,950 req/s (−60%) and median latency goes 1 ms → 14 ms.

> In real life this ends in `OutOfMemoryError` and a crash. Then the pod restarts, the
> heap is clean, and the evidence is gone. The demo stops the cache growing at 94% of the
> heap so the JVM stays in the thrashing state long enough to diagnose.

```bash
curl -s localhost:8085/stats
```
```json
{"traffic":{"req_per_s":1985,"p50_ms":13.4,"p99_ms":34.9,"errors":0,"timeouts":0},"incident":"memory-leak","orders_placed":80461,"heap_used_mb":253,"heap_max_mb":256,"full_gcs":1653,"blocked_threads":0}
```

### What we observed

The heap is full and stays full, and the JVM is doing back-to-back Full GCs. That tells you
*memory*. It doesn't tell you whether it's a leak or just a heap that's too small, and if
it's a leak, *which objects* and *which code*.

### The old way (optional)

```bash
jstat -gcutil 60770
```
```
  S0     S1     E      O      M     CCS    YGC     YGCT     FGC    FGCT     CGC    CGCT       GCT
     -      -      -  99.82  92.24  78.10   1842     2.443  1701    23.465    64     0.103    26.012
```
Old generation 99.82% full, 1,701 Full GCs, 23.5 s spent in Full GC.

```bash
jcmd 60770 GC.class_histogram | head -14
```
```
 num     #instances         #bytes  class name (module)
-------------------------------------------------------
   1:         87656      252276088  [B (java.base@23.0.1)
   2:          6986        4357464  [Ljdk.internal.vm.FillerElement; (java.base@23.0.1)
   3:         53160        1275840  java.lang.String (java.base@23.0.1)
   4:         35731        1143392  java.util.concurrent.ConcurrentHashMap$Node (java.base@23.0.1)
   5:         30068         962176  com.shopflow.OrderService$Receipt
   6:         33094         794256  java.lang.Long (java.base@23.0.1)
   ...
```
You have to know that `[B` means `byte[]`, notice that 30,068 `Receipt`s match roughly
30,000 map nodes and `Long` keys, and put that together.

## Phase 3: We run the CLI tool

```bash
./jtriage analyze --pid 60770 --ai none -o demo-shop/reports/memory-leak.html
```

## Phase 4: The CLI tool at work

```
Target: local machine (pid 60770)
Collecting diagnostics...
  collecting thread dump (jstack) ...
  collecting class histogram (jcmd GC.class_histogram) ...
  collecting heap info (jcmd GC.heap_info) ...
  collecting GC stats (jstat -gc) ...
Analyzing evidence with built-in heuristics...

Root cause (75% confidence): Memory pressure: probable memory leak or undersized heap causing GC thrashing
Report written to /Users/…/demo-shop/reports/memory-leak.html
```

The evidence it built (shortened where marked):

```json
{
  "target": { "type": "local", "description": "local machine", "pid": 60770,
              "collected_at": "2026-11-29T01:05:03.375954Z" },
  "threads": { "total_threads": 135, "runnable_threads": 27, "blocked_threads": 0,
               "waiting_threads": 34, "timed_waiting_threads": 74, "deadlocks": 0, "blocked_details": [] },
  "memory": {
    "heap_used_mb": 252.8, "heap_total_mb": 256.0, "heap_used_pct": 98.8, "metaspace_used_mb": 11.2,
    "top_classes": [
      { "class_name": "byte[]",                                      "instances": 87607, "size_mb": 240.6 },
      { "class_name": "jdk.internal.vm.FillerElement[]",             "instances": 7008,  "size_mb": 4.2 },
      { "class_name": "java.lang.String",                            "instances": 53129, "size_mb": 1.2 },
      { "class_name": "java.util.concurrent.ConcurrentHashMap$Node", "instances": 35754, "size_mb": 1.1 },
      { "class_name": "com.shopflow.OrderService$Receipt",           "instances": 30068, "size_mb": 0.9 },
      { "class_name": "java.lang.Long",                              "instances": 35678, "size_mb": 0.8 }
      // … top 15
    ]
  },
  "gc": { "young_gc_count": 1911, "young_gc_total_sec": 2.55,
          "full_gc_count": 1771, "full_gc_total_sec": 24.6,
          "avg_young_pause_ms": 1.3, "avg_full_pause_ms": 13.9, "total_gc_time_sec": 27.26 }
}
```

Note the parser translated `[B` to `byte[]` for you.

Rules: no deadlock (1 ✗), **heap 98.8% ≥ 85% and 1,771 Full GCs ≥ 10 (rule 2 ✓)**.

## Phase 5: The report

```bash
open demo-shop/reports/memory-leak.html
```

> **75% diagnosis confidence**
>
> **Summary:** The heap is nearly full (98.6%) and the JVM has already run 1835 Full GCs.
> The application is likely spending most of its time collecting garbage instead of doing
> work. The largest consumer is byte[] (240.6 MB).
>
> **Root Cause Analysis:** Memory pressure: probable memory leak or undersized heap causing GC thrashing
>
> **Evidence**
> - 127 threads: 10 RUNNABLE, 0 BLOCKED, 35 WAITING, 82 TIMED_WAITING
> - Heap usage: 98.6% (252.5 of 256.0 MB)
> - Largest class in heap: byte[] (87614 instances, 240.6 MB)
> - Full GC: 1835 collections, avg pause 14.1 ms
> - Young GC: 1974 collections, avg pause 1.3 ms
>
> **Memory Analysis:** top classes table, the same list as the evidence above, with
> `OrderService$Receipt`, `ConcurrentHashMap$Node` and `Long` in the top 6.
>
> **Recommendations**
> - Take a heap dump and inspect the dominator tree for the top classes listed in the evidence
> - Look for unbounded collections/caches; replace with bounded caches (e.g. Caffeine with a maximum size)
> - If the working set is legitimately large, increase -Xmx
>
> **Next Steps**
> ```
> jcmd 60770 GC.heap_dump /tmp/heap.hprof
> jstat -gcutil 60770 1000 10    # watch GC behavior live
> jcmd 60770 GC.class_histogram    # re-check growth of top classes
> ```

**Check it against the truth:** the bug is an unbounded `ConcurrentHashMap<Long, Receipt>`.
The second recommendation ("unbounded caches → Caffeine with a maximum size") is exactly the
`FIX:` comment in `OrderService.java`. The rules stop at "probable leak". The class table
holds the full answer (`Receipt` + map nodes + `Long` keys = a map keyed by order id holding
receipts). Joining those clues automatically is where an LLM (`--ai openai`) adds value.

**Clean up:** `Ctrl+C` in terminal 1.

---

# Incident C: Deadlock

## Phase 1: The Java app runs

**Terminal 1**:

```bash
java -Xmx256m -jar demo-shop/target/shopflow-orders.jar
```
```
ShopFlow Orders listening on http://localhost:8085  (pid 60908, 32 HTTP workers, max heap 256 MB)
Simulated customer traffic is ON (set TRAFFIC=0 to disable).
READY
[traffic]  5,391 req/s   p50     1.4 ms   p99     8.2 ms   errors 0   timeouts 0   | heap 62/256 MB, full GCs 0
[traffic]  5,506 req/s   p50     1.2 ms   p99    10.7 ms   errors 0   timeouts 0   | heap 32/256 MB, full GCs 0
[traffic]  5,496 req/s   p50     1.0 ms   p99    13.7 ms   errors 0   timeouts 0   | heap 54/256 MB, full GCs 0
```

## Phase 2: Something goes wrong

**The change:** the nightly **refund batch job** starts while customers are still checking
out. Each code path looks fine on its own (`OrderService.java`):

```java
// checkout (HTTP workers):   inventory → payments
synchronized (inventory) { inventory.reserve(...); synchronized (payments) { payments.charge(...); } }

// refund job:                payments → inventory   ← opposite order
synchronized (payments) { payments.refund(...); synchronized (inventory) { inventory.restock(...); } }
```

Sooner or later, a checkout thread holds `inventory` and waits for `payments` while the
refund job holds `payments` and waits for `inventory`. Neither can ever continue.

**Terminal 2**:

```bash
curl -s -X POST localhost:8085/incident/deadlock
```
```json
{"message":"Nightly refund batch job started while checkout traffic is live"}
```

**Terminal 1**:

```
[incident] Nightly refund batch job started while checkout traffic is live
[traffic]  1,559 req/s   p50     1.2 ms   p99     3.1 ms   errors 0   timeouts 40   | heap 79/256 MB, full GCs 0
[traffic]      0 req/s   p50     0.0 ms   p99     0.0 ms   errors 0   timeouts 40   | heap 80/256 MB, full GCs 0
[traffic]      0 req/s   p50     0.0 ms   p99     0.0 ms   errors 0   timeouts 80   | heap 83/256 MB, full GCs 0
```

```bash
curl -s -m 4 localhost:8085/stats
```
```
(no answer within 4 s)
```

### What we observed

- **0 requests per second.** Every one of the 40 customers times out (`timeouts 40`, then
  80 as they retry).
- Even `/stats` doesn't answer, because every HTTP worker is stuck.
- But the **process is still running**. No crash, no exception, nothing in the log, the
  CPU is idle and memory is fine. A basic health check that only asks "is the process
  alive?" would say everything is OK.

### The old way (optional)

```bash
jstack 60908 | wc -l        # 1956
jstack 60908 | sed -n '/Found one Java-level deadlock/,/Found 1 deadlock/p'
```
```
Found one Java-level deadlock:
=============================
"http-worker-1":
  waiting to lock monitor 0x000000012a02ef10 (object 0x00000007f004a990, a com.shopflow.PaymentService),
  which is held by "refund-batch-job"

"refund-batch-job":
  waiting to lock monitor 0x000000010751e260 (object 0x00000007f004a980, a com.shopflow.InventoryService),
  which is held by "http-worker-1"

Java stack information for the threads listed above:
===================================================
"http-worker-1":
	at com.shopflow.OrderService.placeOrder(OrderService.java:45)
	- waiting to lock <0x00000007f004a990> (a com.shopflow.PaymentService)
	- locked <0x00000007f004a980> (a com.shopflow.InventoryService)
	...
"refund-batch-job":
	at com.shopflow.OrderService.refund(OrderService.java:83)
	- waiting to lock <0x00000007f004a980> (a com.shopflow.InventoryService)
	- locked <0x00000007f004a990> (a com.shopflow.PaymentService)
	...
Found 1 deadlock.
```

The JVM itself detects the deadlock, but only if you know to take a thread dump and know
where in 1,956 lines to look.

## Phase 3: We run the CLI tool

```bash
./jtriage analyze --pid 60908 --ai none -o demo-shop/reports/deadlock.html
```

jtriage still works when the app's own HTTP API is completely frozen. It talks to the
JVM through the JDK tools, not through the application.

## Phase 4: The CLI tool at work

```
Target: local machine (pid 60908)
Collecting diagnostics...
  collecting thread dump (jstack) ...
  collecting class histogram (jcmd GC.class_histogram) ...
  collecting heap info (jcmd GC.heap_info) ...
  collecting GC stats (jstat -gc) ...
Analyzing evidence with built-in heuristics...

Root cause (95% confidence): Deadlock: threads are waiting on locks held by each other (e.g. "http-worker-1" waiting to lock com.shopflow.PaymentService <0x00000007f0043608>)
Report written to /Users/…/demo-shop/reports/deadlock.html
```

The evidence (shortened where marked):

```json
{
  "target": { "type": "local", "description": "local machine", "pid": 60908,
              "collected_at": "2026-11-29T01:05:45.028642Z" },
  "threads": {
    "total_threads": 130, "runnable_threads": 10, "blocked_threads": 33,
    "waiting_threads": 10, "timed_waiting_threads": 77,
    "deadlocks": 1,
    "blocked_details": [
      { "thread": "http-worker-1", "waiting_to_lock": "com.shopflow.PaymentService <0x00000007f0043608>" },
      { "thread": "http-worker-2", "waiting_to_lock": "com.shopflow.InventoryService <0x00000007f00435f8>" },
      { "thread": "http-worker-3", "waiting_to_lock": "com.shopflow.InventoryService <0x00000007f00435f8>" }
      // … more
    ]
  },
  "memory": { "heap_used_mb": 7.6, "heap_total_mb": 30.0, "heap_used_pct": 25.3, "metaspace_used_mb": 11.3,
              "top_classes": [ { "class_name": "byte[]", "instances": 27602, "size_mb": 2.6 } /* … */ ] },
  "gc": { "young_gc_count": 54, "young_gc_total_sec": 0.11, "full_gc_count": 2, "full_gc_total_sec": 0.06,
          "avg_young_pause_ms": 2.1, "avg_full_pause_ms": 29.5, "total_gc_time_sec": 0.17 }
}
```

Read the `blocked_details`: `http-worker-1` is one half of the deadlock (it waits for
`PaymentService`). `http-worker-2`, `-3`, and so on are **collateral damage**. They're
ordinary checkouts queued on `InventoryService`, which `http-worker-1` will never release.
That's how one deadlock between two threads takes down all 32 workers.

Rules: **`deadlocks: 1` > 0 (rule 1 ✓)**. Checked first, because it's the most certain
diagnosis there is: the JVM itself reported it.

## Phase 5: The report

```bash
open demo-shop/reports/deadlock.html
```

> **95% diagnosis confidence**
>
> **Summary:** The JVM has 1 Java-level deadlock(s). The threads involved are permanently
> stuck, and any request routed to them will hang indefinitely.
>
> **Root Cause Analysis:** Deadlock: threads are waiting on locks held by each other (e.g.
> "http-worker-1" waiting to lock com.shopflow.PaymentService <0x00000007f0043608>)
>
> **Evidence**
> - 130 threads: 10 RUNNABLE, 33 BLOCKED, 10 WAITING, 77 TIMED_WAITING
> - 1 Java-level deadlock(s) reported by jstack
> - Heap usage: 25.3% (7.6 of 30.0 MB)
> - Largest class in heap: byte[] (27602 instances, 2.6 MB)
> - Full GC: 3 collections, avg pause 30.0 ms
> - Young GC: 54 collections, avg pause 2.1 ms
>
> **Thread Analysis**
>
> | Total | RUNNABLE | BLOCKED | WAITING | TIMED_WAITING | Deadlocks |
> |---|---|---|---|---|---|
> | 130 | 10 | 33 | 10 | 77 | **1** |
>
> | Blocked thread | Waiting to lock |
> |---|---|
> | http-worker-1 | com.shopflow.PaymentService <0x00000007f0043608> |
> | http-worker-2 | com.shopflow.InventoryService <0x00000007f00435f8> |
> | http-worker-3 … http-worker-10 | com.shopflow.InventoryService <0x00000007f00435f8> |
>
> **Recommendations**
> - Inspect the deadlocked threads' stacks in the thread dump and enforce a single, consistent lock acquisition order
> - Replace nested synchronized blocks with a single lock, or use ReentrantLock.tryLock with a timeout
> - Consider lock-free structures (java.util.concurrent) for the contended state
>
> **Next Steps**
> ```
> jstack 60908    # confirm the same deadlock is still present
> jcmd 60908 Thread.print -l    # includes ownable synchronizers
> ```

**Check it against the truth:** the bug is two code paths taking the same two locks in
opposite order. The first recommendation ("enforce a single, consistent lock acquisition
order") is exactly the `FIX:` comment in `OrderService.refund()`.

**Clean up:** `Ctrl+C` in terminal 1. A deadlock can't be undone at runtime;
`/incident/reset` turns the flags off but can't free the stuck threads.

---

# Incident D: Long GC pauses

Captured with `demo-shop/demos/long-gc.sh` (built-in rules, `--ai none`).

## Phase 1: The Java app runs

This incident is partly in the **deploy configuration**, so the JVM starts with different
flags: the single-threaded Serial collector and a fixed 1.5 GB heap. (Needs ~2 GB free RAM.)

**Terminal 1**:

```bash
java -Xms1500m -Xmx1500m -XX:+UseSerialGC -jar demo-shop/target/shopflow-orders.jar
```

```text
ShopFlow Orders listening on http://localhost:8085  (pid 72275, 32 HTTP workers, max heap 1453 MB)
Simulated customer traffic is ON (set TRAFFIC=0 to disable).
READY
[traffic]  3,409 req/s   p50     2.7 ms   p99    34.2 ms   errors 0   timeouts 0   | heap 220/1453 MB, full GCs 0
[traffic]  4,141 req/s   p50     1.7 ms   p99    35.3 ms   errors 0   timeouts 0   | heap 310/1453 MB, full GCs 0
[traffic]  4,920 req/s   p50     1.3 ms   p99    26.4 ms   errors 0   timeouts 0   | heap 89/1453 MB, full GCs 0
```

With these flags and a small working set the service runs fine. The baseline report agrees:

```bash
./jtriage analyze --pid 72275 --ai none -o demo-shop/reports/long-gc-baseline.html
```

```text
Root cause (30% confidence): No clear JVM-level root cause in the collected evidence
```

## Phase 2: Something goes wrong

**The change that ships:** a "customers also bought" feature. It keeps an in-memory index of
~6 million small linked objects (a legitimately large working set, **not** a leak), and its
refresh job forces a GC (`RecommendationIndex.java`):

```java
while (!Thread.currentThread().isInterrupted()) {
    Thread.sleep(REFRESH_EVERY_MS);          // every 8 s
    long t = System.currentTimeMillis();
    System.gc(); // BUG: "reclaim the old index now"
    System.out.printf("[recommendations] index refreshed in %,d ms%n", System.currentTimeMillis() - t);
}
```

Three choices that are each harmless alone: Serial GC, a big object graph and an explicit
`System.gc()`. Together, every refresh is a stop-the-world Full GC in which **one** thread
traces millions of objects while every request thread is frozen.

**Terminal 2**:

```bash
curl -s -X POST localhost:8085/incident/long-gc
```

```json
{"message":"Recommendations feature enabled: building the in-memory index, refreshed every 8 s"}
```

**Terminal 1**:

```text
[traffic]  3,784 req/s   p50     1.7 ms   p99    39.2 ms   errors 0   timeouts 0   | heap 201/1453 MB, full GCs 1
[recommendations] index built: 6,000,000 relations in 2,022 ms
[traffic]  4,719 req/s   p50     1.0 ms   p99    21.4 ms   errors 0   timeouts 0   | heap 603/1453 MB, full GCs 1
[recommendations] index refreshed in 1,665 ms
[traffic]  4,009 req/s   p50     0.9 ms   p99    29.6 ms   errors 0   timeouts 0   | heap 526/1453 MB, full GCs 2
[traffic]  5,423 req/s   p50     0.9 ms   p99    18.2 ms   errors 0   timeouts 0   | heap 767/1453 MB, full GCs 2
[recommendations] index refreshed in 2,100 ms
[traffic]  3,529 req/s   p50     0.8 ms   p99    12.4 ms   errors 0   timeouts 0   | heap 526/1453 MB, full GCs 3
[traffic]  5,746 req/s   p50     0.8 ms   p99    10.8 ms   errors 0   timeouts 0   | heap 821/1453 MB, full GCs 3
[recommendations] index refreshed in 2,236 ms
[traffic]  3,329 req/s   p50     0.9 ms   p99    13.6 ms   errors 0   timeouts 0   | heap 522/1453 MB, full GCs 4
```

### What we observed

This is the subtle one:

- **Every refresh freezes the whole JVM for ~1.7–2.2 s.** In an earlier run on the same Mac
  some freezes were 3–5 s, and those showed up as customer **timeouts** (the simulated
  customers give up after 3 s).
- On the "dashboard", that only shows as **throughput dipping in every other window**
  (5,746 → 3,329 req/s).
- **p99 stays low** (10–30 ms). Only a few dozen of the ~20,000 requests in a window are caught
  in a freeze, which is well under 1%.
- The heap is **under half full**, and there are only a handful of Full GCs.

Nothing on the dashboard looks alarming, yet users hit random multi-second hangs. It's the
kind of problem that gets blamed on "the network".

### The old way (optional)

```bash
jstat -gcutil 72275
```

```text
  S0     S1     E      O      M     CCS    YGC     YGCT     FGC    FGCT     CGC    CGCT       GCT
  0.00   2.80  23.22  51.09  92.31  79.97     25     1.543     4     6.094     -         -     7.636
```

4 Full GCs took 6.094 s in total, so the average pause is **~1.5 s**. You have to do that
division yourself. The flags explain why:

```bash
jcmd 72275 VM.flags | tr ' ' '\n' | grep -E 'UseSerialGC|MaxHeapSize'
```

```text
-XX:MaxHeapSize=1577058304
-XX:SoftMaxHeapSize=1577058304
-XX:+UseSerialGC
```

And the heap itself looks unremarkable:

```bash
jcmd 72275 GC.heap_info
```

```text
 def new generation   total 462016K, used 258882K [...]
 tenured generation   total 1026752K, used 524602K [...]
   the space 1026752K,  51% used [...]
```

To connect these you need to know that Serial GC is single-threaded and stop-the-world, and
that the problem is **how long** each collection takes, not how full the heap is.

## Phase 3: We run the CLI tool

```bash
./jtriage analyze --pid 72275 --ai none -o demo-shop/reports/long-gc.html
```

## Phase 4: The CLI tool at work

```text
Target: local machine (pid 72275)
Collecting diagnostics...
  collecting thread dump (jstack) ...
  collecting class histogram (jcmd GC.class_histogram) ...
  collecting heap info (jcmd GC.heap_info) ...
  collecting GC stats (jstat -gc) ...
Analyzing evidence with built-in heuristics...

Root cause (60% confidence): Long GC pauses: heap sizing or collector choice is inadequate for the workload
Report written to /Users/…/demo-shop/reports/long-gc.html
```

The evidence (taken a few seconds later, after more refreshes; shortened where marked):

```json
{
  "gc": {
    "young_gc_count": 27, "young_gc_total_sec": 1.61,
    "full_gc_count": 7, "full_gc_total_sec": 11.14,
    "avg_young_pause_ms": 59.7, "avg_full_pause_ms": 1591.3, "total_gc_time_sec": 12.75
  },
  "memory": {
    "heap_used_mb": 585.0, "heap_total_mb": 1453.9, "heap_used_pct": 40.2, "metaspace_used_mb": 11.4,
    "top_classes": [
      { "class_name": "byte[]",                                    "instances": 6027774, "size_mb": 186.9 },
      { "class_name": "com.shopflow.RecommendationIndex$Relation", "instances": 6000000, "size_mb": 183.1 },
      { "class_name": "java.lang.String",                          "instances": 6023418, "size_mb": 137.9 }
      // … top 15
    ]
  }
}
```

The rules in order:

- no deadlock (rule 1 ✗);
- heap 40% < 85% (rule 2 ✗);
- 0 BLOCKED threads (rule 3 ✗);
- **average Full GC pause 1,591 ms ≥ 1,000 ms (rule 4 ✓)**.

The top classes also show *what* the GC is tracing: exactly 6,000,000
`RecommendationIndex$Relation` objects, each with its `String` key (and that String's `byte[]`).

## Phase 5: The report

```bash
open demo-shop/reports/long-gc.html
```

> **60% diagnosis confidence**
>
> **Summary:** Full GC pauses average 1574.3 ms, long enough to cause visible latency spikes
> and timeouts even though the heap is not exhausted.
>
> **Root Cause Analysis:** Long GC pauses: heap sizing or collector choice is inadequate for the workload
>
> **Evidence**
> - 136 threads: 10 RUNNABLE, 0 BLOCKED, 41 WAITING, 85 TIMED_WAITING
> - Heap usage: 35.6% (517.6 of 1453.9 MB)
> - Largest class in heap: byte[] (6027751 instances, 186.9 MB)
> - Full GC: 6 collections, avg pause 1574.3 ms
> - Young GC: 26 collections, avg pause 59.7 ms
>
> **Recommendations**
> - Switch to a low-pause collector (G1 is the default; consider ZGC for large heaps)
> - Right-size the heap so Full GCs become rare
> - Reduce allocation rate in hot paths
>
> **Next Steps**
>
> ```text
> jstat -gcutil 72275 1000 10
> jcmd 72275 VM.flags    # check current GC and heap flags
> ```

**Check it against the truth:** the `FIX:` comment in `RecommendationIndex.java` lists three
things. The report gets the collector right (G1/ZGC) and points at the JVM flags to check.
It **doesn't** mention the `System.gc()` call: the rules only see GC numbers, not *who*
triggered the collections. An LLM reading the same evidence (millions of `Relation` objects +
Full GCs at regular intervals with a heap under half full) has a chance to suspect explicit GC
calls. That makes this incident a good one for comparing `--ai none` with `--ai openai`.

**Clean up:** `Ctrl+C` in terminal 1.

---

# Summary: the four incidents side by side

| | Lock contention | Memory leak | Deadlock | Long GC pauses |
|---|---|---|---|---|
| **Trigger** | `curl -X POST localhost:8085/incident/lock-contention` | `…/incident/memory-leak` | `…/incident/deadlock` | `…/incident/long-gc` (+ start with `-XX:+UseSerialGC`) |
| **Wait before analyzing** | ~10 s | ~30–50 s | ~10 s | ~30–40 s (3 refreshes) |
| **Dashboard symptom** | 5k → 53 req/s, p99 2.9 s; CPU/heap/GC normal | heap pinned at 99%, ~45 Full GCs/s, −60% throughput | 0 req/s, all timeouts, process "alive" | throughput dips every other window; p99 low; heap < 50% |
| **What the dashboard can't tell you** | which lock, which code | leak or small heap; which objects | that it's a deadlock, between whom | that the JVM freezes for seconds, and why |
| **Raw data to read by hand** | 2,091-line thread dump | GC stats + histogram | 1,956-line thread dump | GC counters + JVM flags |
| **Rule that fired** | #3 BLOCKED ≥ 5 | #2 heap ≥ 85% + Full GC ≥ 10 | #1 deadlocks > 0 | #4 avg Full GC pause ≥ 1 s |
| **jtriage verdict** | Lock contention (65%) on `PricingService` | Leak / GC thrashing (75%), `Receipt` objects in top classes | Deadlock (95%) `http-worker-1` ↔ `refund-batch-job` | Long GC pauses (60%), avg ~1.6 s |
| **Matches the real fix?** | yes: I/O out of the lock | yes: bounded cache | yes: consistent lock order | partly: G1/ZGC yes; `System.gc()` not named |

**The point of the experiment:** phase 2 tells you **that** the service is broken. Phase 5
tells you **why**, and **where in the code**. In between, jtriage did in about 2 seconds,
with no access to the source and nothing installed in the app, what otherwise means running
four JDK commands and reading thousands of lines under pressure.

## Running all of this as a script

Each incident above has a guided script that runs every phase and step in this document,
printing each command before it runs it and pausing between phases:

```bash
demo-shop/demos/lock-contention.sh     # Incident A
demo-shop/demos/memory-leak.sh         # Incident B
demo-shop/demos/deadlock.sh            # Incident C
demo-shop/demos/long-gc.sh             # Incident D
```

Options: `NO_PAUSE=1`, `NO_OPEN=1`, `KEEP=1`, and `AI=none|openai|ollama` / `MODEL=…` for the
diagnosis backend. Without `AI`, the scripts use `jtriage.properties` if one exists, otherwise
the built-in rules. For an LLM-written diagnosis:

```bash
AI=openai demo-shop/demos/long-gc.sh                 # key from jtriage.properties or OPENAI_API_KEY
AI=ollama MODEL=llama3.2 demo-shop/demos/memory-leak.sh
```

The evidence JSON in Phase 4 comes from `demo-shop/tools/DumpEvidence.java`:
`java -cp target/jtriage.jar demo-shop/tools/DumpEvidence.java <pid>`.
