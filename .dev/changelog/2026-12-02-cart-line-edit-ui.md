# 2026-12-02 — Cart Line Edit, Copy as Alternative & Add Artwork (UI)

**PR:** t3/basket-edit-copy-artwork (stacked on t3/cart-line-edit-backend)
**Author:** Claude (agent)
**Type:** feature

## Summary

Shoppers can edit a cart line, add a slight alternative of it, and add missing artwork, all through the existing
configurator. Missing artwork has no separate upload step: *Add artwork* (cart drawer and cart checkout) opens the
line for editing.

## Changes Made

- `ConfiguratorController`: `lineMode` (`CartLineMode.Edit` / `Copy`), `loadCartLine`, `leaveLineMode`,
  `onCartLineRemoved`; preset/category switches keep artworks of components that still exist (`startOver`).
- `ConfiguratorView`: mode banner with *Cancel*, *Save changes* CTA while editing, *Quick Order* hidden for
  re-opened lines.
- `StorefrontState`: `editCartLine`, `copyCartLine`, save-in-place with return to the cart drawer or to the same
  checkout session; builder entry only resets the draft when the route actually changes; preset add from a product
  page no longer touches the configurator draft.
- `CartDrawer`: *Edit* / *Copy as alternative* actions; `CartLineArtwork` renders attached / *Add artwork* state
  (also used by `CheckoutView`).
- Cart production instructions are changed only through *Edit*: the cart drawer's inline note editor
  (`+ Add production instructions`) is replaced by a read-only box (`ProductionNoteEditor.readOnly`), and the
  unused cart endpoint is removed — **breaking:** `StorefrontFacade.updateCartLineProductionNote`,
  `CartService.updateLineProductionNote` and `PUT /api/v1/storefront/cart/lines/{lineId}/production-note`.
  Order-line instructions in *My orders* are unchanged.
- `AppTheme`: `mp-cfg-line-banner`, `mp-cart-line-actions`. EN & CS copy.
- `StorefrontUiSpec`: end-to-end edit / copy / checkout add-artwork test.
- Docs: UX section of [cart-line-editing.md](../cart-line-editing.md); troubleshooting entry on the hash echo.

## Decisions & Rationale

- **Artwork through edit, not a cart/checkout uploader:** the configurator already validates artwork against the
  component's trim and pages; a second uploader would duplicate that. Lines without artwork get a prominent button.
- **Copy opens the configurator** (rather than an instant duplicate) because an alternative always differs in
  something; the result is a new line and the original stays.
- **One way to change a cart line:** with *Edit* in place, a second inline editor for the instructions only
  duplicated it.
- **Quick Order hidden in line modes:** a quick order would claim artwork still attached to a cart line.

## Issues Encountered

- Navigating to the builder sets `location.hash`, whose `hashchange` echo re-ran `navigate` and reset the freshly
  loaded line (see troubleshooting).

## Follow-up Items

- [ ] Scroll to the artwork step when the configurator is opened via *Add artwork*.
