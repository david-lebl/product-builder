# 2026-12-02 — Single Storefront Session & Shopper-Owned Drafts

**PR:** t3/storefront-single-session
**Author:** agent
**Type:** feature

## Summary

Gave every storefront caller one persisted `ShopperSession` (guest or signed-in customer) backed by the `identity` service, keyed draft artwork ownership directly to `Shopper`, transferred drafts when upgrading a guest session on sign-in, issued a fresh guest session on sign-out, and removed the redundant `StorefrontClient` wrapper and client-generated `draftSessionId` from `ui-core`.

## Changes Made

- `backend/artwork/01-c-core`, `backend/artwork/02-o-db`, `backend/sample`: replaced `ArtworkOwner.Draft(sessionId: Option[String])` with `ArtworkOwner.Draft(shopper: Shopper)`, added `ArtworkError.NotADraft` and `ArtworkService.transferDrafts(from: Shopper, to: Shopper)`, and updated `artwork/V1__artwork.sql` (`owner_ref VARCHAR NOT NULL` for guests/customers alongside `owner_kind = 'GuestDraft' | 'CustomerDraft'`).
- `backend/storefront/.../{StorefrontModels.scala,StorefrontFacade.scala}`: added `ShopperSession`, `SignedIn`, `StorefrontError.NotAShopperSession` (`403`), and `StorefrontError.DraftArtworkNotFound` (`404`); added `startSession` / `currentSession`; required a valid `ShopperSession` token on all cart, checkout, and draft artwork operations (enforcing draft ownership before add-to-cart and checkout); upgraded active guest sessions on `loginWithPassword` / `verifyOtp` while carrying drafts across, and returned a fresh guest session on `logout`.
- `backend/storefront/01-i-http-api`, `backend/storefront/02-i-http`, `modules/ui-http-client`: added `POST` / `GET /api/v1/storefront/session`, wired `Authorization` header forwarding on login/OTP verify/logout, mapped `NotAShopperSession` to HTTP `403`, and updated `HttpStorefrontFacade` and `HttpClients.storefront`.
- `modules/ui-core`, `modules/ui`, `modules/ui-calculator`, `modules/ui-admin-core`: removed `StorefrontClient` and client-side `draftSessionId`; updated `StorefrontState` to resolve and persist one `ShopperSession` token across reloads, keep `ConfiguratorState` purely on `StorefrontFacade` + `sessionToken`, and gate customer-only features cleanly on `session.isAuthenticated`.
- `backend/sample/.../StorefrontFacadeSpec.scala`, `backend/app/.../{PlatformE2ESpec.scala,PostgresRuntimeSpec.scala}`, `modules/ui-core/.../StorefrontUiSpec.scala`: added unit, HTTP E2E, PostgreSQL restart persistence, and UI session-resumption tests.
- `CLAUDE.md`, `docs/backend-persistence-and-http-api.md`: documented the single storefront session flow and removed stale `StorefrontClient` / unauthenticated `DELETE /artwork/drafts/{id}` notes.

## Decisions & Rationale

- Transferring drafts before revoking the old guest token inside `upgradeSession` (and cleaning up newly minted customer sessions via `Effects.onAbort` if customer lookup or transfer fails) ensures failed or rejected logins (such as staff accounts hitting the storefront) never drop a guest's in-progress drafts.
- Editing `V1__artwork.sql` in-place follows `CLAUDE.md` pre-deployment conventions; local dev databases need to be reset.

## Issues Encountered

- None.

## Follow-up Items

- [ ] Key shopping carts by `Shopper` (`ordering`) and merge guest carts on sign-in in PR 4.
