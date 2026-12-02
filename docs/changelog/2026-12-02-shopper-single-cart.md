# 2026-12-02 — Shopper-Keyed Single Cart, Unique Artworks & Sign-In Merge

**PR:** t3/shopper-single-cart
**Author:** agent
**Type:** feature

## Summary

Removed client-assigned `CartId`s across the entire stack so every `Shopper` (`Guest` or `Customer`) owns at most one non-empty shopping cart (`NonEmptyChunk[CartLine]`), enforced unique artwork attachments across all carts and lines, merged/moved guest carts automatically on sign-in with dropped-line reporting on currency mismatch, replaced `/carts/{id}` HTTP routes with `/cart/**`, and updated the Storefront UI to load, preserve, and localize cart state cleanly.

## Changes Made

- `backend/ordering/01-c-core`: replaced `Cart.id`/`customerId` and `CartView.id`/`customerId` with `owner: Shopper` and `lines: NonEmptyChunk[CartLine]`; added `CartTransferResult` and `OrderError.ArtworkAlreadyInCart`; removed `CartNotFound`, `createCart`, `assignCustomer`, and `replaceLine`; keyed `CartService` and `CartRepository` by `Shopper` with `transferCart(from, to)`.
- `backend/ordering/02-o-db`, `backend/sample`, `backend/app`: updated `ordering/V1__ordering.sql` in-place to key `ordering.carts`, `ordering.cart_lines`, and `ordering.cart_line_artworks` on `(owner_kind, owner_ref)` with unique index `cart_line_artworks_artwork_uidx`; updated `PostgresCartRepository` (mapping `DbError.UniqueViolation` -> `ArtworkAlreadyInCart`, deleting source before upserting merged rows in `transfer`), `InMemoryCartRepository`, `OrderingWiring`, and `OrderingRepositoryContractSpec`.
- `backend/shared`, `backend/json`, `backend/platform`, `backend/storefront`, `backend/sample`: deleted `CartId` (plus JSON & SQL column codecs); replaced `CheckoutSource.FromCart(CartId)` with `CheckoutSource.Cart`; added `droppedCartLines` to `SignedIn`; wired `CartService.transferCart` in `StorefrontFacadeLive.upgradeSession` and tested move/merge/currency-drop/duplicate-artwork/sign-out flows in `StorefrontFacadeSpec`.
- `backend/storefront/01-i-http-api`, `backend/storefront/02-i-http`, `modules/ui-http-client`, `backend/app`: replaced `CreateCartRequest` + `/carts/{cartId}/...` routes with `CartResponse` + `/api/v1/storefront/cart/**` (`204 No Content` on `DELETE /cart/lines`, `409 Conflict` on `ArtworkAlreadyInCart`), updated `HttpStorefrontFacade`, and added HTTP E2E and PostgreSQL restart cart-persistence tests.
- `modules/ui-core`: added EN/CS translations (`auth-welcome-dropped-cart-toast`, `cart-error-artwork-in-cart`, `cart-error-currency-mismatch`, `cart-error-empty`, `cart-error-draft-not-found`), loaded the cart on session init/auth, preserved it across display-currency switches, handled errors without dropping existing cart lines, updated `CartDrawer` and `CheckoutSession.checkoutCurrency`, and added `StorefrontUiSpec` coverage.
- `CLAUDE.md`, `docs/backend-persistence-and-http-api.md`: documented the shopper-keyed cart persistence, `/cart/**` endpoints, unique artwork constraint, and sign-in cart merge.

## Decisions & Rationale

- Keying `ordering.carts` on `(owner_kind, owner_ref)` rather than an opaque `CartId` eliminates orphaned carts, client ID generation, and ownership confusion across guest/customer transitions.
- Deleting the guest cart before inserting/updating merged rows inside one PostgreSQL transaction prevents `cart_line_artworks_artwork_uidx` self-collisions when moving or merging carts carrying draft artworks.
- Editing `V1__ordering.sql` in-place follows `CLAUDE.md` pre-deployment conventions; local dev databases need to be reset.

## Issues Encountered

- None.

## Follow-up Items

- None (completes PR 0–4 refactor series).
