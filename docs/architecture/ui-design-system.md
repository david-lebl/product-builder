# UI Design System

The Storefront, Backoffice, Calculator and Design Studio share one typed design system in the domain-free `ui/kit` (`KitTheme`, `Icons`, `Controls`). Each UI library above it adds its own stylesheet section: `SharedTheme` (`ui/shared`), `ConfiguratorTheme`, `StorefrontTheme`, `CalculatorTheme`, `AdminTheme`. A rule lives in the lowest library whose components use its class; apps render `StorefrontTheme.pageStylesheet`, `AdminTheme.adminStylesheet` or `CalculatorTheme.widgetStylesheet` (plus the matching `pageDocumentCss` on full pages).

## Theming

- Colors are design tokens: `KitTheme.Palette.*` resolve to CSS variables `--mp-<name>`, each with a light and dark value.
- Modes: **System** (follows OS `prefers-color-scheme`), **Light**, **Dark**. The active mode is `data-theme="system|light|dark"` on `<html>`.
- `ThemeController` (shared by Storefront and Backoffice) holds the preference; browser hosts persist it in `localStorage["mpbuilder.theme"]` and apply it before first paint.
- Users switch via the header theme button (cycles System → Light → Dark) or the three-way selector in the mobile menu.
- The embeddable calculator renders in light theme by default.

## Typography & Motion

- Inter (loaded by host pages) with system-UI fallback; tabular numerals for tables and KPIs.
- Short entry animations for drawers, modals, menus and toasts; disabled under `prefers-reduced-motion`.
- Keyboard focus is shown with `:focus-visible` rings on buttons, pills, tabs, segments and cards.

## Components

The [component catalog](ui-component-catalog.md) shows every component live: `./scripts/dev.scala frontend --app kit`, or `/kit/` on GitHub Pages. Views use these components, never their CSS classes or a hand-written `<input>`; an option that is missing is added to the kit.

| Component | API / class | Use |
|---|---|---|
| Text field | `TextField(port, label)(options)` | Label, icon, clear button, help, inline error, counter, read-only, loading |
| Form | `FormField`, `Rule`, `Form` | Typed ZIO validation (`IO[FormInvalid, A]`) and submit; errors show after leaving a field |
| Tooltip | `Tooltip.hint(id, text)` | `(?)` with an explanation; hover, focus and tap |
| Icons | `Icons(Icon.X, size)` | Stroke icons inheriting text color |
| One of a few | `RadioGroup` | `_.segmented`, `_.pills`, `_.cards(n)` or plain radios; `Controls.languageSwitch` and `themeSwitch` are built on it |
| Several of a few, on/off | `CheckboxGroup`, `FilterPills`, `Checkbox`, `Switch` | A `Switch` applies at once, a `Checkbox` with the form |
| One or several of many | `ComboBox`, `MultiSelect` | Search, groups, match highlighting |
| Slider | `Slider(port, label)(min, max)(options)` | A number between two limits; `edit` on every move, `onChange` once at the end. Read-only, unit, own text |
| Color picker | `ColorPicker(port, label)(options)` | Swatches (`_.swatches`, `_.recent`), a `#RRGGBB` code, the browser's picker. Only whole colours reach the port; `Rule.hexColor` in forms |
| Inline edit | `InlineEdit(id, value, label, rule)(save)(options)`, `InlineEdit.number` | Rename in place: Enter and leaving save, Escape cancels, a refused value stays with its error |
| Dialog, drawer, popover, menu | `Dialog`, `ConfirmDialog`, `Drawer`, `Popover`, `Menu` | Focus goes in and comes back; Escape closes |
| Button, link button | `Button` | `Primary`, `Secondary`, `Ghost`, `Success`, `Warning`, `Danger`; `Xs`–`Lg`; icon, count, busy, pressed |
| Icon button | `IconButton` | Icon only, so its label is required; `_.tooltip` shows it |
| Copy button | `CopyButton(text)(options)` | Copies, and shows and says "Copied" or that it failed; `_.showLabel`. `Clipboard.write` alone for other cases |
| Button group | `ButtonGroup` | Buttons joined into one bar |
| Card, tabs, folds | `Card`, `Tabs`, `Accordion` | `_.section` for a card in a card |
| Facts, figures | `Facts`, `Kpi` | Name–value lists; headline numbers |
| Badge, avatar | `Badge`, `CountBadge`, `Avatar` | Status with a `Tone`; counts; initials |
| Steps, breadcrumbs | `Stepper`, `Breadcrumbs` | Progress of an order; way back |
| Data table | `DataTable`, `TableState`, `Pagination`, `SplitLayout` | Search, filters, sort, detail pane; Escape closes a `DetailPane` (after any layer above it) |
| Dates, files | `DateField`, `DateRangeField`, `FileDrop` | Calendar or typed; drop or browse |
| Alert, toast | `Alert`, `ToastState` + `ToastStack` | Message in the page; message about what just happened |
| Progress | `ProgressBar`, `Meter`, `Spinner`, `Skeleton` | Work done; a level such as credit used; short wait; content to come |
| Empty state | `EmptyState` | No results, empty lists |
| Error state | `ErrorState(title)(options)` | Content that could not be loaded: `_.text`, technical `_.detail`, `_.onRetry`, `_.busy` |
| CSS tooltip | `data-tooltip="…"` | Hover/focus hint on an element that has an accessible name of its own |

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
- Shown only in the production (HTTP) bundles, which pass `HttpClients.activity.inFlight` as their ports' `networkActivity`. The in-memory demo makes no network calls and omits the bar.

