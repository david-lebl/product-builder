# 2026-11-30 — One Mandatory Storefront Session (Guest or Customer)

**PR:** t3/session-storefront (stacked on t3/session-guest-identity)
**Author:** agent (Claude)
**Type:** refactor (breaking API)

## Summary

Every storefront client now holds exactly one server-issued session: a guest session until sign-in, a
customer session afterwards. It replaces the optional login token and the phase-0 draft session id. Draft
artwork is owned by the session's `Shopper`; signing in moves the guest's drafts to the customer.

## Changes Made

- `backend/artwork`: `ArtworkOwner.Draft(shopper: Shopper)` replaces `DraftSession(sessionId)`;
  `ArtworkService.transferDrafts(from, to)`; `ArtworkRepository.findByOwner` is abstract. `V1__artwork.sql`
  now allows the `DraftGuest` / `DraftCustomer` owner kinds (edited in place: reset local databases).
- `backend/storefront`:
  - `startSession`, `currentSession` (replaces `currentCustomer`), `logout` returns a fresh guest session.
  - `loginWithPassword` / `verifyOtp` take the caller's session, move a guest's drafts to the customer and
    revoke the old token; a failed sign-in leaves the session untouched.
  - Required `SessionToken` on draft upload/delete, `createCart`, `addConfiguredProductToCart`,
    `applyCartPromo`, checkout options/preview/submit. Pricing routes keep an optional session.
  - `AuthResult` renamed `ShopperSession`; `NotAShopperSession` (403) for staff sessions.
  - Removed `draftSessionId` (cart, `QuickOrderItem`), `SubmitCheckoutCmd.sessionToken`,
    `InvalidDraftSession`, `validateDraftSessionId`.
- HTTP: `POST/GET /storefront/session`; bearer required on the routes above; `X-Draft-Session` header and
  its CORS entry removed; routes share an `authed` helper.
- `ui-core`: `StorefrontClient` is the facade API forwarded with `export` (was a 480-line copy);
  `StorefrontState.session: SignalRef[ShopperSession]` replaces `authSession` + `currentCustomer` (both now
  derived signals); configurator upload and design-attach share one `replaceDraftArtwork`.
- `ui`: the session token is kept in `localStorage` (`mpbuilder.session`) and resumed on reload.
- `ui-http-client`: endpoints updated; `extraHeaders` removed again.

## Breaking API changes

- Call `POST /api/v1/storefront/session` first and send its token as `Authorization: Bearer …` on drafts,
  cart creation / add / promo and checkout.
- `GET /auth/me` → `GET /session` (returns `{ session, customer }`); login, OTP verify and logout need the
  bearer token; logout answers `200` with the new guest session.
- `DraftArtworkRequest.sessionId`, `AddToCartRequest.draftSessionId`, `QuickOrderItem.draftSessionId` and
  `SubmitCheckoutCmd.sessionToken` are gone.

## Tests

- `StorefrontFacadeSpec`: shopper ownership (forged token, foreign session delete / attach / checkout);
  sign-in carries drafts over, failed sign-in keeps the guest session, old tokens stop working, sign-out
  starts a new guest.
- `ArtworkDomainSpec`: `transferDrafts`; repository contract covers guest vs customer drafts.
- `PlatformE2ESpec`: the same flow over HTTP; `PostgresRuntimeSpec`: guest sessions survive a restart.

## Known limitations

- Carts are still addressed by a client-chosen `CartId`; [the follow-up](2026-11-30-shopper-cart.md) scopes the cart to the shopper.
- `POST /session` is not rate-limited; every visitor that shops creates a session row (expired rows are
  purged with the retention sweeper, phase 2).
- Memory mode (`--storage=memory`) still issues sequential demo session tokens.
