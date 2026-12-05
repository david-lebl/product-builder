# 2026-12-02 — Cart Line Editing & Copies (Backend)

**PR:** t3/cart-line-edit-backend
**Author:** Claude (agent)
**Type:** feature

## Summary

The storefront BFF can re-open a cart line as its exact configuration, update the line in place, and add a copy of
it as an alternative with its own artwork. This is the backend for the cart Edit / Copy as alternative / Add artwork
UI (stacked PR on top).

## Changes Made

- `ordering`: `ComponentSnapshot.inkNotation: Option[String]` replaced by a structured `ink: Option[InkSnapshot]`
  (`SideInkSnapshot`); `inkNotation`, `isDoubleSidedPrint` and new `isPrinted` are derived. **Breaking** for the
  `ProductSnapshot` JSON (JSONB column and HTTP DTOs) — no migration, nothing deployed.
- `ordering`: `CartService.replaceLine` / `Cart.replaceLine` (same id & position, currency and artwork-clash checks).
- `artwork`: `ArtworkService.copyDraft` (latest revision + stored original/preview into a new draft).
- `storefront`: `StorefrontTranslators.toInkSnapshot` / `fromInkSnapshot` / `toConfigureCmd`; facade
  `getCartLineConfiguration`, `updateCartLineConfiguration`; `addConfiguredProductToCart` copies artworks already
  used by another line; `deleteDraftArtwork` keeps drafts attached to a cart line; `CartLineConfiguration` model.
- HTTP: `GET`/`PUT /storefront/cart/lines/{lineId}/configuration`, `UpdateCartLineRequest`, `HttpStorefrontFacade`.
- Tests: snapshot ↔ configuration round-trip over every sample preset, ink ambiguity, `copyDraft`, `replaceLine`,
  facade edit/copy/checkout scenarios, HTTP E2E.
- Docs: new [cart-line-editing.md](../cart-line-editing.md); ink row in
  [order-line-product-configuration.md](../order-line-product-configuration.md).

## Decisions & Rationale

- **Reconstruct from the snapshot** instead of storing the original request on the line: the snapshot already
  mirrors the catalog configuration, ordering stays free of catalog types, and a round-trip spec proves it exact.
  Only the ink notation was lossy, so it became structured.
- **Copy artwork on add** (server side) rather than when the copy is opened: no orphan copies when a shopper
  abandons the alternative, and the client needs no special handling.
- **Edit keeps copies**: copies are a cart-level setting edited with the stepper, not part of the configuration.

## Issues Encountered

- None beyond the lossy ink notation above.

## Follow-up Items

- [ ] Removing a cart line or clearing the cart still leaves its draft artworks behind (pre-existing).
- [ ] An applied cart promo keeps its stored discount after a line edit until checkout re-evaluates it (same as
      changing copies).
