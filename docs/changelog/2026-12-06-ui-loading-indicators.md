# 2026-12-06 — UI Loading Indicators (network bar & skeletons)

**PR:** feat/ui-loading-indicators
**Author:** agent (Claude)
**Type:** feature

## Summary

Makes slow loads feel faster: a global top progress bar driven by an in-flight request counter in the HTTP
client, and skeleton placeholders instead of "Calculating…" text for preset quotes, price matrices and the
configurator quote panels. The product detail page now updates each preset on its own as its quote arrives.

## Changes Made

- New `ui-core` components: `NetworkActivity` (in-flight `Signal[Int]`, released in `Sync.ensure`),
  `LoadingIndicators` (`networkBar`, `priceBlock`, `inlinePrice`, `matrix`, `region`, `block`), `SignalOps.mapDistinct`.
- `ui-http-client`: `HttpTransport.tracked`, `HttpClients.activity` / `defaultTransport` (all factories count requests).
- `StorefrontApp.render` / `BackofficeApp.render`: optional `networkActivity: Option[Signal[Int]]`; `Main.scala` /
  `AdminMain.scala` pass it in HTTP mode only (a one-line parameter pass each).
- `ProductDetailView`: quotes and matrices removed from the page-level signal; each preset's regions use
  `mapDistinct`. Skeletons for the buy box, preset picker, comparison cards and the matrix.
- `PriceMatrixView`: grid-shaped skeleton for `Loading` (inline + modal). `ConfiguratorView`: skeletons in the quote
  sidebar, dock price and dock sheet.
- `AppTheme`: `loadingStylesheet` (typed shapes, delayed bar fade-in) + `documentCss` shimmer/sweep keyframes and
  reduced-motion overrides.
- i18n: `net-loading` (EN/CS); `detail-loading-price` reworded to "Loading prices…" / "Načítám ceny…".
- Tests: `StorefrontUiSpec` (+5: counter on success/failure/panic/interrupt, bar visibility & a11y, matrix skeleton
  shape, per-preset skeleton → price, configurator skeleton), `BackofficeUiSpec` (+1: backoffice bar EN/CS).
- Docs: new `docs/ui-loading-indicators.md`.

## Decisions & Rationale

- The counter lives in `ui-core`, not `ui-http-client`, so it can be unit-tested (the HTTP client has no test module)
  and the shells don't depend on the HTTP client. The transport wrapper stays in `ui-http-client`.
- The 150 ms anti-flicker delay is pure CSS (`animation-delay` with a `both` fill), not a timer fiber.
- Infinite animations can't be expressed in typed `kyo.Style` (`animation` is always one-shot), so they go in
  `documentCss`. The static shapes stay typed so the calculator still renders them.
- No catalog-grid skeleton: the catalog and listings load before the UI mounts, so the UI has no loading state to
  render. `LoadingIndicators.block` / `region` are ready for one once navigation becomes non-blocking.

## Issues Encountered

- `kyo.UI` children don't accept `UI*` varargs directly; wrap them in `UI.fragment(...)`.
- A Kyo UI `render` whose branches return different element types needs `: UI` ascriptions.

## Follow-up Items

- [ ] Catalog grid skeleton once the catalog loads in the background.
- [ ] Optionally keep the previous matrix visible (dimmed) while a new one loads.
