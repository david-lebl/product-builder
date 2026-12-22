# UI Design System

The Storefront, Backoffice, Calculator and Design Studio share one design system in the domain-free `ui/kit` (API: [ui/kit/README.md](../../ui/kit/README.md)). Stylesheets are plain CSS strings; each library above the kit adds its own section: `SharedTheme`, `ConfiguratorTheme`, `StorefrontTheme`, `CalculatorTheme`, `AdminTheme`, `EditorTheme`. A rule lives in the lowest library whose components use its class. Pages inject the composed sheet of their app: `StorefrontTheme.pageCss` / `AdminTheme.pageCss` (plus the matching `pageDocumentCss`) or `CalculatorTheme.widgetCss`.

## Theming

- Colors are design tokens: `Palette.*` resolve to CSS variables `--mp-<name>`, each with a light and dark value.
- Modes: **System** (follows OS `prefers-color-scheme`), **Light**, **Dark**. The active mode is `data-theme="system|light|dark"` on `<html>`.
- `ThemeController` (shared by Storefront and Backoffice) holds the preference; browser hosts persist it in `localStorage["mpbuilder.theme"]` and apply it before first paint.
- Users switch via the header theme button (cycles System → Light → Dark) or the three-way selector in the mobile menu.
- The embeddable calculator renders in light theme by default.

## Typography & Motion

- Inter (loaded by host pages) with system-UI fallback; tabular numerals for tables and KPIs.
- Short entry animations for drawers, modals, menus and toasts; disabled under `prefers-reduced-motion`.
- Keyboard focus is shown with `:focus-visible` rings on buttons, pills, tabs, segments and cards.

## Components

| Component | API / class | Use |
|---|---|---|
| Icons | `<Icon name="Cart" size={18} />` | Stroke icons inheriting text color |
| Segmented control | `<Segmented>` (`mp-seg`) | Single-select multi-button (currency, language, theme) |
| Button group | `mp-btn-group` | Joined `mp-btn` buttons |
| Icon button | `<IconButton>` (`mp-icon-btn`) | Icon-only actions with optional count badge |
| Avatar | `<Avatar>` | Initials avatar for staff/customers |
| Toast | `<Toasts>` + `ToastState` | Status messages with dismiss |
| Empty state | `<EmptyState>` | No-results / empty lists |
| Tooltip | `data-tooltip="…"` | Hover/focus hint |
| Combo box | `<ComboBox>` + `ComboBoxHandle` (`mp-combo-*`) | Searchable rich single-select: grouped options, match highlighting, keyboard nav, result count (configurator material picker) |

## Responsive Behavior

- ≤ 1200px: storefront header nav becomes icon-only (labels kept for screen readers).
- ≤ 960px: desktop nav hidden, hamburger menu shown; backoffice sidebar replaced by a slide-down nav.
- ≤ 640px: single-column cards, full-width drawer and toasts.

## Loading Indicators & Skeletons

How the storefront and backoffice show in-flight network activity and pending data without layout shifts.

### Global Network Progress Bar

- A 3 px indeterminate bar pinned to the top of the viewport (`.mp-net-bar`), shown while at least one HTTP request is in flight.
- Fades in only after **150 ms**, so fast calls never flash it.
- Accessibility: `role="progressbar"`, `aria-busy="true"`, and a translated `aria-label` (`net-loading`: "Loading…" / "Načítání…").
- Under `prefers-reduced-motion`, the sweep animation stops and the bar renders as a static, semi-transparent strip.
- Shown only in the production (HTTP) bundles, whose entrypoints pass `networkActivity` in their ports. The in-memory demo makes no network calls and omits the bar.

**Wiring:** `NetworkActivity` (`ui/kit/src/components/network-activity.ts`) counts requests in flight. The production entrypoints create one, wrap `fetch` with `trackedFetch(work => activity.track(work))` (`ui/http-client`), which counts every exchange until its answer is read or fails, and pass `activity.inFlight` as `networkActivity` in `StorefrontPorts` / `BackofficePorts`. File uploads are deliberately not counted: they show byte-level progress in the drop zone.

### Skeleton Placeholders

The skeletons of `ui/kit/src/components/loading-indicators.tsx` and `PriceMatrixSkeleton` (`ui/shared`) render placeholder blocks shaped like the content they replace:

| Where | Loading state | Skeleton |
|---|---|---|
| Product detail buy box | preset `QuoteStatus.Loading` | Price headline + two sublines (`<PriceSkeleton>`) |
| Product detail preset picker / comparison cards | preset `QuoteStatus.Loading` | Inline price block (`<InlinePriceSkeleton>`) |
| Price matrix (product detail, configurator modal) | `PriceMatrixStatus.Loading` | Matrix grid with skeleton cells: 5 rows × one column per known speed tier (`<PriceMatrixSkeleton>`) |
| Configurator quote sidebar / mobile dock / dock sheet | `QuoteStatus.Loading` | Price block (+ CTA footprints in the sidebar) |

- Each skeleton is a polite live region (`role="status"`, `aria-live="polite"`, `aria-busy="true"`) with a visually hidden label ("Loading prices…", "Calculating volume tiers…", "Calculating quote..."). The visual shapes themselves are `aria-hidden`.
- The shimmer uses a theme-token gradient (`--mp-surface-hover` / `--mp-surface-alt`) so it adapts to dark mode and stops under `prefers-reduced-motion`. Static shapes are part of the base stylesheet, so the embeddable calculator (which does not inject `documentCss`) still displays grey placeholders.

### Per-Preset Rendering on Product Detail

Preset quotes and matrices arrive independently. Each price or matrix region reads only its own preset's status; Solid re-renders just the region whose value changed.
