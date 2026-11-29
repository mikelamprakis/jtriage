# jtriage

**Triage a sick JVM in seconds.** Point jtriage at a running Java process (local, over SSH, or
inside a Kubernetes pod). It collects the diagnostics for you, turns them into structured
evidence, works out the most likely root cause and writes a single-file HTML report: what's
wrong, how sure it is, the evidence, the fix and the next commands to run.

No agent in the target application, no restart, no manual reading of thread dumps.

[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Java 21+](https://img.shields.io/badge/java-21%2B-orange.svg)
![Version 0.1.0](https://img.shields.io/badge/version-0.1.0-lightgrey.svg)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/jtriage-report-hero-dark.png">
  <img alt="jtriage report for a deadlocked JVM: summary, 95% confidence, key figures and root cause"
       src="docs/images/jtriage-report-hero.png">
</picture>

---

## Contents

- [Why jtriage](#why-jtriage)
- [Features](#features)
- [Quick start](#quick-start)
- [Try it on a service you can break](#try-it-on-a-service-you-can-break)
- [Usage](#usage)
- [AI backends and configuration](#ai-backends-and-configuration)
- [The report](#the-report)
- [How it works](#how-it-works)
- [Development](#development)
- [Limitations](#limitations)
- [Contributing](#contributing)
- [License](#license)

## Why jtriage

When a Java service slows down or stops answering, the dashboards tell you *that* it is sick,
rarely *why*. The answer is usually sitting in the JVM: a thread dump, a class histogram, GC
counters. But a thread dump is a couple of thousand lines, and reading it well under incident
pressure is a skill few people on a team have.

jtriage does that first pass for you. It runs the standard JDK tools against the process,
extracts the facts that matter (blocked threads and the lock they wait on, deadlocks, heap
occupancy, the biggest classes, Full GC counts and pauses), and reasons over those facts,
either with built-in rules or with an LLM. You get a diagnosis you can act on and the exact
commands to dig further.

## Features

- **Three kinds of target, one command:** a local PID, `--host user@server` over SSH, or
  `--pod name --namespace ns` through `kubectl exec`.
- **Nothing to install in production.** It only uses the JDK tools already on the target
  (`jps`, `jstack`, `jcmd`, `jstat`).
- **Evidence, not raw logs.** Raw output is parsed into a small JSON document. That document is
  the only thing the analysis (or the LLM) ever sees.
- **Works offline.** Built-in rules detect deadlocks, memory pressure / GC thrashing, lock
  contention and long GC pauses with no network access at all.
- **Optional LLM analysis.** Use OpenAI, any OpenAI-compatible API (OpenRouter, a gateway, a
  self-hosted server) or a local Ollama model. If the call fails, jtriage falls back to the
  built-in rules and says so in the report.
- **A report you can share.** One self-contained HTML file with no external requests. It has
  light and dark themes and prints cleanly.

## Quick start

**Requirements**

| Where | Needs |
| --- | --- |
| Your machine | Java 21+, Maven (to build) |
| The target JVM's machine or container | JDK tools on the `PATH` (`jps`, `jstack`, `jcmd`, `jstat`). A JRE-only image does not have them. |
| `--host` targets | Key-based SSH access (jtriage runs `ssh` in batch mode, so there are no password prompts) |
| `--pod` targets | `kubectl` configured, with permission to `exec` into the pod |

**Build and run**

```bash
git clone https://github.com/mikelamprakis/jtriage.git
cd jtriage
mvn package                        # builds target/jtriage.jar and runs the tests

./jtriage list                     # JVMs running on this machine
./jtriage analyze --pid 12345      # writes report.html
open report.html                   # macOS; use xdg-open on Linux
```

`./jtriage` is a small wrapper for `java -jar target/jtriage.jar`. With no LLM configured,
`analyze` tries a local Ollama and falls back to the built-in rules if Ollama isn't running.
Add `--ai none` to skip the LLM entirely.

## Try it on a service you can break

[`demo-shop/`](demo-shop) is a small, realistic order service (an HTTP API on 32 worker
threads with its own simulated customer traffic of about 5,000 req/s) with four real bugs you
can switch on while it runs. Each guided script starts the service, shows healthy numbers,
triggers the incident, shows "the old way" of investigating it by hand, then runs jtriage
and opens the report:

```bash
demo-shop/demos/deadlock.sh
demo-shop/demos/memory-leak.sh
demo-shop/demos/lock-contention.sh
demo-shop/demos/long-gc.sh          # needs ~2 GB free RAM
```

| Incident | What breaks | What jtriage reports |
| --- | --- | --- |
| `deadlock` | A refund job and checkout take the same two locks in opposite order | Java-level deadlock on `InventoryService` / `PaymentService` |
| `memory-leak` | Every receipt is cached in a static map that is never cleared | Heap at 99%, hundreds of Full GCs, the leaking classes |
| `lock-contention` | A `synchronized` method calls a slow tax API while holding the lock | ~30 of 32 workers BLOCKED on the same monitor |
| `long-gc` | Serial GC plus a large live set and explicit `System.gc()` calls | Full GC pauses averaging over a second |

Script options: `NO_PAUSE=1` runs without Enter prompts, `NO_OPEN=1` doesn't open the
browser, `KEEP=1` leaves the service running, and `AI=none|openai|ollama` with `MODEL=…`
picks the backend. See [demo-shop/README.md](demo-shop/README.md) and the step-by-step
[demo-shop/WALKTHROUGH.md](demo-shop/WALKTHROUGH.md).

## Usage

```bash
# Local JVM
./jtriage analyze --pid 12345

# Remote VM over SSH (AWS, GCP, DigitalOcean, any Linux host)
./jtriage analyze --host ubuntu@10.0.3.17

# Kubernetes pod
./jtriage analyze --pod payment-service-7d9f --namespace prod
./jtriage analyze --pod payment-service-7d9f --namespace prod --container app
```

For `--host` and `--pod`, `--pid` is optional. If exactly one JVM is running there, jtriage
finds it with `jps`. If there are several, it lists them and asks you to pick one.

### Commands

| Command | What it does |
| --- | --- |
| `jtriage analyze` | Collect diagnostics, analyze them and write the HTML report |
| `jtriage list` | List JVM processes on the target (PID and main class) |
| `jtriage resolve <name>` | Find PIDs whose main class or jar contains `<name>` (case-insensitive) |
| `jtriage version` | Print the version |

`list` and `resolve` accept the same `--host`, `--pod`, `--namespace` and `--container`
options as `analyze`. Every command supports `--help`.

### `analyze` options

| Option | Description |
| --- | --- |
| `--pid <pid>` | JVM process id. Required for local targets. |
| `--host <user@host>` | Run over SSH on this host. |
| `--pod <name>` | Run inside this Kubernetes pod. |
| `--namespace <ns>` | Pod namespace (default `default`). |
| `--container <name>` | Container in a multi-container pod. |
| `-o, --output <file>` | Report path (default `report.html`). |
| `--ai <backend>` | `auto`, `openai`, `ollama` or `none` (see below). |
| `--model <name>` | Model to use (defaults: `gpt-4o-mini` for OpenAI, `llama3.2` for Ollama). |
| `--ollama-url <url>` | Ollama base URL (default `http://localhost:11434`). |
| `--config <file>` | Settings file to use instead of the default lookup. |
| `--heap-dump` | Also write a heap dump with `jcmd GC.heap_dump`. Local runs write it to the current directory; remote runs write `/tmp/heapdump-<pid>.hprof` on the target. |
| `--native-memory` | Also run `jcmd VM.native_memory summary` (the JVM must have NMT enabled). |

A heap dump pauses the JVM while it is written and can be as large as the heap. Use it
deliberately in production.

## AI backends and configuration

| `--ai` | Behaviour |
| --- | --- |
| `auto` (default) | OpenAI if an API key is configured, otherwise local Ollama |
| `openai` | OpenAI or any OpenAI-compatible endpoint. Requires an API key. |
| `ollama` | A local Ollama model |
| `none` | Built-in rules only. Nothing leaves your machine. |

### What is sent to the LLM

Only the structured evidence JSON, never raw thread dumps or logs. It contains thread counts
and states, the names of up to 10 blocked threads and the lock each one waits on, heap and
metaspace figures, the 15 largest classes by retained size, and GC counts and timings. Class
and thread names can reveal how your application is built. If that matters, use `--ai none`
or a local Ollama model.

A trimmed example:

```json
{
  "target":  { "type": "local", "description": "local machine", "pid": 84130 },
  "threads": { "total_threads": 129, "blocked_threads": 1, "deadlocks": 0, "blocked_details": [] },
  "memory":  { "heap_used_mb": 252.2, "heap_total_mb": 256.0, "heap_used_pct": 98.5,
               "top_classes": [ { "class_name": "byte[]", "instances": 87961, "size_mb": 240.6 } ] },
  "gc":      { "full_gc_count": 556, "avg_full_pause_ms": 18.8, "total_gc_time_sec": 11.87 }
}
```

The model is asked to return JSON with `summary`, `root_cause`, `confidence`, `evidence`,
`recommendations` and `next_steps`. jtriage extracts and normalizes that JSON, clamping the
confidence to 0–100 and filling in missing fields. If the response can't be parsed, it falls
back to the built-in rules.

### Settings file

Keep the API key and defaults in a properties file rather than in your shell environment:

```bash
mkdir -p ~/.jtriage
cp jtriage.properties.example ~/.jtriage/jtriage.properties
chmod 600 ~/.jtriage/jtriage.properties    # jtriage warns if others can read a file holding a key
```

```properties
ai=openai
model=gpt-4o-mini
openai.api.key=sk-...
# Any OpenAI-compatible endpoint, e.g. OpenRouter (then use vendor/model names):
#openai.base.url=https://openrouter.ai/api/v1
#ollama.url=http://localhost:11434
```

jtriage looks for the file in this order: `--config <file>`, `$JTRIAGE_CONFIG`,
`./jtriage.properties`, `~/.jtriage/jtriage.properties`. Each run prints which file it used.
`jtriage.properties` is gitignored. Commit only the `.example` file.

For every setting, a CLI flag beats an environment variable, which beats the file:

| File key | Environment variable | Flag |
| --- | --- | --- |
| `ai` | `JTRIAGE_AI` | `--ai` |
| `model` | `JTRIAGE_MODEL` | `--model` |
| `openai.api.key` | `OPENAI_API_KEY` | — |
| `openai.base.url` | `OPENAI_BASE_URL` | — |
| `ollama.url` | `OLLAMA_URL` | `--ollama-url` |

**Choosing a model.** Small local models give noticeably weaker diagnoses. In one test
run, `gpt-4o-mini` described a real deadlock as mere "thread contention". The built-in rules
flag a deadlock reported by `jstack` every time. Use a capable model, and treat the confidence score as
the model's own estimate, not a guarantee.

### Built-in rules

Used with `--ai none`, or as the fallback when an LLM call fails. They are applied in order,
and the first match wins:

| # | Condition | Diagnosis | Confidence |
| --- | --- | --- | --- |
| 1 | `jstack` reports a Java-level deadlock | Deadlock | 95% |
| 2 | Heap ≥ 85% used **and** ≥ 10 Full GCs | Memory pressure: probable leak or undersized heap | 75% |
| 3 | ≥ 5 threads BLOCKED, or ≥ 25% of all threads | Lock contention | 65% |
| 4 | Average Full GC pause ≥ 1 s | Long GC pauses (collector / heap sizing) | 60% |
| — | None of the above | No clear JVM-level root cause | 30% |

The last case matters as much as the others: on a healthy JVM jtriage says so, instead of
inventing a problem.

## The report

Each run writes one HTML file (`report.html` by default) with no external dependencies. You
can attach it to a ticket, send it in Slack or archive it with the incident.

| Section | Contents |
| --- | --- |
| Header | Target, PID, collection time, analysis engine |
| Summary | The diagnosis in plain language, with a confidence score (High / Moderate / Low) |
| Key figures | Heap used, threads, blocked threads and deadlocks, Full GCs, time in GC |
| Root Cause Analysis | The single most likely cause |
| Evidence | The data points behind the diagnosis |
| Thread Analysis | Thread-state distribution, deadlock count, blocked threads and the lock each waits on |
| Memory Analysis | Heap occupancy, metaspace, top classes by retained size |
| GC Analysis | Young and Full GC counts, total time and average pause |
| Recommendations | Fixes, most impactful first |
| Next Steps | Commands to run next, each with a copy button |
| Collection Notes | Anything that could not be collected, AI fallbacks, heap dump location |

The **Auto / Light / Dark** switch in the header follows your system setting by default and
remembers your choice. Printing or saving as PDF always uses the light theme.

Reports from the demo service, produced by the built-in rules (click for the full page):

| Deadlock | Memory leak |
| --- | --- |
| [![Deadlock report](docs/images/jtriage-deadlock-report-4x5.png)](docs/images/jtriage-deadlock-report-full.png) | [![Memory leak report](docs/images/jtriage-memory-leak-report-4x5.png)](docs/images/jtriage-memory-leak-report-full.png) |

## How it works

```
 jtriage analyze
   │
   ├─ TargetResolver ──────── --pid → local · --host → ssh · --pod → kubectl exec
   │                          all behind one interface: ExecutionTarget.execute(command)
   ├─ DiagnosticCollector ─── jstack · jcmd GC.class_histogram · jcmd GC.heap_info · jstat -gc
   │                          (+ optional heap dump / native memory). A failed step becomes a note, not a crash.
   ├─ EvidenceNormalizer ──── raw text → Evidence { threads, memory, gc }  (structured JSON)
   ├─ AiEngine ────────────── LLM over the evidence JSON, or HeuristicAnalyzer; falls back on failure
   │                          → Diagnosis { summary, root_cause, confidence, evidence, recommendations, next_steps }
   └─ HtmlReportGenerator ─── one self-contained report.html
```

### Project layout

```
src/main/java/dev/jtriage/
  cli/        picocli commands: analyze, list, resolve, version
  exec/       ExecutionTarget + Local / SSH / Kubernetes implementations, TargetResolver
  collect/    DiagnosticCollector, JVM discovery via jps
  evidence/   parsers for thread dumps, class histograms, heap info and jstat output
  ai/         AiEngine, OpenAI and Ollama clients, prompt, response parser, built-in rules
  report/     HtmlReportGenerator
  config/     jtriage.properties loading and precedence
demo-shop/    the breakable demo service, guided scripts and walkthrough
```

## Development

```bash
mvn test       # parser, rule, config and report tests
mvn package    # tests + fat jar at target/jtriage.jar
```

The runtime dependencies are [picocli](https://picocli.info) for the CLI and Jackson for JSON.
HTTP calls to the LLM use the JDK's `java.net.http` client.

Common extension points:

- **New target type:** implement `ExecutionTarget` (`execute`, `description`, `type`) and wire
  it into `TargetResolver`.
- **New rule:** add a case to `HeuristicAnalyzer` and a test in `HeuristicAnalyzerTest`. Keep
  rules conservative, because a false diagnosis costs more than "no clear cause".
- **New LLM provider:** implement `AiClient`. Anything OpenAI-compatible already works through
  `openai.base.url`.
- **New evidence:** parse it in `evidence/`, add it to `Evidence`, then render it in
  `HtmlReportGenerator`. The LLM sees it automatically through the evidence JSON.

## Limitations

jtriage is an early (0.1) tool with a deliberately narrow scope:

- **It takes a snapshot, not a recording.** It sees the JVM at one moment, so run it while the
  problem is happening. It does not monitor continuously.
- **It only finds JVM-level causes.** Slow databases, downstream services or network issues
  show up only indirectly, for example as threads waiting on I/O.
- **The target needs JDK tools.** Many slim container images ship only a JRE. Add the JDK
  tools to the image, or use an ephemeral debug container.
- **`--native-memory` output is collected but not yet analyzed** or shown in the report.
- **Remote heap dumps stay on the target.** They are not copied back to your machine.
- **LLM output can be wrong.** The report always shows the evidence next to the conclusion so
  you can check it.

Planned directions include JFR recording analysis, comparing several snapshots over time, and
triggering from alerts.

## Contributing

Issues and pull requests are welcome. For a bug in a diagnosis, the most useful thing you can
attach is the evidence JSON together with the report. To print the evidence JSON for a local
JVM:

```bash
java -cp target/jtriage.jar demo-shop/tools/DumpEvidence.java <pid>
```

Remove anything sensitive (class and thread names) before posting. Please run `mvn test`
before opening a pull request.

## License

[MIT](LICENSE) © 2026 Michail Lamprakis
