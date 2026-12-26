# 2026-12-12 — Backend Benchmark Tooling in scala-cli + Gatling

**PR:** N/A
**Author:** Claude (agent session)
**Type:** chore / tooling

## Summary

`scripts/backend-bench/` (`Load.java`, `start_server.py`, `upload.py`) is now one scala-cli project:
`scala-cli run scripts/backend-bench -- <start|load|upload> …` (no arguments prints the usage).

## Changes Made

- `load` runs a [Gatling](https://gatling.io) 3.16 simulation in-process (Java DSL from Scala 3): one virtual
  user per HTTP/1.1 keep-alive connection, closed loop, every answer must be 200. New `--warmup <s>` phase, reported
  separately from the measured phase. Gatling writes its HTML report to `out/backend-bench/`. Its timings are
  millisecond-granular, so the one-line summary (`n= rps= p50= p90= p99= p99.9= max= ko= avgBytes=`) comes from a
  nanosecond HdrHistogram recorded around each measured request.
- `start` / `upload` are ports of the Python scripts on the JDK HTTP client (`upload` takes `--size` / `--runs`).
- Breaking: positional `<concurrency> <seconds> [body]` became `--users` / `--seconds` / `--body`.
- `alternatives/benchmarks.md` "Method & reproduce" updated.
