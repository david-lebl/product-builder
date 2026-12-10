# 2026-12-09 — Module Layout Restructure Analysis (`platform/ · modules/ · ui/ · apps/`)

**PR:** refactor/restructure-module-layout
**Author:** Claude Code
**Type:** analysis

## Summary

Analysed how to restructure the build into `platform/` (JVM infrastructure), `modules/` (bounded contexts and
their adapters), `ui/` (Kyo UI libraries) and `apps/` (composition roots: server runtimes and web entrypoints).
The goals were a cleaner dependency graph and, above all, smaller Scala.js bundles. All four production bundles
were profiled, and seven prototype entrypoint variants (HTTP-only / demo-only / storefront-only) were linked to
measure the real effect of the split before proposing it.

## Changes Made

- Created `docs/analysis/module-layout-restructure.md`: measurements, problems in today's graph, target layout and
  dependency rules, old → new module mapping, frontend app & deployment matrix, backend runtimes (`AppAssembly`),
  next levers (JSON codec footprint) and a 7-PR migration plan.
- `docs/analysis/storefront-js-bundle-size.md`: §5 points to the measured split results.
- `docs/INDEX.md`: new analysis entry.

## Decisions & Rationale

- **Bundle size is driven by the runtime `apiBaseUrl` switch.** Every SPA links both the in-memory backend and the
  HTTP stack, and Scala.js DCE cannot drop either branch. One entrypoint per *(app × mode)* fixes it, enforced by
  module dependencies. Measured: production storefront −40 % raw / −38 % gzip, GitHub Pages demo −38 % / −26 %,
  demo calculator −40 % / −24 %, production backoffice and calculator −12 % / −14 %.
- **Finer `ui-core` modules do not save bytes by themselves** (whole-program DCE). They are proposed for graph
  hygiene, enforcement and incremental compile times, not for size.
- **Staging is configuration, not a module.**
- **Drop the standalone backoffice demo.** It cannot share the storefront demo's in-memory runtime, and the unified
  `#/admin` already covers it.

## Issues Encountered

- `./mill a.fullLinkJS b.fullLinkJS` runs only the first task in Mill 1.x. The other arguments are passed to it.
  Link bundles one at a time (as `scripts/dev.scala` does) or join tasks with `+`.

## Follow-up Items

- [ ] PR 1: mechanical move to `platform/ modules/ ui/ apps/`
- [ ] PR 2: split web entrypoints per app × mode (`apps/web/*`), `site` / `site --prod`, `Dockerfile.web`
- [ ] PR 3: delete `BackofficeClient`; make `ui/http-client` independent of the app libraries
- [ ] PR 4: split `ui-core` into `kit / shared / configurator / storefront / calculator` (+ `AppTheme`, `Translations`)
- [ ] PR 5: per-context `02-o-memory`, `demo-data`, a single `AppAssembly` for memory and Postgres
- [ ] PR 6: BFF `01-c-api` / `01-c-core` split + `verifyDeps` CI check
- [ ] PR 7: investigate the `kyo-schema` derived codec footprint (40–44 % of every production bundle after the split)
