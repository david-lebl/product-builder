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
- It appears only in HTTP mode (`window.__API_BASE_URL__` set). The in-memory demo makes no network calls, so it never shows the bar.

**Wiring.** `NetworkActivity` (`modules/ui-core/.../components/NetworkActivity.scala`) is a DOM-free
`Signal[Int]` counter. `HttpTransport.tracked(transport, activity)` wraps every exchange in `activity.track`. The
counter goes down in a `Sync.ensure` finalizer, so failed, aborted and interrupted requests are released too.
`HttpClients.activity` is the page-wide tracker used by every client built with the default transport. The hosts
(`Main.scala`, `AdminMain.scala`) pass `HttpClients.activity.inFlight` to `StorefrontApp.render` /
`BackofficeApp.render` as `networkActivity`. When nothing is passed, no bar is rendered.

## Skeleton placeholders

`LoadingIndicators` (`modules/ui-core/.../components/LoadingIndicators.scala`) renders placeholder blocks shaped
like the content they replace, so the layout doesn't jump when the data arrives:

| Where | Loading state | Skeleton |
|---|---|---|
| Product detail buy box | preset `QuoteStatus.Loading` | price headline + two sublines (`priceBlock`) |
| Product detail preset picker / comparison cards | preset `QuoteStatus.Loading` | inline price block (`inlinePrice`) |
| Price matrix (product detail, configurator modal) | `PriceMatrixStatus.Loading` | the real matrix grid with skeleton cells: 5 rows × one column per known speed tier (`matrix`) |
| Configurator quote sidebar / mobile dock / dock sheet | `QuoteStatus.Loading` | price block (+ CTA footprints in the sidebar) |
| Backoffice Dashboard | `dashboard == None` | 6 + 3 KPI card grids + two-column list skeletons (`AdminSkeletons.dashboard`) |
| Backoffice Order Intake / Catalog / Pricing / Customers | initial route load (`!ordersLoaded`, `catalog == None`, `!pricingLoaded`, `!customersLoaded`) | DataTable-shaped toolbar + header + row skeletons (`AdminSkeletons.tableCard`) |
| Backoffice Order Detail & Artwork / Customer Artworks | `selectedOrder == None`, `selectedOrderArtworkLoading`, `selectedCustomerLoading` | order detail workspace (`AdminSkeletons.orderDetail`) and artwork row skeletons (`AdminSkeletons.artworkList`) |
| Backoffice Margin Simulator & Staff/Store Settings | `catalog == None`, simulator calculating, `!staffLoaded`, `deliverySettings == None` | form card, KPI strip, and stacked list skeletons (`AdminSkeletons.formCard`, `kpiStrip`, `cardList`) |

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
