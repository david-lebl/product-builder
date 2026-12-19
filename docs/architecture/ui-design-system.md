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

| Component | API / class | Use |
|---|---|---|
| Icons | `Icons(Icon.X, size)` | Stroke icons inheriting text color (Lucide set) |
| Form Fields | `FieldChrome`, `TextField`, `EmailField`, `PhoneField`, `PasswordField`, `SearchField`, `TextArea`, `NumberField`, `SelectField`, `DatePicker`, `DateRangePicker` (`mp-input-box*`, `mp-dp*`) | Unified Vaadin-style form controls with label, required marker, `(?)` label tooltip, leading/trailing icons & units, clear button, password reveal, `+/−` numeric steppers, EN/CS calendar date pickers, read-only & disabled states, compact density (`FieldSize.Sm`), helper text, character counter, and inline validation |
| Choice Controls | `Checkbox`, `CheckboxGroup`, `RadioGroup`, `OptionCardGroup`, `Switch`, `MultiSelectComboBox` (`mp-check*`, `mp-switch*`, `mp-option-card*`, `mp-ms*`) | Accessible boolean, radio, selectable card, toggle switch, and searchable tag-chip multi-select controls with inline validation |
| Form Validation & Layout | `Validator`, `FieldModel`, `FormModel`, `FormLayout` (`mp-form-grid*`, `mp-error-summary`) | Reactive EN/CS inline validation (`OnBlurThenLive` default), dirty/touched tracking, responsive multi-column form grids, form sections, and error summaries |
| Buttons | `Button`, `ButtonGroup`, `Controls.iconButton`, `Controls.segmented` (`mp-btn*`, `mp-seg*`) | Typed variants (`Primary`/`Secondary`/`Ghost`/`Danger`/`Success`), sizes (`Sm`/`Md`/`Lg`), icons, loading spinner state, count badges, tooltips, and segmented multi-buttons |
| Overlays | `Dialog`, `ConfirmDialog`, `Drawer`, `Popover` (`mp-modal*`, `mp-drawer*`, `mp-popover*`) | Unified modal dialogs (`Sm`/`Md`/`Lg`/`Fullscreen`), slide-over drawers (`Right`/`Left`/`Bottom`), and anchored popovers with Escape/backdrop dismissal and ARIA attributes |
| Feedback | `Alert`, `ProgressBar`, `Meter`, `ToastState`, `Controls.toastStack` (`mp-alert*`, `mp-progress*`, `mp-toast-stack`) | Semantic alerts with icons/dismiss/actions, determinate & indeterminate progress bars, threshold-colored utilization meters, and multi-tone stacked toasts |
| Layout & Navigation | `Card`, `SectionCard`, `Accordion`, `Details`, `Stepper`, `SplitLayout`, `Breadcrumbs`, `KeyValueList`, `TabBar` | Elevated/section cards, collapsible disclosures, horizontal & vertical steppers, persisted resizable split panes (`SplitRatio`), breadcrumbs, metadata grids, and tab bars |
| Tooltip | `Tooltip.wrap`, `Tooltip.help`, `data-tooltip="…"` | Accessible hover/focus tooltips with top/bottom/left/right placement and label `(?)` help triggers |
| Avatar & Empty state | `Controls.avatar`, `Controls.emptyState` | Initials avatars and empty-list placeholders |
| Combo box | `ComboBox.render`, `ComboBox.field`, `ComboBox.Handle` (`mp-combo-*`) | Searchable rich single-select with grouped options, match highlighting, keyboard nav, result count, and optional `FieldChrome` wrapper |
| Data table | `DataTable.render` (`mp-dt-*`) | Responsive Master-Detail data table with search, multi-select filters, sorting, pagination, and persisted resizable splitter |

### Interactive Component Catalog

`apps/web/kit-catalog` is a standalone, domain-free interactive component showcase (served at `/kit/` via `./scripts/dev.scala frontend --app kit --watch` and assembled with the demo site via `./scripts/dev.scala site`). It demonstrates every `ui/kit` component with live Light/Dark theme, EN/CS locale, and Normal/Compact density toggles.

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

- Each skeleton is a polite live region (`role="status"`, `aria-live="polite"`, `aria-busy="true"`) with a visually hidden label ("Loading prices…", "Calculating volume tiers…", "Calculating quote..."). The visual shapes themselves are `aria-hidden`.
- The shimmer uses a theme-token gradient (`--mp-surface-hover` / `--mp-surface-alt`) so it adapts to dark mode and stops under `prefers-reduced-motion`. Static shapes are typed stylesheet rules, so the embeddable calculator (which does not inject `documentCss`) still displays grey placeholders.

### Per-Preset Rendering on Product Detail

Preset quotes and matrices arrive independently. Each price or matrix region on the product detail page subscribes only to its own preset slice via `SignalOps.mapDistinct`, which emits only when the projected value changes, avoiding full-page re-renders as individual preset quotes arrive.
