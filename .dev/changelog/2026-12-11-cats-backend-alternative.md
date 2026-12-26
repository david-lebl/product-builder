# 2026-12-11 — Backend Alternative: `cats-backend`

**PR:** docs/cats-backend-alternative
**Author:** Claude (agent)
**Type:** docs

## Summary

`develop` keeps its Kyo backend (`kyo-backend`). A complete rewrite of the same backend on cats-effect
([#314](https://github.com/david-lebl/product-builder/pull/314)) becomes the alternative `cats-backend`, alongside
`zio-backend`. This change documents it on `develop`: what was achieved, a third benchmark session (Kyo vs
ZIO + jsoniter vs cats-effect, measured side by side), and the library findings.

## Changes Made

- **Branch**: `cats-backend` (= #314 @ its head, based on `develop` @ `75d16fd9`).
- **docs/stack-alternatives/backend/cats-backend.md** (new): stack, what was achieved, performance and bundle sizes,
  benefits, differences visible from outside, costs, how to refresh.
- **docs/stack-alternatives/backend/benchmarks.md**: session 3 with a cats-effect column (throughput, latency,
  uploads, start-up, memory, build, jar, OpenAPI, bundles) and a JFR profile of the catalog endpoint.
- **docs/stack-alternatives/backend/kyo-backend.md**: compared with cats-effect too; findings count.
- **docs/analysis/typelevel-ecosystem-findings.md** (new, 16 entries): cats-effect / fs2 / circe / Doobie /
  http4s Ember / Tapir / munit bugs, footguns and gaps, among them the I/O-poller starvation by blocking calls (#1),
  the recursive Tapir schema deadlock (#2), Ember upload quirks (#3, #4) and circe's encoding cost (#16).
- **docs/analysis/kyo-ecosystem-findings.md**: #29 (kyo-cats not published for RC7) and #30 (Kyo syntax on every
  value clashes with cats syntax); #22 now notes that cats-effect values are lifted the same way.
- Tables and pointers: `docs/stack-alternatives/README.md`, `backend/README.md`, root `README.md`, `CLAUDE.md`,
  `docs/INDEX.md`.

## Benchmark summary

| | Kyo | ZIO + jsoniter | cats-effect |
|---|---|---|---|
| catalog req/s | 26.1 k | **52.6 k** | 14.7 k |
| preset quote req/s | 74.6 k | **75.0 k** | 52.7 k |
| `/healthz` req/s | **121.1 k** | 112.0 k | 96.8 k |
| 16 MiB upload | 84 MiB/s | 206 MiB/s | **220 MiB/s** |
| RSS idle / after load | 1 000 / 1 850 MB | **360 / 1 250 MB** | 370 / 1 610 MB |

## Decisions & Rationale

- **An alternative, not a replacement**: cats-effect wins on uploads, memory, OpenAPI and bundle size, but loses on
  JSON throughput (circe) and adds a second effect system to the browser bundles behind a hand-written bridge.
- **Kyo measured again in the same session** rather than reusing the 2026-12-10 numbers; they agree within ~5 %.

## Follow-up Items

- [ ] Encode HTTP responses with jsoniter-scala on `cats-backend` (Typelevel findings #16).
- [ ] Run the `cats-backend` bundles in a browser.
- [ ] File upstream issues (Typelevel findings #1, #2, #3, #16; Kyo #29).
