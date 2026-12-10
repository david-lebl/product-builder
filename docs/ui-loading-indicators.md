# UI Loading Indicators

How the storefront and backoffice show that something is loading. With the real backend, network calls take long
enough that people need to see something happening.

## Global network progress bar

- A 3 px indeterminate bar pinned to the top of the viewport (`.mp-net-bar`), shown while at least one HTTP
  request is in flight.
- It fades in only after **150 ms**, so fast calls never flash it.
- Accessibility: `role="progressbar"`, `aria-busy="true"`, and a translated `aria-label` (`net-loading`:
  "Loading…" / "Načítání…").
- `prefers-reduced-motion`: the sweep animation stops and the bar shows as a static, semi-transparent strip.
- It appears only in the production (HTTP) bundles, which pass `HttpClients.activity.inFlight` as their ports'
  `networkActivity`. The in-memory demo makes no network calls, so it never shows the bar.

**Wiring.** `NetworkActivity` (`ui/kit/.../kit/components/NetworkActivity.scala`) is a DOM-free
`Signal[Int]` counter. `HttpTransport.tracked(transport, activity)` wraps every exchange in `activity.track`. The
counter goes down in a `Sync.ensure` finalizer, so failed, aborted and interrupted requests are released too.
`HttpClients.activity` is the page-wide tracker used by every client built with the default transport. File
uploads (`HttpClients.storefrontUploads` / `backofficeUploads`) are deliberately not counted: they show their own
byte-level progress in the drop zone. The production
entrypoints (`StorefrontMain`, `AdminMain`) put `HttpClients.activity.inFlight` in `StorefrontPorts` / `BackofficePorts`
as `networkActivity`, which `StorefrontBoot` / `BackofficeBoot` pass to `StorefrontApp.render` / `BackofficeApp.render`.
When nothing is passed, no bar is rendered.

## Skeleton placeholders

`LoadingIndicators` (`ui/kit/.../kit/components/LoadingIndicators.scala`) renders placeholder blocks shaped
like the content they replace, so the layout doesn't jump when the data arrives:

| Where | Loading state | Skeleton |
|---|---|---|
| Product detail buy box | preset `QuoteStatus.Loading` | price headline + two sublines (`priceBlock`) |
| Product detail preset picker / comparison cards | preset `QuoteStatus.Loading` | inline price block (`inlinePrice`) |
| Price matrix (product detail, configurator modal) | `PriceMatrixStatus.Loading` | the real matrix grid with skeleton cells: 5 rows × one column per known speed tier (`matrix`) |
| Configurator quote sidebar / mobile dock / dock sheet | `QuoteStatus.Loading` | price block (+ CTA footprints in the sidebar) |

- Each skeleton is a polite live region (`role="status"`, `aria-live="polite"`, `aria-busy="true"`) with a
  visually hidden label ("Loading prices…", "Calculating volume tiers…", "Calculating quote..."). The shapes
  themselves are `aria-hidden`.
- The shimmer is a theme-token gradient (`--mp-surface-hover` / `--mp-surface-alt`), so it works in dark mode
  too. It stops under `prefers-reduced-motion`. The static shapes are typed stylesheet rules, so the embeddable
  calculator, which doesn't inject `documentCss`, still shows grey placeholders.

## Per-preset rendering on the product detail page

Preset quotes and matrices arrive one at a time. The product detail page no longer re-renders as a whole when
`presetQuotes` / `presetMatrices` change. Each price or matrix region subscribes to its own preset's slice through
`SignalOps.mapDistinct`, which emits only when the projected value changes. So when one preset's quote lands, only
that preset's regions update.
