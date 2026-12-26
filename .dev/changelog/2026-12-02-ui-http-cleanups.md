# 2026-12-02 — UI & HTTP Cleanups

**PR:** t3/storefront-cleanups
**Author:** agent (Claude)
**Type:** refactoring

## Summary

Three behaviour-preserving cleanups that remove duplicated code, done before the storefront session refactor so
that refactor's diff only shows real changes.

## Changes Made

- **HTTP:** `route.authorization` (api-kernel `ApiServer`) declares the optional bearer header; it replaces 86
  copies of `.request(_.headerOpt[String]("authorization", "Authorization"))` in the storefront and backoffice
  routes.
- **UI:** the `StorefrontClient` port (a 480-line hand-written copy of `StorefrontFacade`) is removed. The UI
  takes a `StorefrontFacade` (in-memory or `HttpStorefrontFacade`); the static demo's OTP inbox lookup is
  passed to `StorefrontState.init` as `demoOtpCode`.
- **UI:** new JS-only module `modules/ui-browser` (`BrowserGlue`) holds the DOM glue that `ui/Main` and
  `ui-admin/AdminMain` each carried (language & theme detection, master-detail splitter, artwork file bridge,
  scroll handling).

## Decisions & Rationale

- The facades already speak Kyo and the HTTP client implements the same trait, so a separate UI port only
  added a forwarding layer that every signature change had to repeat.
