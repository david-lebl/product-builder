# E-mail Order Option

The embeddable price calculator has no cart or checkout: its main button, in the quote sidebar and the mobile price dock, opens a
dialog that prepares an e-mail with the configured product and its price. The storefront's configurator does not offer it; it
has *Add to cart* and *Quick order* instead.

## Dialog

| Field | Prefilled |
|---|---|
| Recipient | the widget's `orderEmail` option, otherwise `orders@printcraft.studio` |
| Your name, your e-mail, notes | empty |
| Specification summary | generated, read-only |

- **Open in e-mail client** opens `mailto:<recipient>?subject=…&body=…`. Subject: `Print Quote Request: <product> (<n> pcs)` /
  `Poptávka tisku: <product> (<n> ks)`. The body starts with the sender's details that were filled in.
- **Copy summary** copies the summary to the clipboard.

The summary lists the category, dimensions, quantity and versions, production speed, every component (material, printing method,
ink notation such as `4/0`, finishes), the itemised price and the net and gross totals. Product, component and charge names follow
the selected language; the summary's own headings are English.

The button needs a valid, priced configuration. One e-mail covers one product.

## Limits

- Some mail clients truncate long `mailto:` links (Outlook at about 2 000 characters); *Copy summary* is the way around.
- A `mailto:` link cannot carry artwork; the shop asks for it in its reply.

## Code

`ui/calculator/src`: `calculator-view.tsx` (dialog), `email-summary.ts` (texts), `calculator-boot.tsx` (`openMailto`, clipboard).
The configurator only calls `onRequestEmailOrder` of its `Calculator` host (`ui/configurator/src/configurator-host.ts`).

## Possible extensions

- Send through an API endpoint instead of `mailto:`.
- Offer it in the storefront for configurations the configurator cannot express.
