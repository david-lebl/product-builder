# 2026-12-02 — One Session per Storefront Client, One Cart per Shopper

**PR:** t3/shopper-sessions
**Author:** agent (Claude)
**Type:** refactoring

## Summary

The storefront used four client-held identities: an optional login token, a client-chosen cart id
(`cart-ui-1`, …), a draft session id (the UI sent the constant `draft-session-ui`) and the editor device id.
Anyone could read or change another browser's cart by guessing its id, and delete or check out anyone's
draft artwork. Every storefront client now holds exactly one server-issued session — a guest session until
sign-in, then a customer session — and the cart and drafts belong to the session's `Shopper`.

## Changes Made

- **Identity:** `SessionSubject` (`Guest(guestId)` | `Authenticated(principal, method)`); `startGuestSession`
  (30-day TTL, no login events); `purgeEndedSessions`. Shared kernel: `GuestId`, `Shopper`. `identity.sessions`
  keyed by `subject_kind` / `subject_ref`, principal columns NULL for guests.
- **Artwork:** `ArtworkOwner.Draft(shopper)` replaces `DraftSession(id)`; `transferDrafts`; `reassignOwner`
  only moves drafts (`NotADraft`); `findByOwner` is abstract.
- **Ordering:** `CartId` removed. `Cart(owner, lines: NonEmptyChunk, promo)` — a cart exists only while it has
  lines, its currency is theirs; `getCart` / `removeLine` / `removePromo` return `Option`; an artwork backs at
  most one cart line (`ArtworkAlreadyInCart`); `transferCart` moves or merges a guest cart and reports lines
  in another currency. `ordering.carts` keyed by owner, line tables reference the generated `cart_key`.
- **Storefront:** `startSession`; shopper state requires the session, catalog and pricing take it optionally;
  sign-in upgrades the session (drafts and cart move, old token revoked) and answers `SignedIn(session,
  droppedCartLines)`; staff credentials are refused with `NotAShopperSession` and the caller keeps their
  session; logout returns a fresh guest session. B2B customers get the B2B upload tier for drafts.
- **HTTP:** `POST /storefront/session` (rate-limited), `GET /session`, bearer token on drafts / cart / checkout,
  `/storefront/cart` routes with `CartResponse(cart: Option)`, `DELETE /cart/lines` → 204. The API server
  purges ended sessions at start-up and hourly.
- **UI:** one `session` signal (token in `localStorage`, resumed on reload); cart loaded with the session and
  after sign-in; welcome toast reports cart lines left out (EN/CS); `ShopperSession.displayName`.
- **Migrations:** identity, artwork and ordering `V1` are edited in place — reset local databases
  (`docker compose down -v`).

## Decisions & Rationale

- Session replacement lives in the storefront facade: only the storefront knows that staff may not sign in
  there and that drafts and the cart must move.
- A cart exists only while it has lines, so "no cart" and "empty cart" are not two states to keep in sync.
- Lines in another currency are reported on sign-in instead of being dropped silently.

## Follow-up Items

- [ ] Re-price carried-over guest lines for B2B agreements (they keep walk-in prices; pricing needs imposition
  and geometry details that cart lines don't keep).
- [ ] Clean up guest carts and drafts left behind after their session is purged (artwork storage phase 2
  retention job).
- [ ] Design Studio ownership stays device-based.
