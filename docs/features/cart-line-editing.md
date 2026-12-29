# Cart Line Editing, Copies & Artwork

What a shopper can do with a line already in the cart: change it, add a slight alternative of it, and add the
artwork it is missing.

## Re-opening a line

A cart line keeps its product as a frozen `ProductSnapshot` (see
[order-line-configuration.md](order-line-configuration.md)). The storefront BFF translates it back
into the `ConfigureProductCmd` that reproduces it exactly (`StorefrontTranslators.toConfigureCmd`):

- components: material, printing method, ink (kept structured as `InkSnapshot`, because a notation such as `4/0`
  can mean CMYK or four spot colours), finishes with their applied side and settings;
- specs: dimensions, quantity, versions, orientation, binding, delivery format;
- bleed: the snapshot holds the *effective* bleed; it is requested explicitly only when it differs from the
  product's default, so a re-opened line still picks the right default when e.g. the printing process changes.

`getCartLineConfiguration(session, lineId)` returns that configuration with the line's speed, copies, attached
artworks and production note (`CartLineConfiguration`).

## Editing a line

`updateCartLineConfiguration(session, lineId, cmd, currency, speed, artworkIds, note)` re-configures and re-prices
the line **in place**: same line id, same position in the cart, same number of copies. It fails with
`CartLineNotFound`, a currency mismatch against the other lines, or an artwork another line already uses. Artworks
the edit replaced or removed are deleted.

## Copying a line as an alternative

The configurator opens a copy of the line; the result is added as a new line with
`addConfiguredProductToCart`. An artwork belongs to exactly one line (checkout claims it for its order line), so an
artwork that already backs another line of the cart is **copied** for the new line (`ArtworkService.copyDraft`,
stored files included). The source line is left untouched.

## Artwork of re-opened lines

- A draft artwork still attached to a cart line is not deleted by `deleteDraftArtwork` — the configurator that
  re-opened the line only lets go of it. It is deleted once an edit of its line replaces it.
- Missing artwork is added by editing the line: there is no separate upload step in the cart or checkout.

## Production instructions

A cart line's production instructions change only together with the rest of the line (*Edit*), so the cart has a
single way to change a line. The cart drawer shows them read-only; the former inline cart editor and its
`PUT /cart/lines/{lineId}/production-note` endpoint (`CartService.updateLineProductionNote`) were removed. Placed
orders keep their own inline editor in *My orders* until the order is accepted.

## Storefront UX

- **Cart drawer:** every line has *Edit* and *Copy as alternative*. A line whose printed components have no artwork
  shows *Add artwork*, which opens the line for editing. Production instructions are shown read-only.
- **Configurator:** a banner says which mode is active (editing / alternative) with *Cancel*. While editing, the
  main button reads *Save changes* and saving opens the cart again; *Quick Order* is hidden for re-opened lines.
  Switching preset or category keeps uploaded artworks of components that still exist.
  Once an option differs from what was loaded, *Reset to preset* (or *Undo my changes* for a cart line, an assistant
  proposal or a category without presets) takes the options back; artworks and production instructions stay.
- **Losing a line by accident:** the copies stepper stops at 1 (only *Remove* removes a line), and *Clear Cart* asks
  first.
- **Checkout (cart):** lines without artwork offer *Add artwork*; saving returns to the same checkout with the
  details already filled in. Quick orders show a passive badge.
- Removing a line that is being edited turns the edit into a new product.

## HTTP

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/v1/storefront/cart/lines/{lineId}/configuration` | The line's `CartLineConfiguration` |
| `PUT` | `/api/v1/storefront/cart/lines/{lineId}/configuration` | Re-configure the line in place (`UpdateCartLineRequest`) |
