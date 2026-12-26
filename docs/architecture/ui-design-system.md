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

The [component catalog](ui-component-catalog.md) shows every field and form component live: `./scripts/dev.scala frontend --app kit`, or `/kit/` on GitHub Pages. Forms use kit fields, never a hand-written `<input>`; an option that is missing is added to the kit.

| Component | API / class | Use |
|---|---|---|
| Text field | `TextField(port, label)…ui` | Label, icon, clear button, help, inline error, counter, read-only, loading |
| Password, search | `PasswordField`, `SearchField` | Show the password; Escape clears a search |
| Text area | `TextArea` | Several lines, counter |
| Number field | `NumberField` | Decimal comma or dot, unit, −/+ buttons and arrow keys |
| Select | `SelectField`, `SelectField.optional` | Typed options, up to about ten; otherwise `ComboBox` |
| Form | `FormField`, `Rule`, `Form` | Typed validation and submit; errors show after leaving a field |
| Form layout | `FormLayout.form` / `section` / `row` / `cell` / `actions`, `ErrorSummary` | Structure of a form; the summary lists what to correct after a refused submit |
| Tooltip | `Tooltip.hint(id, text)` | `(?)` with an explanation; hover, focus and tap |
| Icons | `Icons(Icon.X, size)` | Stroke icons inheriting text color |
| Choice | `ChoiceGroup(port, label)(values)(text)` + `.cards` / `.pills` / `.segmented` | One of up to about seven visible options; `ChoiceItem` adds badge, icon, details |
| Several choices | `CheckboxGroup`, `MultiSelect` | A set of values from a short or a long list |
| Checkbox, switch | `Checkbox`, `Switch` | One yes or no; `Checkbox.card` opens more fields |
| Button | `Button(label)…ui` | Six tones, four sizes, icons, count, busy, pressed, link; only `.submit` submits a form |
| Button group | `ButtonGroup(label)(buttons)` | Joined buttons |
| Icon button | `IconButton(icon, label)…ui` | Icon-only actions; the label is required for screen readers. `IconButton.avatar(name, label)` shows initials instead |
| Chip, card button | `Chip(label)`, `RemovableTag`, `CardButton` | Actions that look like choices: suggestions, filters, demo accounts |
| Card | `Card(title)(content)`, `Card.plain` | A framed part of a page, with badges and buttons in its head |
| Tabs | `Tabs(id, label, active, onSelect)(items).panel(content)` | One of several parts of a page; arrow keys |
| Details on demand | `Disclosure`, `Accordion` | What most users do not need |
| Facts | `KeyValues(KeyValue(label, value)…)`, `StatCard` | Values that are read; numbers of an overview |
| Progress and path | `Stepper`, `Breadcrumbs` | How far an order is; where the page is |
| Table | `DataTable`, `Pagination`, `SplitLayout` | Search, filters, sorting, details next to the list |
| Date | `DateField`, `DateRangeField` | A day or a period, with the browser's calendar |
| File drop zone | `DropZone` | The visual part; the browser code of the app takes the files |
| Badge, avatar | `Badge(text, tone, icon)`, `Avatar(name)` | A status or a count; initials of staff and customers |
| Dialog, drawer | `Dialog(id, title, onClose)(content)`, `Drawer(…)` | A window above the page; keeps Tab inside, Escape closes it |
| Question | `ConfirmDialog` | Before an action, with an optional reason |
| Popover, menu | `Popover`, `ActionMenu` | Small panels at a control |
| Toast | `Toasts` | Results of actions; tones, stacking, "Undo" |
| Alert | `Alert(title)` + `.warning` / `.danger` / … | Messages that stay in the page |
| Progress | `Progress`, `Spinner` | Known and unknown waiting time |
| Empty state | `EmptyState(icon, title)` | No-results / empty lists |
| CSS tooltip | `data-tooltip="…"` | Hover/focus hint on an element that has an accessible name of its own |
| Combo box | `ComboBox(port, handle, label)(items)…ui` | One of many options: search without accents, groups, keyboard |

## Responsive Behavior

- All widths: the account button of the storefront header shows only initials; name and tier are in its tooltip.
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

**Wiring:** `NetworkBar` renders it. `NetworkActivity` (`ui/kit/.../kit/components/NetworkActivity.scala`) is a DOM-free `Signal[Int]` counter. `HttpTransport.tracked(transport, activity)` wraps every exchange in `activity.track` with a `Sync.ensure` finalizer so failed, aborted, and interrupted requests always decrement the counter. `HttpClients.activity` is the page-wide tracker for the default transport. File uploads (`HttpClients.storefrontUploads` / `backofficeUploads`) are deliberately excluded because they display byte-level progress in the drop zone. Production entrypoints (`StorefrontMain`, `AdminMain`) pass `HttpClients.activity.inFlight` via `StorefrontPorts` / `BackofficePorts`, which `StorefrontBoot` / `BackofficeBoot` forward to `StorefrontApp.render` / `BackofficeApp.render`.

### Skeleton Placeholders

`Skeleton` (`ui/kit/.../kit/components/Skeleton.scala`) and `PriceMatrixView` (`ui/shared`) render placeholder blocks shaped like the content they replace:

| Where | Loading state | Skeleton |
|---|---|---|
| Product detail buy box | preset `QuoteStatus.Loading` | Price headline + two sublines (`Skeleton.price`) |
| Product detail preset picker / comparison cards | preset `QuoteStatus.Loading` | Inline price block (`Skeleton.inlinePrice`) |
| Price matrix (product detail, configurator modal) | `PriceMatrixStatus.Loading` | Matrix grid with skeleton cells: 5 rows × one column per known speed tier (`PriceMatrixView`) |
| Configurator quote sidebar / mobile dock / dock sheet | `QuoteStatus.Loading` | Price block (+ CTA footprints in the sidebar) |

- Each skeleton is a polite live region (`role="status"`, `aria-live="polite"`, `aria-busy="true"`) with a visually hidden label ("Loading prices…", "Calculating volume tiers…", "Calculating quote..."). The visual shapes themselves are `aria-hidden`.
- The shimmer uses a theme-token gradient (`--mp-surface-hover` / `--mp-surface-alt`) so it adapts to dark mode and stops under `prefers-reduced-motion`. Static shapes are typed stylesheet rules, so the embeddable calculator (which does not inject `documentCss`) still displays grey placeholders.

### Per-Preset Rendering on Product Detail

Preset quotes and matrices arrive independently. Each price or matrix region on the product detail page subscribes only to its own preset slice via `SignalOps.mapDistinct`, which emits only when the projected value changes, avoiding full-page re-renders as individual preset quotes arrive.
