# Running the Product Builder UI

This guide explains how to build, run, and test the Product Builder locally. The app includes two main views: the **Product Parameters** (print product configurator) and the **Visual Editor** (visual product editor for calendars, photo books, and wall pictures).

## Prerequisites

- Java 11+ (Java 17 recommended)
- Mill 1.1.3+
- A modern web browser

## Quick Start

### 1. Build the UI

From the project root directory, run:

```bash
mill apps.web.demo.fastLinkJS
```

This will:
- Compile the domain model for Scala.js
- Compile the UI code to JavaScript
- Generate `main.js` in `out/apps/web/demo/fastLinkJS.dest/`

The first build may take a while as it downloads dependencies.

### 2. Prepare the distribution

Copy the compiled files to a distribution directory:

```bash
mkdir -p dist
cp apps/web/demo/src/main/resources/index.html dist/
cp apps/web/demo/src/main/resources/*.css dist/
cp out/apps/web/demo/fastLinkJS.dest/main.js dist/
```

### 3. Serve the UI

Start a local HTTP server in the `dist` directory:

```bash
cd dist
python3 -m http.server 8080
```

Or use any other static file server of your choice.

### 4. Open in browser

Navigate to: http://localhost:8080/index.html

## Development Workflow

For faster development iterations:

1. Build with Mill:
   ```bash
   mill apps.web.demo.fastLinkJS
   ```

2. Copy the new `main.js` to `dist/`:
   ```bash
   cp out/apps/web/demo/fastLinkJS.dest/main.js dist/
   ```

3. Refresh your browser to see changes.

## Production Build

```bash
mill apps.web.demo.fullLinkJS

mkdir -p dist
cp apps/web/demo/src/main/resources/index.html dist/
cp apps/web/demo/src/main/resources/*.css dist/
cp out/apps/web/demo/fullLinkJS.dest/main.js dist/
```

## Testing

### Running Tests

```bash
# Run all domain tests
mill domain.jvm.test

# Run a single test suite (pattern match)
mill 'domain.jvm.test.testOnly *PriceCalculatorSpec'
```

### Test Suites

| Suite | Tests | Description |
|-------|-------|-------------|
| `ConfigurationBuilderSpec` | 34 | Valid/invalid configurations, error accumulation, weight rules, finish dependencies |
| `CatalogQueryServiceSpec` | 17 | Material/finish/spec filtering, progressive disclosure |
| `PriceCalculatorSpec` | 14 | Pricing calculations, breakdowns, area-based pricing, quantity tiers |
| `LocalizationSpec` | 17 | i18n, localized strings, error message translations |
| `BasketServiceSpec` | 17 | Basket operations, quantity management, totals |

### Tips for Faster Iteration

- Use `mill domain.jvm.test` instead of running all tests when you only changed domain code — it skips Scala.js compilation and is significantly faster.
- Compile the UI libraries with `./mill __.compile`. The UI tests live in `ui.{kit,storefront,calculator,backoffice,studio,e2e}.test`. They are Scala.js tests on Node + jsdom: run `npm ci` once, and have `node` on `PATH` (or set `NODE`).

## Using the UI

The app has two main views accessible via navigation buttons at the top: **Product Parameters** and **Visual Editor**. A language selector (English / Čeština) is available at the top level and applies to both views.

### Product Parameters (Product Configuration)

#### Step 1: Select Product Category
Choose from available categories (Business Cards, Flyers, Brochures, Banners, Packaging, Booklets, Calendars).

#### Step 2: Select Material
The dropdown shows only materials compatible with your selected category.

#### Step 3: Select Printing Method
Choose a printing method suitable for your category.

#### Step 4: Select Finishes (Optional)
The UI shows only finishes compatible with your material and category. You can select multiple finishes.

#### Step 5: Product Specifications
Enter specifications:
- **Quantity**: Number of items (e.g., 1000)
- **Size**: Width and height in millimeters (e.g., 90mm × 50mm for business cards)
- **Pages**: Optional, for multi-page products
- **Color Mode**: CMYK or Grayscale
- **Binding Method**: Required for booklets/calendars

#### Step 6: Validate Price in Preview & Add to Basket
Use the "Validate price" button in the Price Preview card (under total price) to validate the current configuration and toggle the detailed breakdown visibility. The main price card also shows price-per-item when quantity is greater than one. You can then add the configured product to the shopping basket with a specified quantity.

