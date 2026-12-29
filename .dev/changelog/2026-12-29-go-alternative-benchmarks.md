# 2026-12-29 — Go Alternative and a New Benchmark Session

Added Go as the ninth stack (branch `go`, [#414](https://github.com/david-lebl/product-builder/pull/414)) and measured the
servers of all nine stacks again in one session.

- **New:** [alternatives/go.md](../../alternatives/go.md) and
  [Go findings](../../alternatives/findings/go-ecosystem-findings.md) (9 entries).
- **Updated:** [benchmarks.md](../../alternatives/benchmarks.md), [alternatives/README.md](../../alternatives/README.md), the
  root [README](../../README.md) and the pages that quoted old numbers.
- **Not measured again:** UI build times, test suites and JDK sensitivity of the other stacks, and the bundles of Kyo, Ox and
  TypeScript. These values are labelled 2026-12-26.

## Corrections to earlier numbers

- `cats-native` serves a sixth of the catalog requests of `cats`, not half: `cats` moved to jsoniter-scala, `cats-native` still
  uses circe.
- The `zio` and `cats` bundles are about 11 % larger than published, because of their new UI component kit.
- Building the in-memory server of `cats-native` first does not reliably avoid the hanging dependency resolution;
  resolving with `./mill -j 1` does.

## Follow-ups

- [ ] `cats-native`: port the change to jsoniter-scala from `cats`.
- [ ] `cats`: quote throughput varied from 57 k to 72 k requests/s (80 k on 2026-12-26); find out why.
- [ ] Measure the UI build and test times again.
