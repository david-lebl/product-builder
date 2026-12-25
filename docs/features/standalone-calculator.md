# Standalone Price Calculator (Embeddable Widget)

A small application built on the storefront's configurator. A print shop drops it into its own website; a visitor configures a
product, sees an itemised price and requests the order by e-mail.

## Scope

**Included:** category and preset selection, specifications, printing method, material / ink / finishes per component, production
speeds, quantity × speed price matrix, price breakdown, validation messages, EN/CS, order by e-mail.

**Excluded:** cart and checkout, customer accounts and customer-specific prices, artwork upload, the Design Studio, the assistant,
the backoffice.

Production dates are not promised. The speed step shows indicative ranges (1–2, 3–5 and 6–10 business days) and a banner says that
the final date is confirmed after the artwork check. Prices and speed availability come from the same facade as the storefront's,
including the surge by shop utilisation.

The only action is *order by e-mail*, see [email-order-option.md](email-order-option.md).

## Embedding

Two bundles expose the same `MPCalculator.mount(selector, options)`; they differ in what they price against:

| Bundle | Prices against | Deployed at |
|---|---|---|
| `apps/web/calculator` | the API over HTTP: the `apiBaseUrl` option, else `window.__API_BASE_URL__`, else the page's origin | Docker web image, `/calculator/` |
| `apps/web/demo-calculator` | the bundled in-memory showcase | GitHub Pages, `/calculator/` |

### In your own element

```html
<div id="mp-calculator"></div>
<script src="https://shop.example.com/calculator/main.js"></script>
<script>
  MPCalculator.mount('#mp-calculator', {
    lang: 'cs',
    orderEmail: 'orders@shop.example.com',
    apiBaseUrl: 'https://shop.example.com'
  });
</script>
```

| Option | Default | Meaning |
|---|---|---|
| `lang` | `en` | `'en'` or `'cs'` |
| `currency` | `CZK` | `'CZK'` or `'EUR'` |
| `category` | the first category | category id to open with |
| `orderEmail` | `orders@printcraft.studio` | recipient of the e-mail |
| `apiBaseUrl` | see above | `apps/web/calculator` only; needed when the host page is on another origin |

The script injects its own stylesheet; there is no CSS file to load. The styles are limited to `mp-` classes, with no reset of
the host page, but the host page's own element rules still apply inside the widget. Any placeholder in the element stays until the
widget has loaded; if it cannot load (unknown selector, API unreachable), the error is logged and a short message replaces the
placeholder.

### In an iframe

```html
<iframe src="https://shop.example.com/calculator/" style="width:100%;height:1400px;border:0"></iframe>
```

`index.html` mounts the widget itself, in the browser's language. Recommended when full style isolation matters. Set `orderEmail`
in that file before deploying. `embed-example.html`, deployed next to it, shows the first variant.

## Code and build

```
ui/configurator/           the configurator shared with the storefront (host: Storefront | Calculator)
ui/calculator/             CalculatorBoot.mount, state, view, theme, Fluent bundles
apps/web/calculator/       production widget: ui/calculator + ui/http-client
apps/web/demo-calculator/  demo widget: ui/calculator + apps/runtime/showcase
```

```bash
pnpm dev:web            # both widgets on the Vite dev server
pnpm build:web prod     # out/site-prod/calculator/  (production widget)
pnpm build:web demo     # out/site/calculator/       (demo widget)
pnpm vitest run ui/calculator
```

Each output folder has `index.html`, `embed-example.html` and one self-contained `main.js`. `deploy-pages.yml` and
`deploy-preview.yml` publish the demo site; the Docker web image carries the production one.

## Related

- [pricing.md](pricing.md), [manufacturing-speed-pipeline.md](manufacturing-speed-pipeline.md)
- [email-order-option.md](email-order-option.md)
