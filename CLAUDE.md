
# jtriage

## Overview

jtriage is a distributed diagnostic tool that analyzes running JVM applications across:

- Local processes
- SSH-accessible servers (AWS, GCP, DigitalOcean, Render VMs)
- Kubernetes pods

It automatically collects JVM diagnostic data (thread dumps, heap histograms, GC stats, optional heap dumps), transforms them into structured evidence, and uses an LLM (local via Ollama or remote via API) to generate a root cause analysis report.

The final output is a **self-contained HTML report** explaining:

- What is wrong
- Why it is happening
- Evidence supporting the diagnosis
- Recommended fixes
- Next debugging commands

---

# Core Goal

Turn this:

```

A running JVM process (or pod or VM)

```

into this:

```

Human-readable performance diagnosis report (HTML)

```

---

# Key Design Principle

The system must NEVER depend on:

- Manual heap dump analysis by user
- Manual thread dump interpretation
- Manual GC log reading

Instead:

> The system collects raw JVM evidence → normalizes it → lets AI reason over it → produces structured diagnosis.

---

# Supported Execution Targets

The tool must support 3 environments:

## 1. Local JVM

Input:
```

--pid 12345

```

Mechanism:
- jps
- jstack
- jcmd
- jmap (optional)

---

## 2. Remote VM (SSH-based)

Input:
```

--host user@ec2-instance

```

Mechanism:
- SSH execution of JVM commands
- Remote collection of outputs
- Transfer results back locally

---

## 3. Kubernetes

Input:
```

--pod payment-service
--namespace prod

```

Mechanism:
- kubectl exec
- JVM commands executed inside container
- Output streamed back

---

# System Architecture

```

CLI Layer
↓
Target Resolver (PID / SSH / K8s)
↓
Execution Layer (runs JVM commands)
↓
Diagnostic Collector

* Thread Dump (jstack)
* Heap Histogram (jcmd)
* GC stats
* Optional Heap Dump
  ↓
  Evidence Normalizer
* Converts raw logs → structured JSON
  ↓
  AI Analysis Engine
* Prompt construction
* LLM call (Ollama / OpenAI)
  ↓
  Report Generator
* HTML output

````

---

# CLI Design

## Main command

```bash
jtriage analyze --pid 12345
jtriage analyze --host user@server
jtriage analyze --pod payment-service --namespace prod
````

## Optional commands

```bash
jtriage list
jtriage resolve <name>
jtriage version
```

---

# Execution Layer Abstraction

All environments must implement:

```java
interface ExecutionTarget {
    String execute(String command);
}
```

Implementations:

* LocalExecutionTarget
* SSHExecutionTarget
* KubernetesExecutionTarget

---

# JVM Diagnostic Commands Used

## Thread Dump

```
jstack <pid>
```

## Class Histogram

```
jcmd <pid> GC.class_histogram
```

## GC Info

```
jcmd <pid> GC.heap_info
```

## Native Memory (optional)

```
jcmd <pid> VM.native_memory summary
```

---

# Evidence Model (IMPORTANT)

All raw JVM outputs must be converted into structured JSON before sending to AI.

Example:

```json
{
  "threads": {
    "blocked_threads": 12,
    "waiting_threads": 45,
    "deadlocks": 0
  },
  "memory": {
    "top_classes": [
      {
        "class": "java.lang.Object[]",
        "instances": 12000000,
        "size_mb": 1800
      }
    ]
  },
  "gc": {
    "full_gc_count": 23,
    "avg_pause_ms": 1200
  }
}
```

---

# AI Prompt Strategy

DO NOT send raw JVM logs.

Instead send structured evidence.

## Prompt template:

```
You are a senior JVM performance engineer.

Analyze the following JVM diagnostic data:

{structured_json}

Task:
1. Identify most likely performance issue
2. Provide confidence level (0–100%)
3. Explain evidence supporting diagnosis
4. Suggest fixes
5. Provide next debugging commands
```

---

# Output Format (VERY IMPORTANT)

The AI must return structured output:

```json
{
  "summary": "...",
  "root_cause": "...",
  "confidence": 0-100,
  "evidence": ["..."],
  "recommendations": ["..."],
  "next_steps": ["..."]
}
```

---

# HTML Report Generator

Final output must be a standalone HTML file:

```
report.html
```

It must include:

## Sections

* Summary
* Root Cause Analysis
* Evidence
* Thread Analysis
* Memory Analysis
* GC Analysis
* Recommendations
* Next Steps

## Requirements

* Single file (no external dependencies)
* Clean readable layout
* Highlight confidence score
* Include code blocks for JVM commands
* Timestamp of analysis
* Target info (PID / host / pod)

---

# Example Output Scenario

### Input:

```
jtriage analyze --pid 12345
```

### Output:

```
report.html
```

Containing:

* Memory leak detection
* Thread contention analysis
* GC thrashing explanation
* Fix suggestions (e.g. replace HashMap with Caffeine cache)

---

# Non-Goals (IMPORTANT)

Do NOT:

* Build full APM system
* Continuously monitor JVM
* Require agents installed in production (initial version)
* Parse bytecode or source code

---

# Suggested Tech Stack

## Java Version (recommended)

* Java 21
* Spring Boot CLI
* ProcessBuilder for command execution

## AI Layer

* Ollama (local)
* or OpenAI API

## Report Generation

* Thymeleaf OR simple string templates

---

# Project Philosophy

This tool is NOT:

> A log parser

This tool IS:

> A JVM incident investigator that behaves like a senior performance engineer

---

# Future Extensions

* Kubernetes DaemonSet agent
* JFR analysis support
* Grafana integration
* Continuous JVM monitoring mode
* Auto-trigger on alerts (Prometheus/Grafana)
* Multi-service correlation (distributed debugging)

---

# Success Criteria

A successful MVP means:

Given a running JVM with a performance issue, the tool can:

1. Attach to process (PID / SSH / K8s)
2. Collect diagnostics automatically
3. Convert logs into structured evidence
4. Use AI to identify likely root cause
5. Generate a readable HTML report

