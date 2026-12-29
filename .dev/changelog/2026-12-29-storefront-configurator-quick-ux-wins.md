# Storefront & configurator: quick UX wins

- **Cart:** *Clear Cart* asks first; the copies stepper stops at 1. `StorefrontState.updateCartLineCopies` takes a
  `Quantity`, so it can no longer remove a line.
- **Assistant:** *Clear chat* in the header; Escape closes the panel. The key is handled on `window`, after `Overlay`'s
  document listener, so a dialog above the chat gets it first.
- **Checkout:** an applied promo code shows as in the cart, with *Remove*, and in the order summary even without a
  discount (`FREESHIP`). `CheckoutSession.appliedPromo` is `None` once the server refuses the code, which brings the
  field back to show why.
- **Configurator:** swap width and height; reset. Reset restores the draft as last loaded (`baseline`) because
  editing drops `activePresetId`. The baseline now follows catalog updates like the draft does.
- **Catalog:** product cards work with Enter / Space; a product's group breadcrumb opens the filtered catalog (search
  and group moved to `StorefrontState`).
- **Card payment:** `CardPending.checkoutUrl` renders *Pay by card*. No backend sets the URL yet.
- **Tests:** new `ui.configurator.test` module, `StorefrontInteractionsSpec`, `Dom.Page.press`. Fixed a
  `StorefrontUiSpec` assertion on `.mp-tab-active`, a class removed by the kit migration (#406).
