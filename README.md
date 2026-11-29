# jtriage

**Triage a sick JVM in seconds.** Point jtriage at a running JVM (local process, SSH host, or
Kubernetes pod). It collects the diagnostics for you (thread dump, class histogram, heap info,
GC stats), turns them into structured evidence and works out the most likely root cause. It
uses built-in rules, or an LLM (OpenAI-compatible or local Ollama) if you configure one. The
result is a **self-contained HTML report**: what's wrong, the evidence, the fix and the next
commands to run.

Nothing is installed in the target application, and it doesn't need a restart.

```
running JVM  →  jstack / jcmd / jstat  →  structured JSON evidence  →  LLM  →  report.html
```

## Build

Requires Java 21+ and Maven.

```bash
mvn package          # builds target/jtriage.jar (fat jar) and runs the tests
```

## Try it on a live demo service

`demo-shop/` is a realistic order service (HTTP API + built-in customer traffic) you can break
while it runs: memory leak, lock contention, deadlock or long GC pauses. One guided script per
incident runs every step, from healthy app to report:

```bash
demo-shop/demos/lock-contention.sh     # also: memory-leak.sh, deadlock.sh, long-gc.sh
```

See [demo-shop/README.md](demo-shop/README.md) and the step-by-step
[demo-shop/WALKTHROUGH.md](demo-shop/WALKTHROUGH.md).

## Usage

```bash
# Local JVM
./jtriage analyze --pid 12345

# Remote VM over SSH
./jtriage analyze --host user@ec2-instance

# Kubernetes pod
./jtriage analyze --pod payment-service --namespace prod

# Utilities
./jtriage list                    # list JVMs on the target (works with --host / --pod too)
./jtriage resolve payment         # resolve a main-class name to PID(s)
./jtriage version
```

For `--host` / `--pod` targets, `--pid` is optional when exactly one JVM is running there —
jtriage discovers it with `jps`. The target machine/container must have JDK tools
(`jps`, `jstack`, `jcmd`, `jstat`) on its PATH.

### AI backends

| Flag | Behavior |
|---|---|
| `--ai auto` (default) | OpenAI if an API key is configured (env or `jtriage.properties`), otherwise local Ollama |
| `--ai ollama` | Local Ollama (`--ollama-url`, default `http://localhost:11434`) |
| `--ai openai` | OpenAI or any OpenAI-compatible API (requires an API key) |
| `--ai none` | No LLM — built-in rule-based heuristics only |

### Settings file (API key without exporting env vars)

Put settings and secrets in `jtriage.properties` instead of the environment:

```bash
mkdir -p ~/.jtriage
cp jtriage.properties.example ~/.jtriage/jtriage.properties
chmod 600 ~/.jtriage/jtriage.properties      # jtriage warns if others can read a file with a key
# edit it: openai.api.key=sk-..., model=..., optionally openai.base.url=https://openrouter.ai/api/v1
./jtriage analyze --pid 12345                # picks the file up automatically
```

The file is looked up in this order: `--config <file>`, `$JTRIAGE_CONFIG`, `./jtriage.properties`
(gitignored), `~/.jtriage/jtriage.properties`. The run prints `Config: <path>` so you can see
which one was used. For every setting a CLI flag beats an environment variable, which beats
the file:

| File key | Environment variable | Flag |
|---|---|---|
| `ai` | `JTRIAGE_AI` | `--ai` |
| `model` | `JTRIAGE_MODEL` | `--model` |
| `openai.api.key` | `OPENAI_API_KEY` | — |
| `openai.base.url` | `OPENAI_BASE_URL` | — |
| `ollama.url` | `OLLAMA_URL` | `--ollama-url` |

`openai.base.url` takes any OpenAI-compatible endpoint, e.g. OpenRouter
(`https://openrouter.ai/api/v1`, with `vendor/model` names such as `openai/gpt-4o-mini`).

Pick the model with `--model` (defaults: `llama3.2` for Ollama, `gpt-4o-mini` for OpenAI).
Small local models produce noticeably weaker diagnoses; if the AI call fails, jtriage
falls back to the heuristics automatically and notes this in the report.

### Extra collection

```bash
./jtriage analyze --pid 12345 --native-memory   # jcmd VM.native_memory (requires NMT enabled)
./jtriage analyze --pid 12345 --heap-dump       # jcmd GC.heap_dump (written on the target)
```

## Output

`report.html` (override with `-o`): a single-file report with Summary, Root Cause Analysis,
Evidence, Thread Analysis (state counts, deadlocks, blocked-thread details), Memory Analysis
(heap usage, top classes by size), GC Analysis (counts and average pauses), Recommendations,
and Next Steps — plus the diagnosis confidence score, target info, and timestamp.

## Architecture

```
CLI (picocli)
 └─ TargetResolver          --pid → local · --host → SSH · --pod → kubectl exec
     └─ ExecutionTarget     interface { String execute(String command); }
         └─ DiagnosticCollector    jstack · jcmd GC.class_histogram · jcmd GC.heap_info · jstat -gc
             └─ EvidenceNormalizer  raw text → structured JSON (threads / memory / gc)
                 └─ AiEngine        prompt + LLM call, heuristic fallback
                     └─ HtmlReportGenerator → report.html
```

Raw JVM logs are never sent to the LLM — only the normalized evidence JSON.

## License

[MIT](LICENSE) © 2026 Michail Lamprakis
