# 2026-12-22 — TypeScript Alternative & Benchmarks

Added the fifth full-stack alternative, and the first outside Scala: **Node 24 + Fastify + Zod + postgres.js + SolidJS**
on branch `typescript` (PR [#339](https://github.com/david-lebl/product-builder/pull/339)).

- **[alternatives/typescript.md](../../alternatives/typescript.md)**: stack, results, benefits, costs, parity checks.
- **[alternatives/findings/typescript-ecosystem-findings.md](../../alternatives/findings/typescript-ecosystem-findings.md)**: 10 findings.
- **[alternatives/benchmarks.md](../../alternatives/benchmarks.md)**: bundle sizes in the existing tables, and a new section 7
  with server, startup and memory numbers measured next to `zio`.
- **[alternatives/README.md](../../alternatives/README.md)** and **[README.md](../../README.md)**: status and summary.

### Highlights

- Smallest browser bundles: all six are **1.33 MB gzip** (`ox` 3.51, `zio` 3.65, Kyo 7.29).
- Starts in **0.25–0.48 s** and idles at **0.18 GB** (`zio` in the same session: 2.35–2.44 s, 0.37 GB).
- A single Node process is much slower on CPU-bound endpoints: catalog **5.8 k** vs 76.9 k req/s, quotes **23.0 k** vs
  110.2 k req/s.
- The PDF rendering pipeline is only a stub on this branch.

### Note on comparability

`zio` measured about 1.5× faster in this session than its published 2026-12-11 numbers. The older server numbers are
therefore not mixed with the new ones; re-measuring all stacks in one session is a follow-up.
