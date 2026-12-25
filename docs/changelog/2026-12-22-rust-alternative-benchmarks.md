# 2026-12-22 — Rust Backend Alternative, 5-Way Benchmarks & Findings

Added the wire-compatible **Rust** backend alternative (**Rust 1.100 edition 2024 + tokio 1.55 + axum 0.8 + sqlx 0.8 +
serde + lettre**, PDF pipeline stubbed, unchanged Scala.js frontend) on branch `rust` (PR [#341](https://github.com/david-lebl/product-builder/pull/341))
and re-measured all five stacks side by side in a single 3-round Gatling 3.16 session on `develop`:

- **[alternatives/rust.md](../../alternatives/rust.md)** — architecture, 23-crate workspace table, wire-parity verification (394 types, 391 HTTP replays, 593 Rust tests, 7/7 Scala `PlatformE2ESpec`), measured results, benefits, and tradeoffs.
- **[alternatives/findings/rust-ecosystem-findings.md](../../alternatives/findings/rust-ecosystem-findings.md)** — 8 findings from the port (including the upstream `sqlx` zero-`NUMERIC` scale bug, `testcontainers-rs` Docker context gap, `Mutex` deep-clone contention vs `Arc<T>`, `serde` wire parity, PDFBox/PDF/X-4 gap, `async-trait`, and `axum` OpenAPI).
- **[alternatives/benchmarks.md](../../alternatives/benchmarks.md)**, **[alternatives/README.md](../../alternatives/README.md)**, **[alternatives/findings/README.md](../../alternatives/findings/README.md)**, and **[README.md](../../README.md)** — updated server throughput, latency, CPU µs/req, startup, RSS, upload, and cold backend build tables with the 5-way same-session Gatling 3.16 numbers.

### Highlights
- **Fastest on every measured server endpoint:** `/healthz` **186.3 k req/s** (p99 0.29 ms), `catalog` **79.0 k req/s** (p99 1.32 ms), `preset-quote` **123.1 k req/s** (p99 0.72 ms), and 16 MiB HTTP upload **310 MiB/s** (0.052 s best).
- **Order-of-magnitude smaller footprint:** **0.03 s** startup (60×–90× faster than JVM stacks), **16 MB** idle / **19 MB** post-load RSS (22× less idle RAM than ZIO), and a **34.3 MB** native binary (no JRE).
- **Cold release build:** `cargo build --release --locked -p mp-server` finished in **41.1 s** (faster than `cats` 54.5 s and `ox` 60.3 s assembly builds; behind ZIO 25.9 s and Kyo 37.3 s).