**Mobile & tablet (≤ 960px) — sticky price dock.** The side price summary is replaced by a dock pinned to the bottom of the screen:
- **Collapsed bar** — live total incl. VAT, quantity and net price per piece, plus the primary action (*Add to cart* in the storefront, *Order by email* in the calculator widget). When the quote has errors, the bar shows *Check configuration (n)* and the action is disabled.
- **Expanded sheet** — tap the price (chevron) to open the full summary: currency switch, gross / net / VAT / per-piece, B2B savings, a *Your Configuration* recap (product, size, quantity, speed, materials & finishes), warnings, press & weight details, the price breakdown and *Quick Order*. Tap the backdrop, the close button or the chevron to collapse it.
- **Add-to-cart feedback** — the button shows *Adding…* then turns green with *Added to cart* for about 2s (only when the add actually succeeded). The sheet collapses, and on phones (≤ 640px) the cart opens as a bottom sheet rising from the same edge. Tapping outside the cart closes it.

### Shopping Basket
- View all added items with product details (category, material, printing method, finishes)
- Update quantities for individual items
- Remove items or clear the entire basket
- See basket total calculation
- On phones the basket opens as a bottom sheet; tap outside it to close

### Visual Editor

The Visual Editor is a page-based designer for visual products:

#### Product Type & Format Selection
- **Product Type**: Monthly Calendar (12p), Weekly Calendar (52p), Bi-weekly Calendar (26p), Photo Book (12p), Wall Picture (1p)
- **Format**: Physical size in mm — varies by product type (e.g., Wall Calendar 210×297mm, Desk Calendar 297×170mm, Photo Book Square 210×210mm)

#### Page Canvas
- Drag, resize, and rotate elements on the canvas
- Canvas aspect ratio matches the physical format
- Template text fields (month names, day numbers) are locked and non-editable
- Click empty area to deselect all elements

#### Page Elements (left sidebar, first tab)
- **Photo upload**: Upload images from local machine; empty placeholders shown as dashed-border areas
- **Text elements**: Add text with bold/italic/alignment formatting
- **Shapes**: Lines and rectangles with configurable stroke/fill colors
- **Element list**: All elements with z-ordering (↑↓), duplicate (⎘), and delete (×) buttons
- **Property editors**: Type-specific forms for each selected element

#### Background (left sidebar, second tab)
- **Template selector**: Grid template
- **Background color**: Color picker
- **Background image**: Upload custom background
- **Apply to all**: Apply background or template to all pages

#### Page Navigation (bottom strip)
- Horizontal scrollable strip with page thumbnails
- Previous/Next buttons
- Click any thumbnail to jump to that page
- Works with any number of pages (1–52+)

## Key Features

- **Progressive Disclosure**: Options are enabled/disabled based on your selections, preventing invalid combinations
- **Real-time Compatibility**: The UI dynamically filters available materials, finishes, and methods based on business rules
- **Price Calculation**: Instant pricing with detailed breakdown including material costs, finish surcharges, and quantity discounts
- **Validation Feedback**: Clear error messages if configuration is invalid
- **Internationalization**: English and Czech language support with browser detection
- **Shopping Basket**: Manage multiple product configurations with quantities and totals
- **Visual Editor**: Multi-product visual design with interactive elements

## Architecture

The UI libraries (`ui/*`, Scala.js only) are written in **Laminar 17** on Airstream, with Kyo effects for
everything that talks to the facades. The building blocks live in `ui/kit` (`mpbuilder.ui.kit`):

- **`UI`** (`dsl`) — `Modifier[HtmlElement]`: an element, a text, a fragment (`UI.fragment`) or nothing (`UI.empty`).
- **State: `Ref[A]`** (`state`) — wraps an Airstream `Var`. Views read `ref.signal` (a `Ref` converts to a `Signal`).
  Kyo code reads and writes with `get` / `set` / `update` (`< Sync`). Views write with `setNow` / `writer`.
- **Reactive regions** — `signal.render(a => ui)` re-renders a region (wrapped in a `display: contents` box) on
  every change. It carries the focused control, the caret and scroll offsets over (`Preserve`), and gets a fresh
  inserter on every mount. Combine sources with `a.combineLatest(b)`. Never use a bare `child <--` over shared elements.
