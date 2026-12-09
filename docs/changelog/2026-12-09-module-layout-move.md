# 2026-12-09 — Module Layout Move (`platform/ · modules/ · ui/ · apps/`)

**PR:** refactor/restructure-module-layout
**Author:** Claude Code
**Type:** refactoring

## Summary

PR 1 of the plan in [module-layout-restructure.md](../analysis/module-layout-restructure.md) §10. This is a
mechanical move of every module into the four top-level folders, each with its own `package.mill`. There are no
code changes: Scala packages, module dependencies and bundle contents are unchanged.

## Changes Made

| Before | After | Mill path |
|---|---|---|
| `backend/platform` | `platform/` | `platform` |
| `backend/{shared,json,api-kernel,<ctx>}` | `modules/...` | `modules.<ctx>.01-c-core.jvm`, ... |
| `backend/{storefront,backoffice}/src` (facades) | `modules/{storefront,backoffice}/01-c-core` | `modules.storefront.01-c-core.jvm` |
| `backend/sample` | `apps/runtime/showcase` | `apps.runtime.showcase.jvm` |
| `backend/catalog-seed`, `backend/app-wiring` | `apps/runtime/seed`, `apps/runtime/wiring` | `apps.runtime.{seed,wiring}.jvm` |
| `backend/app-server`, `app`, `app-dev` | `apps/server/core`, `prod`, `dev` | `apps.server.{core,prod,dev}` |
| `modules/ui-core`, `ui-admin-core`, `ui-editor-core` | `ui/core`, `ui/backoffice`, `ui/studio` | `ui.core.jvm`, ... |
| `modules/ui-browser`, `ui-http-client` | `ui/browser`, `ui/http-client` | `ui.browser`, `ui.http-client.js` |
| `modules/ui`, `ui-admin`, `ui-calculator`, `ui-editor` | `apps/web/demo`, `backoffice`, `calculator`, `studio` | `apps.web.demo.fullLinkJS`, ... |

- Build: `build.mill` keeps only the shared traits. New `platform/package.mill`, `ui/package.mill`,
  `apps/package.mill` and `apps/{runtime,server,web}/package.mill`. `backend/package.mill` became
  `modules/package.mill`, and the nested storefront/backoffice/notifications package files were updated.
- `scripts/dev.scala`: `AppSpec.module` is now a Mill path. Source and `out/` directories are derived from it.
  The server classpath is read from `out/apps/server/dev`.
- CI (`ci.yml`, `publish-images.yml`), `scripts/build-docker.sh`, `deploy/Dockerfile.backend` (jar path
  `out/apps/server/prod/assembly.dest/out.jar`), `docker-compose.yml`, `.gitignore`.
- Docs: CLAUDE.md (architecture overview by folder), README, HOW_TO_RUN, the `platform-and-adapters` skill and
  living docs under `docs/` now use the new paths and Mill commands. Changelog entries stay historical.

## Decisions & Rationale

- The BFF facades moved into `01-c-core` folders now, so later PRs only add siblings (`01-c-api`) instead of
  moving them again.
- `backend/sample` moved whole to `apps/runtime/showcase`. Splitting it into per-context `02-o-memory` adapters and
  demo data is PR 5.

## Follow-up Items

- [ ] PR 2–6 per the analysis doc (§10)
