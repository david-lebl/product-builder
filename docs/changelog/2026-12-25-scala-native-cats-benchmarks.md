# 2026-12-25 — Scala Native (`cats-native`) Backend Alternative, Benchmarks & Findings

Documented the **Scala Native 0.5.14 + Cats Effect 3.7.1 + Skunk 2.0** backend rewrite (stacked PRs
[#362](https://github.com/david-lebl/product-builder/pull/362) → [#363](https://github.com/david-lebl/product-builder/pull/363) →
[#364](https://github.com/david-lebl/product-builder/pull/364) → [#365](https://github.com/david-lebl/product-builder/pull/365))
and side-by-side Gatling 3.16 benchmarks against JVM `cats`:

- Added [alternatives/scala-native-cats.md](../../alternatives/scala-native-cats.md) detailing the cross-compiled stack
  (Skunk 2.0, `fs2-io` SMTP & local blobs, GCS REST over `http4s-ember-client`, build-time embedded OpenAPI 3,
  `StubPdfRenderer`, JRE-free `Dockerfile.backend.native`).
- Added [alternatives/findings/scala-native-ecosystem-findings.md](../../alternatives/findings/scala-native-ecosystem-findings.md)
  with 7 concrete Scala Native 0.5 / Mill / Skunk 2.0 / Tapir findings.
- Added section 8 to [alternatives/benchmarks.md](../../alternatives/benchmarks.md) and updated
  [alternatives/README.md](../../alternatives/README.md):
  - **0.03 s** startup (61× faster than JVM `cats`), **29 MB** idle RSS (12× less), **394 MB** post-load RSS (4.9×
    less), **45.0 MB** `ReleaseFast` binary (no JRE), **202 MiB/s** 16 MiB uploads (93% of JVM), and 6×–8× lower
    worst-case tail latency (`max` 10–14 ms vs 61–124 ms).
  - Sustained peak throughput on allocation-heavy `IO` + `circe` endpoints: 59.3 k `/healthz`, 6.3 k `catalog`,
    33.1 k `preset-quote` (0.35×–0.52× JVM `cats`).