- **Event handlers** — `onClick.run(effect)` / `onInput.mapToValue.runWith(v => effect)`. A `Sync` effect runs inside
  the event, so controlled inputs never lag. An `Async` one is forked (`Run.fork`). Handlers only set state; loads
  observe it via `Loaders` (`latest` / `observe` / `latestEach`, awaited in tests with `settled`).
- **Translations** — `AppI18n[L]` (kit Fluent parser): `i18n.t(key, args)` is a `Signal[String]` that renders as text.
  `i18n.now(key)` reads it inside Kyo code.
- **Styling** — each library owns a theme object with a plain CSS string (`KitTheme.css`, `SharedTheme.css`,
  `ConfiguratorTheme.css`, `StorefrontTheme.pageCss`, `AdminTheme.pageCss`, `CalculatorTheme.widgetCss`). The boot
  injects it once as a `<style>` (`BrowserGlue.installPage` / `installCss`). Elements use classes or Laminar style props.
- **Boot** — `BrowserGlue.mount(ui, selector)` renders into `#app-root`. Each app's `*Boot` (`StorefrontBoot`,
  `BackofficeBoot`, `CalculatorBoot`) builds the state in a Kyo `Scope` and mounts the view.
- **Tests** — `HtmlSnapshot(ui)` mounts a view into jsdom and returns its HTML, with live input values reflected.
  `HtmlSnapshot.mounted(ui)(root => …)` keeps it mounted to dispatch real DOM events.

## Tips for AI Assistants / MCP Server Integration

When working with this codebase through an MCP server (e.g., GitHub Copilot Coding Agent or Claude Code):

### Build & Compile

- **Mill wrapper is included** — Run `./mill` from the project root. The `.mill-version` file pins the version.
- **First Mill invocation is slow** — It downloads dependencies and compiles everything. Allow 2–3 minutes for the first run. Subsequent runs use the incremental compiler and are much faster.
- **Use `mill domain.jvm.test` for fast domain testing** — Avoids Scala.js compilation overhead. Only use `mill __.test` when you need to verify all modules.

### Code Navigation

- **Domain model is in `modules/domain/`** — Cross-compiled for JVM and JS. All domain logic is pure (no IO effects).
- **UI is in `apps/web/demo/`** — Scala.js only. Uses Laminar for reactive rendering.
- **Visual editor model is in `CalendarModel.scala`** — Contains all types: `VisualProductType`, `ProductFormat`, `CanvasElement` ADT, `CalendarTemplate`, `CalendarPage`, `CalendarState`.
- **UI tests** — Run the tests of the library you changed (`./mill ui.storefront.test`, …) and `./mill ui.e2e.test` (Node + jsdom; `npm ci` once).

### Common Gotchas

- **`signal.render { ... }`** recreates the region's DOM on every emission. Set `selected` on `<option>` elements explicitly rather than relying on `value :=` on the `<select>`.
- **Exhaustive matching is mandatory** — All `enum` matches in domain code must cover every case without wildcards. The compiler enforces this.
- **`Money` is opaque** — Use `Money(bigDecimal)` to create, `.value` to extract. Never use `Double`.
- **Cross-compilation** — Domain code must work on both JVM and JS. Avoid JVM-only APIs (e.g., `java.io`, `java.sql`).

### Verifying UI Changes

Besides the UI test suites, verify UI changes by:
1. Running `./mill __.compile` to check for compilation errors
2. Building the JS with `mill apps.web.demo.fastLinkJS`
3. Copying `main.js` to `dist/` and opening in a browser
4. Taking screenshots for review

Note: In sandboxed MCP environments, localhost servers may not be accessible from the browser. You can create static HTML mockups with inline styles to preview layout changes.

## Troubleshooting

### JavaScript Errors in Browser Console
Check that `main.js` is properly copied to the `dist/` directory and accessible at `/main.js`.

### "Cannot find module" Errors
Make sure you're serving from the `dist/` directory and that `index.html`, `main.js`, and all CSS files are present.

### Compilation Errors
Ensure you're using Scala 3.3.3 (specified in `build.mill`). Scala 3.8.x has compatibility issues with Scala.js.

### Changes Not Reflecting
Clear your browser cache or do a hard refresh (Ctrl+F5 or Cmd+Shift+R).

## Next Steps

- Persistence layer for saving configurations and calendar/visual editor state
- Server-side API for validation and pricing
- Admin interface for managing catalogs and rules
- PDF generation for visual product pages and order proofs
