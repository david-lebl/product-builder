# 2026-12-09 — Delete `BackofficeClient` in Favour of `BackofficeFacade`

**PR:** refactor/remove-backoffice-client (stacked on refactor/restructure-module-layout)
**Author:** Claude Code
**Type:** refactoring

## Summary

PR 2 of 6 of the plan in [module-layout-restructure.md](../analysis/module-layout-restructure.md) (§7 and rule 4
in §4). `mpbuilder.admin.port.BackofficeClient` was a 1:1 copy of `mpbuilder.backoffice.BackofficeFacade`
(~155 methods), and `BackofficeClient.fromFacade` only delegated. The backoffice UI now takes a `BackofficeFacade`
directly, the same way the storefront UI takes a `StorefrontFacade`. `ui/http-client` no longer depends on
`ui/backoffice`.

## Changes Made

- Deleted `ui/backoffice/.../admin/port/BackofficeClient.scala` (trait + `fromFacade`) and
  `BackofficeUploads.scala`. The `mpbuilder.admin.port` package no longer exists.
- `ui/core` `mpbuilder.ui.files`: added `UploadIssue.fromBackoffice` (was `BackofficeUploads.issueOf`) and
  `UploadTransport.ofBackoffice` (was `BackofficeUploads.inProcess`), next to `fromStorefront` / `ofStorefront`.
  `ui.core` now depends on `modules.backoffice.01-c-core` for `BackofficeError` / `BackofficeFacade`.
- `BackofficeState` (and all views through it) takes `client: BackofficeFacade`.
- `ui/http-client`: `HttpClients.backoffice(baseUrl)` returns the `HttpBackofficeFacade` as a `BackofficeFacade`.
  The redundant `HttpClients.backofficeFacade` factory is gone. `ui.http-client.{jvm,js}` no longer list
  `ui.backoffice` in `moduleDeps` (`modules.backoffice.01-c-core` is already transitive via `01-i-http-api`).
- Call sites: `apps/web/demo` `Main`, `apps/web/backoffice` `AdminMain`, `TestFiles`, `BackofficeUiSpec`,
  `AgreementEditorSpec`, `CustomerManagerSpec` pass `rt.backoffice` directly.
- Docs: CLAUDE.md, README.md, PLAN.md, `docs/backend-persistence-and-http-api.md`, and the status note in
  `docs/analysis/module-layout-restructure.md` §7.

## Decisions & Rationale

- **`ui/core`, not a new module.** The plan puts the backoffice upload helpers in `ui/shared`, which does not
  exist until `ui-core` is split. Until then they sit next to `UploadIssue` in `ui/core`. Scala.js DCE drops
  them from bundles that do not use the backoffice.
- No alias or shim for `BackofficeClient`. The project prefers breaking changes.

## Breaking Changes

- `mpbuilder.admin.port.{BackofficeClient, BackofficeUploads}` removed. Use `BackofficeFacade`,
  `UploadIssue.fromBackoffice` and `UploadTransport.ofBackoffice`.
- `HttpClients.backofficeFacade` removed. `HttpClients.backoffice` now returns `BackofficeFacade`.

## Issues Encountered

- None. The client and facade signatures (including default arguments) matched, so every call site compiled
  unchanged after the type swap.

## Follow-up Items

- [ ] Move `UploadIssue.fromBackoffice` / `UploadTransport.ofBackoffice` to `ui/shared` when `ui-core` is split.
