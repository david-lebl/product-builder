# Archived: Laminar over Kyo Backend (`laminar-ui`)

> **Archived diagnostic snapshot.** We no longer maintain separate backend-only / UI-only combinations — the active
> alternatives are the full stacks [**ZIO + Laminar**](../zio.md) (`zio`) and
> [**cats-effect + Laminar**](../cats.md) (`cats`). This page is kept because `laminar-ui` changes **only** the UI
> layer while keeping the Kyo backend intact, isolating how much of the browser-bundle and build-time difference comes
> from the UI layer (`kyo-ui` vs Laminar) vs the underlying effect and serialization runtime — useful input for OSS
> bundle-size optimization work.

| | |
|---|---|
| **Branch** | [`laminar-ui`](https://github.com/david-lebl/product-builder/tree/laminar-ui) @ `1335591e`, based on `develop` @ `6024fb4a` |
| **Status** | Archived (complete, all 101 UI tests green, not maintained) |
| **Pull request** | [#310](https://github.com/david-lebl/product-builder/pull/310) (Kyo UI → Laminar 17, Kyo backend kept) |
| **Library findings** | [findings/laminar-ecosystem-findings.md](../findings/laminar-ecosystem-findings.md) · [findings/kyo-ecosystem-findings.md](../findings/kyo-ecosystem-findings.md) (#21, #23–#28) |

## What it isolated

Porting all eight UI libraries (~35 k lines) and six web bundles from `kyo-ui` / `kyo-i18n` to **Laminar 17.2.1** while
keeping the Kyo facades (`A < Async`) behind a 585-line kit bridge (`state.Ref`, `task.Run`, `task.Loaders`, `dsl.Runner`)
and an 84-line Fluent parser gave a clean before/after comparison of **Kyo UI vs Laminar** on identical backend code
(measured 2026-12-10 on the same machine in one session):

### Browser bundles (`fullLinkJS`, raw / gzip -9 / brotli -q 11, MB)

| Bundle | Kyo UI (`develop`) | Laminar + Kyo (`laminar-ui`) | Change (raw / gz / br) |
|---|---|---|---|
| `demo` | 8.52 / 1.64 / 1.13 | 6.03 / 1.28 / 0.90 | −29 % / −22 % / −21 % |
| `demo-calculator` | 3.67 / 0.84 / 0.62 | 2.28 / 0.57 / 0.43 | −38 % / −32 % / −30 % |
| `storefront` (HTTP) | 8.19 / 1.36 / 0.88 | 6.44 / 1.09 / 0.70 | −21 % / −20 % / −20 % |
| `backoffice` (HTTP) | 9.23 / 1.49 / 0.96 | 7.48 / 1.22 / 0.78 | −19 % / −19 % / −19 % |
| `calculator` (HTTP) | 5.36 / 0.95 / 0.63 | 4.25 / 0.75 / 0.50 | −21 % / −21 % / −21 % |
| `studio` | 5.25 / 1.01 / 0.71 | 4.09 / 0.80 / 0.57 | −22 % / −21 % / −19 % |
| **All six** | **40.2 / 7.29 / 4.94** | **30.6 / 5.70 / 3.88** | **−24 % / −22 % / −21 %** |

`fastLinkJS` `demo`: 50.4 / 4.68 MB → 33.1 / 3.02 MB (−34 % / −35 %).

### Build & test times (same Kyo backend)

| Metric | Kyo UI (`develop`) | Laminar + Kyo (`laminar-ui`) |
|---|---|---|
| Clean UI compile (`clean ui; clean apps.web; __.compile`) | 104–278 s (median 231 s) | **60–64 s** (Scala.js only) |
| `fullLinkJS` (all six bundles, one per invocation) | 150.7 s | **114.9 s** (−24 %) |
| UI tests cold (6 suites after clean compile) | 87.5 / 119.6 s | **22.3 / 20.7 s** |
| UI tests warm (6 suites) | **8.3 s** (JVM) | 9.5 s (Node + jsdom) |

## OSS optimization takeaway

Comparing `develop` (7.29 MB gz) → `laminar-ui` (5.70 MB gz) → `zio` / `cats` (3.65 / 3.44 MB gz) pinpoints two
separate Scala.js bundle-size opportunities for Kyo upstream:
1. **`kyo-ui` + `kyo-i18n` overhead (~1.6 MB gzip across 6 bundles, ~22 %)**: `kyo-ui`'s typed style AST, HTML renderer
   and `kyo-i18n` account for ~20–32 % of each bundle.
2. **`kyo-core` + `kyo-schema` + `Frame` literals (~2.1–2.3 MB gzip across 6 bundles, ~28–31 %)**: even after `kyo-ui`
   is gone, linking Kyo's runtime, `kyo-schema` codecs and per-callsite `Frame` string literals keeps bundles 35–40 %
   larger than ZIO + jsoniter or cats-effect + circe, and slows `fullLinkJS` from ~57–60 s to ~115 s.