**Wiring:** `NetworkActivity` (`ui/kit/.../kit/components/NetworkActivity.scala`) is a DOM-free `Signal[Int]` counter. `HttpTransport.tracked(transport, activity)` wraps every exchange in `activity.track` with a `Sync.ensure` finalizer so failed, aborted, and interrupted requests always decrement the counter. `HttpClients.activity` is the page-wide tracker for the default transport. File uploads (`HttpClients.storefrontUploads` / `backofficeUploads`) are deliberately excluded because they display byte-level progress in the drop zone. Production entrypoints (`StorefrontMain`, `AdminMain`) pass `HttpClients.activity.inFlight` via `StorefrontPorts` / `BackofficePorts`, which `StorefrontBoot` / `BackofficeBoot` forward to `StorefrontApp.render` / `BackofficeApp.render`.

### Skeleton Placeholders

`LoadingIndicators` (`ui/kit/.../kit/components/LoadingIndicators.scala`) and `PriceMatrixView` (`ui/shared`) render placeholder blocks shaped like the content they replace:

| Where | Loading state | Skeleton |
|---|---|---|
| Product detail buy box | preset `QuoteStatus.Loading` | Price headline + two sublines (`LoadingIndicators.priceBlock`) |
| Product detail preset picker / comparison cards | preset `QuoteStatus.Loading` | Inline price block (`LoadingIndicators.inlinePrice`) |
| Price matrix (product detail, configurator modal) | `PriceMatrixStatus.Loading` | Matrix grid with skeleton cells: 5 rows × one column per known speed tier (`PriceMatrixView`) |
| Configurator quote sidebar / mobile dock / dock sheet | `QuoteStatus.Loading` | Price block (+ CTA footprints in the sidebar) |
| Backoffice dashboard, order detail, catalog, pricing, staff & store settings | data not loaded yet | Shapes of the page to come (`LoadingViews` in `ui/backoffice`) |

- Each skeleton is a polite live region (`role="status"`, `aria-live="polite"`, `aria-busy="true"`) with a visually hidden label ("Loading prices…", "Calculating volume tiers…", "Calculating quote..."). The visual shapes themselves are `aria-hidden`.
- The shimmer uses a theme-token gradient (`--mp-surface-hover` / `--mp-surface-alt`) so it adapts to dark mode and stops under `prefers-reduced-motion`. Static shapes are typed stylesheet rules, so the embeddable calculator (which does not inject `documentCss`) still displays grey placeholders.

### Per-Preset Rendering on Product Detail

Preset quotes and matrices arrive independently. Each price or matrix region on the product detail page subscribes only to its own preset slice via `SignalOps.mapDistinct`, which emits only when the projected value changes, avoiding full-page re-renders as individual preset quotes arrive.
