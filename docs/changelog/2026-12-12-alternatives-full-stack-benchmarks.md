# 2026-12-12 — Unified Full-Stack Alternatives Docs, Benchmarks & Reference Branches

**Type:** documentation

## Summary

Consolidated the stack-alternatives documentation under `alternatives/` from separate backend/UI layers into **three
full-stack comparisons** (**Kyo** on `develop`, **ZIO + Laminar** on `zio`, **cats-effect + Laminar** on `cats`),
incorporating all benchmarks and library findings from the completed Laminar + ZIO (#322) and Laminar + cats-effect +
shared Tapir (#319, #321) rewrites.

## Changes Made

- **Reference branches pushed:**
  - `zio` → `3de71058` (head of PR #322: ZIO 2 + zio-http + Magnum + jsoniter-scala + ZIO Test + Laminar 17, zero Kyo)
  - `cats` → `c7da609e` (head of PR #321: cats-effect 3 + http4s Ember + shared cross-compiled Tapir endpoints/sttp4 client + Doobie + circe + fs2 + munit + Laminar 17, zero Kyo)
- **Flattened `alternatives/`** (deleted `alternatives/backend/` and `alternatives/ui/`):
  - `alternatives/README.md` — three-stack overview, headline benchmark summary table, library findings index, history and workflow rules.
  - `alternatives/benchmarks.md` — unified full-stack server, memory, build, bundle (`fullLinkJS` / `fastLinkJS`) and qualitative comparison; removed the obsolete pre-jsoniter ZIO Session 1/2 tables; added attribution breakdown separating `kyo-ui` vs Kyo core runtime bundle savings.
  - `alternatives/kyo.md`, `alternatives/zio.md`, `alternatives/cats.md` — consistent per-stack pages.
  - `alternatives/archive/laminar-on-kyo.md` — archived `laminar-ui` (#310) diagnostic snapshot isolating Kyo UI → Laminar savings for OSS optimization work.
- **Updated `alternatives/findings/`**:
  - `zio-ecosystem-findings.md` — added #20 (`scalajs-java-securerandom`), #21 (`UiRuntime` sync prefix for controlled inputs), updated #15 with UI handler `UIO[Unit]` guard and "What worked well".
  - `typelevel-ecosystem-findings.md` — merged #17–#20 from #319 (`syncStep`, `scalajs-java-securerandom`, `Ref.modify` tuple order, `duration.span` clash), added #21–#22 from #321 (Tapir Scala.js 1.23 + erased `Schema.any` stub, shared Tapir/sttp4 client bundle delta), updated #5, #11 and "What worked well".
  - `laminar-ecosystem-findings.md` — generalized #6 across Kyo, ZIO and cats-effect runtimes; added `Dom.offlineFrames` note in #7 and `duration.span` clash in #5.
  - `kyo-ecosystem-findings.md` & `findings/README.md` — updated cross-references.
- **Root docs updated:** `README.md` (updated Stack alternatives table + added headline benchmark summary table), `docs/README.md`, and `AGENTS.md`.
