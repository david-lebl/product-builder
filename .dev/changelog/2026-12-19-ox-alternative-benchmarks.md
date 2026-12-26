# 2026-12-19 — Full-Stack Ox + Tapir + Laminar Alternative & Benchmarks

Added the fourth full-stack alternative — **Ox 1.1.3 + Tapir 1.14.3 Netty Sync + direct Magnum 2.0.0 + jsoniter-scala
2.43.0 + Laminar 17.2.1 + MUnit 1.3.6** — on branch `ox` (PR [#333](https://github.com/david-lebl/product-builder/pull/333))
and updated the comparative benchmark documentation on `develop`:

- **[alternatives/ox.md](../../alternatives/ox.md)** — architecture, stack table, measured results, benefits, and tradeoffs.
- **[alternatives/findings/ox-ecosystem-findings.md](../../alternatives/findings/ox-ecosystem-findings.md)** — 6 findings from the port (including `scala.util.boundary.Break` vs `NonFatal`, JVM-only Ox vs cross-compiled pure cores, RSS/jar overhead, and Tapir `CORSConfig` details).
- **[alternatives/benchmarks.md](../../alternatives/benchmarks.md)**, **[alternatives/README.md](../../alternatives/README.md)**, and **[README.md](../../README.md)** — added the **Ox + Tapir + Laminar** column across all server, artifact, build, and `fullLinkJS` bundle tables.

### Highlights
- **Fastest quote throughput:** `POST /api/v1/storefront/builder/preset-quote` reached **86.0 k req/s** (p99 1.23 ms) — +15 % over ZIO and Kyo, +63 % over `cats`.
- **Strong catalog & upload speed:** `GET /api/v1/storefront/catalog` **48.3 k req/s** (1.85× Kyo, 3.3× `cats`); 16 MiB HTTP upload **206 MiB/s** (0.078 s, tied with ZIO).
- **Smallest browser bundles (with shared Tapir) & fastest UI compile:** all six `fullLinkJS` bundles total **14.09 MB raw / 3.51 MB gzip / 2.65 MB brotli** (`demo` **0.72 MB gz**, `demo-calculator` **0.41 MB gz**), and clean UI compile drops to **13.2 s** (3.3× faster than ZIO, 17.5× faster than Kyo).
