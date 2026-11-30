# 2026-11-30 — Review Fixes for the Session & Cart Stack

**PR:** t3/review-fixes (stacked on t3/session-cart)
**Author:** agent (Claude)
**Type:** refactoring

## Summary

Fixes from an architecture / DDD / FP review of the artwork-limits, guest-session and shopper-cart stack: two
correctness bugs, upload handling moved into the artwork context, a cart that exists only while it has lines,
session housekeeping, and a round of simplifications.

## Changes Made

- **Bugs**
  - Staff credentials on the storefront: the new session is revoked and the call fails with
    `NotAShopperSession`; the caller keeps their guest session (it used to be revoked).
  - An artwork backs at most one cart line (`OrderError.ArtworkAlreadyInCart`, 409). Two lines sharing a draft
    used to place the order and then fail checkout half-way.
- **Identity:** `AuthSession.shopper` maps a session to its shopper; `IdentityService.purgeEndedSessions`
  deletes revoked / expired sessions, run by the API server at start-up and hourly.
- **Customers:** `CustomerSegment.isB2b` and `CustomerView.isActiveB2b` define B2B once.
- **Artwork:** `ArtworkServiceLive` takes `BlobStorage` and the policy. Commands carry `FileUpload` and an
  `Uploader` (`Standard` / `B2b` / `Staff`); the service stores the file under `artwork/<id>/r<rev>-<name>`,
  refuses a capped revision before storing, deletes stored files when the write fails, and deletes a draft's
  files with it. `ArtworkError.FileRejected(BlobError)` replaces `StorefrontError/BackofficeError.BlobFailure`.
  Facades lose `BlobStorage`, the policy, `assetFile`, `cleanupOnFailure` and `sanitizeFileSegment`.
- **Ordering:** `Cart.lines` is a `NonEmptyChunk`; the currency is derived; removing the last line, clearing
  or checking out deletes the cart. `getCart` / `removeLine` / `removePromo` return `Option[CartView]`,
  `clearCart` returns `Unit`; `CartNotFound` and the unused `replaceLine` are gone. `transferCart` returns the
  guest lines that could not join (other currency); sign-in answers `SignedIn(session, droppedCartLines)` and
  the welcome toast says so (EN/CS).
- **Storefront:** cart and draft-delete calls resolve only the shopper; `ShopperContext(shopper, session)`;
  `ShopperSession.displayName`; one `verifyDrafts` check; payload DTOs build their `FileUpload` and
  `ExtractedFileSpecs`.
- **Shared:** `Effects.onAbort`; `BlobIngest` uses a case class instead of nested tuples and requires rules;
  `Shopper.kind` / `Shopper.ref` replace two repository encodings (artwork drafts now store `Guest` /
  `Customer`, V1 edited in place).
- **HTTP:** `RateLimit` / `RateLimiter` (renamed from `UploadRateLimit*`) with budgets for uploads and guest
  sessions (`POST /storefront/session` is now throttled); `Throttles` in `ApiHttpServer.handlers`; the counter
  no longer writes a `var` inside `ConcurrentHashMap.compute`; the `route.authorization` extension replaces 96
  copies of the bearer-header declaration. Cart routes answer `CartResponse(cart: Option)` /
  `204`; login and OTP verify answer `SignedIn`.
- **App:** the body limit comes from the policy the server runs with (`HttpConfig.maxRequestBytes` and
  `MinRequestBytes` removed); policy defaults only at composition roots.
- **UI:** `StorefrontClient` removed (the UI uses `StorefrontFacade`; the demo OTP lookup is an init
  callback); a failed cart reload keeps the cart and reports the error; new JS-only `modules/ui-browser`
  (`BrowserGlue`) replaces ~190 duplicated lines in `ui/Main` and `ui-admin/AdminMain`.

## Decisions & Rationale

- Session replacement stays in the storefront BFF: identity issues and revokes sessions, but only the
  storefront knows that staff may not sign in there and that drafts and carts must move.
- Guest cart lines keep their walk-in prices after sign-in. Re-pricing needs the pricing input (imposition,
  geometry), which cart lines do not keep; storing it is a cross-context design change left for later.
- `SignalRef.updateAndGet(...).unit` stays: kyo-ui's `SignalRef` has no `update`, and the pattern is used
  throughout the UI (the CLAUDE.md rule is about `AtomicRef`).
- Design Studio keeps its own device ownership; `Shopper`'s scaladoc no longer claims to own designs.

## Issues Encountered

- `kyo.*` shadows `java.time.Instant` in the Postgres adapters (see troubleshooting).
- Kyo's local Postgres containers are unreachable on this machine; all Postgres suites were run against a
  local server via `TEST_DATABASE_URL` and pass.

## Follow-up Items

- [ ] Re-price carried-over guest lines for B2B customers (needs pricing input on cart lines).
- [ ] Purge carts and drafts of purged guests (phase-2 retention sweeper).
- [ ] Move Design Studio ownership onto `Shopper`.
