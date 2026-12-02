# 2026-12-02 — Cleanups: B2B Helpers, Route Authorization & Shared Browser Glue

**PR:** t3/cleanups-b2b-auth-browser-glue
**Author:** agent
**Type:** refactoring

## Summary

Extracted three pieces of pre-existing duplication across customers, HTTP routes, and the Scala.js browser entrypoints without changing runtime behaviour:

1. **Single B2B definition:** Added `CustomerSegment.isB2b` and `CustomerView.isActiveB2b` and replaced inline segment checks across `CustomerCore` and `ui-admin-core` (`CustomerUi.isB2B` deleted).
2. **Shared bearer-header route extension:** Added `route.authorization` in `ApiServer` and replaced all 86 `.headerOpt[String]("authorization", "Authorization")` declarations across `StorefrontRoutes` (18) and `BackofficeRoutes` (68).
3. **Shared browser glue (`modules/ui-browser`):** Extracted `mpbuilder.browser.BrowserGlue` (`localStorage`, language/theme persistence, hash routing, `apiBaseUrl`, clipboard, `mailto:`, split-pane resizer, and artwork file bridge) used by `ui`, `ui-admin`, and `ui-calculator`.

## Changes Made

- `backend/shared/src/main/scala/mpbuilder/shared/CommonTypes.scala`: added `CustomerSegment.isB2b`.
- `backend/customers/01-c-core/src/main/scala/mpbuilder/customers/CustomerApi.scala`, `CustomerCore.scala`, `CustomerDomainSpec.scala`: added `CustomerView.isActiveB2b`, replaced inline B2B checks, added unit tests.
- `modules/ui-admin-core/src/main/scala/mpbuilder/admin/views/customers/*`, `CustomerManagerView.scala`: removed `CustomerUi.isB2B` and switched call sites to `.isB2b` / `.isActiveB2b`.
- `backend/api-kernel/src/main/scala-jvm/mpbuilder/api/server/ApiServer.scala`: added `HttpRoute.authorization` extension.
- `backend/storefront/02-i-http/src/main/scala/mpbuilder/storefront/http/StorefrontRoutes.scala` & `backend/backoffice/02-i-http/src/main/scala/mpbuilder/backoffice/http/BackofficeRoutes.scala`: switched to `.authorization`.
- `build.mill` & `modules/ui-browser/src/main/scala/mpbuilder/browser/BrowserGlue.scala`: added JS-only `ui-browser` module and wired into `ui`, `ui-admin`, and `ui-calculator`.
- `modules/ui/src/main/scala/mpbuilder/ui/Main.scala`, `modules/ui-admin/src/main/scala/mpbuilder/admin/AdminMain.scala`, `modules/ui-calculator/src/main/scala/mpbuilder/calculator/CalculatorWidget.scala`: delegated DOM helpers to `BrowserGlue`.
- `CLAUDE.md`: documented `modules/ui-browser`.

## Decisions & Rationale

- Keeping `ui-browser` depending only on `ui-core.js` avoids pulling `ui-admin-core` or `backend.sample` dependencies into `ui-calculator` while allowing all browser apps to share identical DOM glue.
- Defining `authorization` as an `inline def` on `HttpRoute` preserves kyo-http's compile-time named-tuple field refinement (`In & ("authorization" ~ Maybe[String])`) so `.authorization.request(_.bodyJson[...])` composes cleanly.

## Issues Encountered

- None.

## Follow-up Items

- [ ] Build stacked PRs for artwork upload safety, guest sessions, single storefront session, and single shopper cart.
