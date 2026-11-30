# 2026-11-30 — One Cart per Shopper

**PR:** t3/session-cart (stacked on t3/session-storefront)
**Author:** agent (Claude)
**Type:** refactor (breaking API)

## Summary

The cart belongs to the session's shopper and each shopper has at most one, so `CartId` is gone. Clients
used to choose cart ids (`cart-ui-1`, `cart-ui-2`, …), so two browsers talking to the same server shared
carts and anyone who guessed an id could read or change a cart. Signing in carries a guest's cart over to
the customer, and a reload resumes the cart with the session.

## Changes Made

- `backend/shared`: `CartId` removed.
- `backend/ordering`:
  - `Cart(owner: Shopper, currency, lines, appliedPromo)`; an empty cart takes the first line's currency.
  - `CartService` is keyed by `Shopper`: `getCart`, `addLine` (creates the cart), line/promo operations, and
    `transferCart(from, to)` (moves the cart or merges it via `Cart.absorb`). `createCart` and
    `assignCustomer` removed.
  - `OrderError.CartNotFound` / `EmptyCart` / `CartLineNotFound(lineId)` no longer carry a cart id.
  - `CartRepository`: `find(owner)`, `save`, `delete(owner)`. `V1__ordering.sql` now keys `ordering.carts`
    by `(owner_kind, owner_ref)` (edited in place: reset local databases). The showcase carts are no longer seeded.
- `backend/storefront`: cart methods take only the session (`getCart`, `addConfiguredProductToCart`,
  `updateCartLine*`, `removeCartLine`, `clearCart`, `applyCartPromo`, `removeCartPromo`; `createCart`
  removed); `CheckoutSource.FromCart` has no id; sign-in calls `transferCart` after moving drafts.
- HTTP: `/storefront/carts/{cartId}/…` → `/storefront/cart/…` (bearer required); `CreateCartRequest` removed.
- `ui-core`: the cart is loaded with the session on start and after sign-in, dropped on sign-out; switching
  currency no longer discards the cart; cart actions share one `cartOp` helper.

## Breaking API changes

- `POST /carts` is gone: the first `POST /cart/lines` creates the cart.
- `GET|POST|PUT|PATCH|DELETE /carts/{cartId}/…` → the same operations on `/cart/…`, with the session token.
- `CheckoutSource.FromCart` is a plain value (`{"FromCart":{}}`), `CartView` has `owner` instead of
  `id` / `customerId`.

## Tests

- `OrderingDomainSpec`: `transferCart` move / merge / no-op; empty cart adopts the line currency.
- Repository contract: one cart per shopper (guest and customer with the same ref stay apart), overwrite, delete.
- `StorefrontFacadeSpec`: the guest cart is merged into the customer's on sign-in; a new guest after
  sign-out has no cart.
- `StorefrontUiSpec`: a reload resumes the saved session and cart; an expired token starts a fresh guest.

## Known limitations

- Lines carried over on sign-in keep their guest (walk-in) prices; B2B customers see agreement prices on
  lines they add after signing in.
- Switching the display currency with a non-empty cart keeps the cart's currency; adding a line in the new
  currency fails with `CurrencyMismatch`.
