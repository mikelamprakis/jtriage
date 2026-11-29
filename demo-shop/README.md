# ShopFlow Orders: a service to break, then diagnose

A small but realistic Java 21 order service (plain JDK, no dependencies): an HTTP API on 32
worker threads, a catalog, inventory, payments, pricing, and **its own simulated customer
traffic** (~5,000 req/s). It has four real bugs, each switched on at runtime the way a bad
deploy, a feature flag or a batch job would switch it on. You watch the service get sick, then point the
jtriage at it.

## Guided demo scripts (recommended)

One script per incident. Each runs every phase of [WALKTHROUGH.md](WALKTHROUGH.md), prints
each command before running it, and pauses between phases so you can talk over it:

```bash
demo-shop/demos/lock-contention.sh
demo-shop/demos/memory-leak.sh
demo-shop/demos/deadlock.sh
demo-shop/demos/long-gc.sh          # needs ~2 GB free RAM (1.5 GB heap)
```

| Phase | Steps in each script |
|---|---|
| 1. The Java app runs | build if needed · start the service · watch healthy traffic · `jtriage resolve` · `/stats` · baseline report |
| 2. Something goes wrong | show the buggy code · trigger the incident · watch the log · `/stats` · "the old way" (`jstack` / `jstat` / histogram by hand) |
| 3. Run the CLI tool | `./jtriage analyze --pid …` with each flag explained |
| 4. The CLI tool at work | the collection steps · the evidence JSON (via `tools/DumpEvidence.java`) · which rule fired |
| 5. The report | key sections printed in the terminal · HTML opened in the browser |

Options: `NO_PAUSE=1` (no Enter prompts), `NO_OPEN=1`, `KEEP=1` (leave the app running),
`AI=none|openai|ollama`, `MODEL=…`. Without `AI`, the scripts use `jtriage.properties` if one
exists, otherwise the built-in rules. Run all four back to back:

```bash
for d in lock-contention memory-leak deadlock long-gc; do NO_PAUSE=1 demo-shop/demos/$d.sh; done
```

## Running it by hand

[WALKTHROUGH.md](WALKTHROUGH.md) replays every incident by hand with the real output of every
command, phase by phase. The commands, run from the repository root:

```bash
(cd demo-shop && mvn -q package)                                  # build the service
java -Xmx256m -jar demo-shop/target/shopflow-orders.jar          # terminal 1: run it, logs every 5 s
./jtriage resolve shopflow                                        # terminal 2: find the PID
./jtriage analyze --pid <PID> --ai none -o demo-shop/reports/baseline.html   # healthy report
curl -X POST localhost:8085/incident/lock-contention             # break it (or memory-leak / deadlock / long-gc)
curl -s localhost:8085/stats                                      # the "dashboard" numbers
./jtriage analyze --pid <PID> -o demo-shop/reports/lock-contention.html      # diagnose it
curl -X POST localhost:8085/incident/reset                       # flags off (a deadlock needs a restart)
```

Stop the service with `Ctrl+C` in terminal 1, or `pkill -f shopflow-orders.jar` if a demo
script left it running (`KEEP=1`). `long-gc` needs different JVM flags at start:
`java -Xms1500m -Xmx1500m -XX:+UseSerialGC -jar demo-shop/target/shopflow-orders.jar`.

## The four incidents

| Incident | The change that "shipped" | What the dashboard shows | What jtriage finds |
|---|---|---|---|
| `memory-leak` | Flag `receipt-redownload`: every PDF receipt goes into a static `ConcurrentHashMap`, never evicted (`OrderService`) | Throughput down ~60%, p99 1 → 80 ms, heap flat at 99% | Heap 99%, 1,000+ Full GCs, `byte[]` + `OrderService$Receipt` + `ConcurrentHashMap$Node` + `Long` on top → leak / GC thrashing (75%) |
| `lock-contention` | Flag `tax-provider-v2`: a `synchronized` method makes a 40 ms tax-API call while holding the lock (`PricingService`) | 5,000 → 60 req/s, p99 ~2.8 s, CPU idle, heap fine | ~30 of 32 workers BLOCKED on the same `PricingService` monitor → lock contention (65%) |
| `long-gc` | Deploy uses `-XX:+UseSerialGC`; a recommendations index keeps ~6M objects alive; its refresh job calls `System.gc()` (`RecommendationIndex`) | Throughput dips every other 5 s window; p99 stays low; heap under half full | Full GC pauses averaging ~1.5 s → collector / heap sizing problem (60%) |
| `deadlock` | Refund batch job locks payments → inventory; checkout locks inventory → payments (`OrderService.refund`) | 0 req/s, every request times out, process still "up" | Java-level deadlock between `refund-batch-job` and an `http-worker`, on `InventoryService` / `PaymentService` (95%) |

The comment on each bug in the source explains the proper fix, so you can check whether the
report's recommendations agree.

## Talk track: why the tool helps

1. **Healthy.** Show the service log (5k req/s, p99 under 10 ms) and the baseline report: nothing wrong, low confidence. The tool doesn't make problems up.
2. **The incident.** Break it. The logs show *that* it's broken: latency jumps, throughput drops. They don't say *why*. In lock-contention the CPU is idle and memory is fine, so the usual dashboards point nowhere.
3. **The old way.** Run `jstack <PID> | wc -l`: about 2,000 lines of thread dump, plus a histogram and GC counters, all to be read by hand under pressure. Only someone who has done it many times can read them quickly.
4. **jtriage.** `./jtriage analyze --pid <PID>` takes a few seconds and gives one page: root cause, confidence, the evidence it used, the exact lock or class involved, the fix, and the next commands to run.
5. **Anywhere.** The same command works with `--host user@server` or `--pod name --namespace prod`, with nothing installed in the app.

## Service settings

| Variable | Effect |
|---|---|
| `PORT=8085` | port the service listens on |
| `TRAFFIC=0` | don't start the built-in simulated customers |

Run the demos with `AI=openai` as well. The rules only say "probable leak"; an LLM can link
`Receipt` + `ConcurrentHashMap$Node` + `Long` keys into "unbounded receipt cache keyed by
order id".
