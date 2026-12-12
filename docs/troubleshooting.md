# Troubleshooting

> Known issues, common problems from agent sessions, and their solutions. This document is a living knowledge base — agents and developers should add entries when encountering and resolving issues.

---

## Build & Compilation

### Mill StackOverflow on `DeriveJsonCodec.gen[PricingRule]`

**Symptom:** JVM StackOverflow error when compiling with Mill, specifically when the Scala 3 compiler expands macros for `PricingRule` (19+ enum variants).

**Solution:** The file `.mill-jvm-opts` must contain `-Xss8m` to increase the JVM stack size. This file is committed to the repo and must not be removed or added to `.gitignore`.

**Files:** `.mill-jvm-opts`, `.gitignore`

---

### `OutOfMemoryError: Java heap space` while linking Scala.js bundles

**Symptom:** `./mill '{ui,ui-admin,ui-calculator,ui-editor}.fastLinkJS'` (CI step "Link Scala.js bundles", or `./scripts/dev.scala site`) fails with `java.lang.OutOfMemoryError: Java heap space` in `org.scalajs.linker.backend.javascript.ByteArrayWriter` / `SourceMapWriter`.

**Cause:** The Scala.js linker runs inside the Mill daemon JVM. Without `-Xmx` the JVM caps its heap at ¼ of physical RAM (4 GB on the 16 GB `ubuntu-latest` runner). The four bundles are linked in parallel and each one, with its source map, is held in memory while it is written (fastLink output is 60–107 MB of JS plus 38–57 MB of source map per bundle). After `__.compile` and `__.test` have already filled the daemon, 4 GB is not enough.

**Solution:** `.mill-jvm-opts` sets `-Xmx6g` (next to `-Xss8m`). Mill restarts the daemon when this file changes. If a bundle grows enough to hit the limit again, raise `-Xmx` or link with fewer parallel jobs (`./mill -j 2 …`).

**Production variant (`fullLinkJS`, deploy workflows):** 6 GB is still not enough for four parallel `fullLinkJS` runs (optimizer + Closure Compiler per bundle; the log ends with `Emitter: Class tree cache stats …` then `OutOfMemoryError`). `./scripts/dev.scala site` (and multi-app `--prod` builds) therefore compiles the apps in one parallel invocation, then links each production bundle in its own `./mill <app>.fullLinkJS` and runs `./mill shutdown` after each, so every link starts in a fresh daemon with the full heap and no linker caches from the previous bundle.

**Files:** `.mill-jvm-opts`, `scripts/dev.scala`

---

### sbt not pre-installed in CI/sandbox environments

**Symptom:** `sbt: command not found` when trying to build with sbt in a fresh environment.

**Solution:**
```bash
curl -sL https://github.com/sbt/sbt/releases/download/v1.12.3/sbt-1.12.3.tgz -o /tmp/sbt.tgz
tar xzf /tmp/sbt.tgz -C /tmp
export PATH="/tmp/sbt/bin:$PATH"
```

---

### Mill not pre-installed in CI/sandbox environments

**Symptom:** `mill: command not found` in CI or sandbox.

**Solution:** CI installs Mill 1.1.3 via:
```bash
curl -fL "https://repo1.maven.org/maven2/com/lihaoyi/mill-dist/1.1.3/mill-dist-1.1.3-mill.sh" -o /usr/local/bin/mill
chmod +x /usr/local/bin/mill
```
Note: Use the `-mill.sh` suffix for Linux (not `.exe`).

**Files:** `.github/workflows/ci.yml`

---

## Domain & Pricing

### Price doesn't change when selecting manufacturing speed

**Symptom:** Selecting different manufacturing speeds in the UI has no effect on the displayed price.

**Cause:** `ManufacturingSpeedSurcharge` pricing rules must be present in ALL pricelists (USD, CZK, CZK Sheet). The UI uses `SamplePricelist.pricelistCzkSheet`. Without these rules, `PriceCalculator` returns `None` for speed surcharge.

**Solution:** Ensure `ManufacturingSpeedSurcharge` rules are added to all three pricelists in `SamplePricelist.scala`.

**Files:** `modules/domain/src/main/scala/mpbuilder/domain/sample/SamplePricelist.scala`

---

### Sticker ink cost is silently zero for certain material/method combinations

**Symptom:** A sticker configuration calculates correctly for material cost but produces no ink line and an understated total price. No error is returned — the calculation simply omits the ink component.

**Cause:** `PriceCalculator` selects the ink-pricing strategy based on the material pricing rule:
- **Base-priced material** (`MaterialBasePrice`) → `InkPricingBasis.SheetOrUnit` → looks for `InkConfigurationSheetPrice`
- **Area-priced material** (`MaterialAreaPrice` / `MaterialAreaTier`) → `InkPricingBasis.Area` → looks for `InkConfigurationAreaPrice`

Large-format inkjet methods (UV inkjet, solvent inkjet, Epson 8-color) only have `InkConfigurationAreaPrice` rules. Digital and offset only have `InkConfigurationSheetPrice` rules. When a base-priced paper material (adhesiveStock, Yupo) is combined with a large-format inkjet method, or when an area-priced vinyl material is combined with digital/offset, the ink rule is not found and `inkConfigLine` is `None` (ink cost = 0, silently).

**Solution:** `SampleRules` now contains two `ConfigurationConstraint` rules for the stickers category that prevent these mismatched combinations at validation time:
1. Vinyl-family materials require a large-format inkjet process (UV / solvent / extended gamut).
2. Large-format inkjet processes require a vinyl-family material.

If validation is bypassed and `PriceCalculator` is called directly, the bug still exists — the ink line will be absent. See also the BUG-documenting tests in `PriceCalculatorSpec.scala` (`"BUG: adhesiveStock sticker + UV inkjet…"` and `"BUG: vinyl sticker + digital…"`).

A more robust fix would be for `PriceCalculator` to return a `PricingError` when the ink-pricing basis and the print method's available rules are incompatible (e.g. no `InkConfigurationAreaPrice` found for an area-priced material), rather than silently returning `None`. This is tracked as a follow-up item.

**Files:**
- `modules/domain/src/main/scala/mpbuilder/domain/sample/SampleRules.scala` (fix)
- `modules/domain/src/test/scala/mpbuilder/domain/PriceCalculatorSpec.scala` (bug documentation tests)
- `modules/domain/src/test/scala/mpbuilder/domain/ConfigurationBuilderSpec.scala` (constraint tests)

---

## UI & Scala.js

### Laminar `combineWith` tuple flattening issues

**Symptom:** Compilation errors or runtime issues when combining multiple signals with `combineWith`.

**Cause:** Tuples are flattened via `tuplez`. Using `case (a, b) =>` pattern matching can fail.

**Solution:** Always use explicit argument types in the handler:
```scala
// ✅ Correct
signal1.combineWith(signal2).map((a: TypeA, b: TypeB) => ...)

// ❌ Incorrect
signal1.combineWith(signal2).map { case (a, b) => ... }
```

---

### Laminar `Element` helper cannot return `emptyNode`

**Symptom:** Scala type mismatch when a helper method is declared to return `Element` but uses `emptyNode` in one branch.

**Cause:** `emptyNode` is a `CommentNode`, not an `Element`, so it does not satisfy a strict `Element` return type.

**Solution:** Return `Option[Element]` from optional helper methods and render with `.getOrElse(emptyNode)` (or adjust the helper return type to a compatible node/modifier abstraction).

**Files:** `modules/ui-productbuilder/src/main/scala/mpbuilder/ui/productbuilder/components/PricePreview.scala`

---

### Every click freezes for seconds after opening a product page (real backend only)

**Symptom:** Against the HTTP backend (`HttpStorefrontFacade`), opening a product detail page makes the whole UI
unresponsive: further clicks (navigation, menu, cart) only take effect seconds later, all at once. The in-memory
demo feels fine and JVM UI tests pass.

**Cause:** Kyo UI's DOM backend (kyo-ui 1.0.0-RC7, `kyo/internal/DomBackend.scala`) runs **every** event handler
(`onClick`, `onInput`, …) on ONE single-consumer drain fiber, sequentially, to preserve event ordering. A handler
that awaits network I/O blocks every later event until it returns. `navigate` used to await all preset quotes and
then all price matrices one by one.

**Solution:** Event handlers only set signals (route, currency, preset selection, draft, …); loads are derived from
them with `mpbuilder.ui.kit.task.Loaders`, a thin layer over Kyo's structured concurrency: `latest(key)(load)` /
`observe(key)(setup)` run `Signal.observe` on a scoped `Fiber.init`, so every key value gets its own `Scope`, which
Kyo closes — interrupting that value's loads and waiting for them — before the next value starts. Superseded loads
therefore never publish, and everything stops with the `Scope` that started it (`StorefrontState.init` and
`ConfiguratorController.init` require one: `KyoApp`'s run, the calculator widget's `Scope.run`, a kyo-test leaf).
Publish each result as it arrives. Tests await the loads with `state.settled` / `configurator.settled` instead of
sleeping.

**Files:** `ui/kit/src/main/scala/mpbuilder/ui/kit/task/Loaders.scala`,
`ui/storefront/src/main/scala/mpbuilder/ui/storefront/AppState.scala`,
`ui/configurator/src/main/scala/mpbuilder/ui/configurator/ConfiguratorState.scala`

---

## Agent Session Issues

### Agent cannot push to repository

**Symptom:** Git push commands fail in agent sandbox environments.

**Solution:** Use `report_progress` tool to push changes. Direct `git push` is not available in sandboxed agent environments.

---

### Agent cannot access .github/agents/ directory

**Symptom:** Security restriction prevents reading files in `.github/agents/`.

**Solution:** These files contain instructions for other agents and are not relevant. Use `CLAUDE.md` and `AGENTS.md` for agent configuration instead.

---

*To add a new entry, use this template:*

```markdown
### Short descriptive title

**Symptom:** What you observe (error message, unexpected behavior).

**Cause:** Why it happens (if known).

**Solution:** Step-by-step fix.

**Files:** Relevant file paths (optional).
```

---

### Wrong `FoldType` / `BindingMethod` / `ManufacturingSpeed` enum variant names

**Symptom:** Compilation error `value X is not a member of object mpbuilder.domain.model.FoldType` (or `BindingMethod` / `ManufacturingSpeed`).

**Cause:** The actual enum cases differ from commonly assumed names.

**Correct values:**
- `FoldType`: `Half, Tri, Gate, Accordion, ZFold, RollFold, FrenchFold, CrossFold`
- `BindingMethod`: `SaddleStitch, PerfectBinding, SpiralBinding, WireOBinding, CaseBinding`
- `ManufacturingSpeed`: `Express, Standard, Economy`

**Files:** `modules/domain/src/main/scala/mpbuilder/domain/model/specification.scala`, `modules/domain/src/main/scala/mpbuilder/domain/model/manufacturing.scala`

---

### `dom.window.encodeURIComponent` not available in Scala.js

**Symptom:** Compilation error `value encodeURIComponent is not a member of org.scalajs.dom.Window`.

**Cause:** `org.scalajs.dom.Window` does not directly expose the global `encodeURIComponent` function.

**Solution:** Use `scala.scalajs.js.URIUtils.encodeURIComponent(str)` instead. Keep `import org.scalajs.dom` for other `dom.window` usage (e.g. `dom.window.location.href`).

```scala
import scala.scalajs.js.URIUtils
val encoded = URIUtils.encodeURIComponent(str)
```

**Files:** `modules/ui-productbuilder/src/main/scala/mpbuilder/ui/productbuilder/components/EmailOrderModal.scala`

---

### `PriceCalculator` match structure produces unreachable case for sheet/base pricing

**Symptom:** After adding a new priority-based match at the top of `calculateComponentBreakdown` (e.g. `areaTierRule match`), sheet-priced and base-priced materials silently fall through to `NoSizeForAreaPricing` / `NoBasePriceForMaterial` errors instead of computing correctly.

**Cause:** The pattern `someOption.orElse(anotherOption) match { case Some(x) => …; case _ => …; case None => … }` has an unreachable `case None =>` because `case _` is exhaustive. The sheet/base fallback was placed in the dead `case None` branch.

**Solution:** Use a strictly nested match structure with no wildcard `case _` at the outer level:
```scala
areaTierRule match
  case Some(tierRule) => // tier area pricing
  case None =>
    areaRule match
      case Some(areaPrice) => // flat area pricing
      case None =>
        sheetRule match
          case Some(sp) => // sheet pricing
          case None =>
            baseRule match
              case Some(bp) => // base pricing
              case None => Validation.fail(…)
```

**Files:** `modules/domain/src/main/scala/mpbuilder/domain/pricing/PriceCalculator.scala`

---

### Scoring finish causes `MissingScoringPrice` pricing error in `pricelistCzkSheet`

**Symptom:** Selecting the Scoring finish in the product builder shows a pricing error "No scoring price rule found for 1 crease(s)" even though the product and pricelist appear correct.

**Cause:** `pricelistCzkSheet` (the CZK sheet-based pricelist used in the UI) was missing `ScoringCountSurcharge` rules. When a user selects the Scoring finish, the UI sets `ScoringParams(creaseCount=1)` as the default. `PriceCalculator.computeSingleFinishLine` then looks for a `ScoringCountSurcharge(1, …)` rule — and fails because the sheet pricelist only had a generic `FinishTypeSurcharge(Scoring)`, not the crease-specific rules.

**Solution:** Add `ScoringCountSurcharge(1..N, …)` and `ScoringSetupFee(…)` to `pricelistCzkSheet` in `SamplePricelist.scala`. The generic `FinishTypeSurcharge(Scoring)` can remain as a fallback for Scoring finishes without `ScoringParams` (backward compat), but must NOT be the sole rule when crease-parameterised scoring is used.

**Files:** `modules/domain/src/main/scala/mpbuilder/domain/sample/SamplePricelist.scala`

---

## UI / Reactive State

### Manufacturing UI shows nothing (blank page) after catalog changes

**Symptom:** The entire Manufacturing tab is blank — no sidebar, no content, nothing rendered.

**Cause:** `ManufacturingViewModel` is a Scala.js singleton object. Its initializer calls `generateSampleOrders()`, which calls `ConfigurationBuilder.build(...).toEither.toOption.get`. If the build fails (e.g. because a sample config references a material that is no longer in `allowedMaterialIds` for that category), `.get` on `None` throws `NoSuchElementException` and the object initialization crashes. In Scala.js, a crashed singleton makes all code that references it fail silently, leaving the tab blank.

**Solution:** Keep the material IDs in `ManufacturingViewModel.generateSampleOrders()` in sync with `SampleCatalog`. When a category's `allowedMaterialIds` changes, update the corresponding `buildConfig` call in the VM. In this case, the Banners category was changed from `vinylId` to `pvc510gId`, so the banner sample order had to switch to `pvc510gId`.

**Files:** `apps/web/demo/src/main/scala/mpbuilder/ui/manufacturing/ManufacturingViewModel.scala`

---

### Pricelist editor table is empty after adding new `PricingRule` variants

**Symptom:** The Pricing Rules table in the Catalog Editor / Pricelist view shows no rows, even though rules exist in the pricelist.

**Cause:** `PricelistEditorView.pricingRuleSummary` and `pricingRuleTypeName` are non-exhaustive `match` expressions over `PricingRule`. When the pricelist contains a rule variant that has no match arm, Laminar's reactive signal throws a `MatchError` inside `.map`, which stops signal propagation and leaves `children` empty.

**Solution:** Whenever a new `PricingRule` variant is added, add a corresponding case to **both** `pricingRuleSummary` (returns a display string) **and** `pricingRuleTypeName` (returns the type name string) in `PricelistEditorView`. The Scala compiler emits a non-exhaustive match warning for these matches; treat those warnings as errors.

**Files:** `apps/web/demo/src/main/scala/mpbuilder/ui/catalog/views/PricelistEditorView.scala`


---

### Widget controls lose their padding — scoping a reset raises its specificity

**Symptom:** In the standalone calculator, inputs have no padding (text sits flush against the left edge) and buttons like *Add to Basket* and *Validate price* collapse to a thin bar. The same components look correct in the SPA. Confusingly, some controls are fine — anything styled through its own class, e.g. `.email-order-btn`.

**Cause:** The widget replaces the SPA's global `reset.css` with a `.mp-calculator`-scoped equivalent, because `* { margin: 0; padding: 0 }` and `body { … }` would restyle the host page. But scoping changes the weight: `.mp-calculator *` is specificity **(0,1,0)**, while the base control styles in `utilities.css` — `button { padding: 8px 20px }`, `select, input { padding: 7px 10px }` — are bare element selectors at **(0,0,1)**. The reset therefore wins and zeroes their padding.

Specificity beats source order, so **reordering the concatenation does not fix this.** Class-styled controls survive because their rules are also (0,1,0) and come later in the file, which is why the breakage looks arbitrary.

**Solution:** Wrap the scoped selectors in `:where()`, which contributes zero specificity:

```css
:where(.mp-calculator),
:where(.mp-calculator *) { margin: 0; padding: 0; box-sizing: border-box; }
```

That weighs (0,0,0) — exactly like the `*` selector it replaces — so it behaves as a true reset while staying confined to the widget. Keep the file prepended (the position `reset.css` has in the SPA), and keep the typography rule on a plain `.mp-calculator` selector so it still wins against the host page's `body`.

**Verify with computed styles, not screenshots.** Inputs carry `height: 36px` independently of padding, so a zero-padding input still looks roughly right in a screenshot. Compare `getComputedStyle(el).padding` for the same elements in both apps.

**Files:** `apps/web/calculator/css/reset-scoped.css`, `apps/web/calculator/build-css.sh`

---

### `MatchError` from `EmailOrderModal.formatSpec` on a full configuration

**Symptom:** Building the order e-mail for a basket throws a `MatchError`, or a Laminar signal silently stops updating.

**Cause:** `formatSpec` matches on `SpecValue`. The single-configuration path only ever fed it the specs the form had produced, so a missing `BleedSpec` arm went unnoticed. The basket path iterates `ProductConfiguration.specifications.specs.values`, which contains every spec the configuration carries — including `BleedSpec`.

**Solution:** Keep `formatSpec` exhaustive over `SpecValue`. The compiler emits a non-exhaustive match warning for it; treat that warning as an error, as with `PricelistEditorView`'s `PricingRule` matches.

**Files:** `modules/ui-productbuilder/src/main/scala/mpbuilder/ui/productbuilder/components/EmailOrderModal.scala`

---

### Product builder renders with SPA behaviour (or crashes) in a new host app

**Symptom:** A new app embedding `ProductBuilderApp` shows concrete completion dates, an artwork section, or a "Proceed to Checkout" button that goes nowhere.

**Cause:** `mpbuilder.ui.productbuilder` reads its host-specific behaviour from the `BuilderEnvironment` singleton. If the host never calls `BuilderEnvironment.init(...)`, the defaults apply (no queue data, no artwork, a no-op basket action) — and if it installs the wrong environment, it gets the other app's behaviour.

**Solution:** Call `BuilderEnvironment.init(...)` once, before the first render. The SPA does this in `Main.main` with `FullAppEnvironment.environment`; the calculator does it in `CalculatorWidget.mount` with `CalculatorEnvironment.environment(config)`.

**Files:** `modules/ui-productbuilder/src/main/scala/mpbuilder/ui/productbuilder/BuilderEnvironment.scala`, `apps/web/demo/src/main/scala/mpbuilder/ui/Main.scala`, `apps/web/calculator/src/main/scala/mpbuilder/calculator/CalculatorWidget.scala`

---

### `JsonReaderException: expected key: "type"` when reading a JSONB row (pre-Kyo, jsoniter)

**Symptom:** A value written with the `modules/json` codecs round-trips in memory but fails to decode after a trip through a PostgreSQL `JSONB` column, with `expected key: "type"`.

**Cause:** `JSONB` does not preserve object key order (it sorts keys by length, then bytes). jsoniter-scala, by default, requires an ADT's discriminator field to be the **first** key of the object.

**Solution:** The shared `JsonSupport.config` sets `.withRequireDiscriminatorFirst(false)`. Always derive persisted codecs with `JsonCodecMaker.make(config)` from `mpbuilder.json.JsonSupport`, never with the library default config.

**Files:** `modules/json/src/main/scala/mpbuilder/json/JsonSupport.scala`

---

### `Conflicting definitions: given_JsonValueCodec_List` (or `_NonEmptyChunk`)

**Symptom:** Several `given JsonValueCodec[List[X]] = …` / `given JsonValueCodec[NonEmptyChunk[X]] = …` in one object fail to compile.

**Cause:** Anonymous givens are named after the outer type constructor only, so `List[A]` and `List[B]` both become `given_JsonValueCodec_List`.

**Solution:** Name them: `given listOrderView: JsonValueCodec[List[OrderView]] = …`, `given necOrderLine: JsonValueCodec[NonEmptyChunk[OrderLine]] = …`.

**Files:** `modules/json/src/main/scala/mpbuilder/json/*Codecs.scala`, `modules/{storefront,backoffice}/01-i-tapir-api/…/http/api/*ApiCodecs.scala`, `modules/api-kernel/src/main/scala/mpbuilder/api/ApiKernelCodecs.scala`

---

### Tapir schema derivation: "Could not find Schema", then "Class too large" (pre-Kyo)

**Symptom:** `sttp.tapir.generic.auto` derivation of domain bodies reports `Could not find Schema for type …` deep inside the catalog tree; raising `-Xmax-inlines` makes it compile in ~2 minutes and then fails emitting with `Class too large` / `Method too large`.

**Cause:** Magnolia inlines the entire catalog/pricing/order ADT tree per endpoint. It hits the inline limit first, then JVM class-file limits; the generated code would also bloat the Scala.js client bundle.

**Solution:** Bodies use lightweight named schemas (`ApiSupport.body[T]`, `jsonList[T]`, `ApiSchemas.named`). The jsoniter codecs are the source of truth for body structure. Opaque types still need explicit schemas (`ApiSchemas`), including ones from other contexts, e.g. `manufacturing.WorkflowId` / `StepId` reached via `ManufacturingError`.

**Files:** `modules/api-kernel/src/main/scala/mpbuilder/api/ApiSchemas.scala`, `modules/api-kernel/src/main/scala/mpbuilder/api/ApiSupport.scala`

---

### Facade-generated IDs collide after a server restart

**Symptom:** With PostgreSQL storage, the first order after a restart fails with a unique violation or overwrites `ord-1`.

**Cause:** `StorefrontFacade` used to number orders, lines and artwork from an in-memory counter that restarted at 0.

**Solution:** Facades take an `IdSequence` port: `IdSequence.inMemoryLayer()` in the static demo, `PostgresIdSequence.layer` (`platform.id_sequence`, starting at 10000) in persistent mode.

**Files:** `modules/shared/src/main/scala/mpbuilder/shared/BlobStorage.scala` (`IdSequence`), `platform/src/main/scala/mpbuilder/platform/db/PostgresIdSequence.scala`

---

### Frontend on another origin can't load data from the API (CORS preflight 405)

**Symptom:** The SPA served from e.g. `http://localhost:3000` with `window.__API_BASE_URL__ = "http://localhost:8080"` renders the catalog, but quotes, cart, login and all admin calls fail. Chrome reports *"Response to preflight request doesn't pass access control check: It does not have HTTP ok status"*, and `OPTIONS` requests return **405**.

**Cause:** Browsers send an `OPTIONS` preflight before every cross-origin JSON `POST`/`PUT`/`DELETE` and every request with an `Authorization` header. zio-http's `Middleware.cors` added CORS headers but did not answer the preflight; Tapir saw no `OPTIONS` endpoint and rejected it with 405. Plain `GET`s (catalog, showcases) skip the preflight, so curl and the first screen looked fine. The JVM E2E client never sends preflights either.

**Solution:** CORS was first handled by Tapir's `CORSInterceptor`, then by kyo-http's server-wide policy; since the ZIO rewrite it is zio-http's `Middleware.cors` (`ApiHttpServer.cors`), which answers preflights for every endpoint with 204 (see also *CORS preflight answers 204 but without `Access-Control-Allow-Headers`* below). `PlatformE2ESpec` now asserts a 2xx preflight for storefront and admin endpoints. If you change CORS handling, verify with:

```bash
curl -i -X OPTIONS localhost:8080/api/v1/storefront/builder/quote \
  -H "Origin: http://localhost:3000" -H "Access-Control-Request-Method: POST" \
  -H "Access-Control-Request-Headers: content-type,authorization"
```

**Files:** `apps/server/core/src/main/scala/mpbuilder/app/http/ApiHttpServer.scala`, `apps/server/dev/src/test/scala/mpbuilder/app/dev/PlatformE2ESpec.scala`

---

### Mill compile fails with `UnsupportedClassVersionError` (class file version 69.0)

**Symptom:** `./mill __.compile` fails in `ui.kit.jvm.compile` (or any Kyo module) with
*"kyo/Frame$package$Frame$ has been compiled by a more recent version of the Java Runtime (class file version 69.0), this version of the Java Runtime only recognizes class file versions up to 61.0"*.

**Cause:** Kyo 1.0.0-RC7 targets JDK 25, but the shell's default `java` (and therefore the Mill daemon) is an older JDK (here 17). Kyo macros run inside the compiler and can't load the class files.

**Solution:** Fixed permanently — the `build.mill` header pins `//| mill-jvm-version: temurin:25.0.1` (it used to be `system`, i.e. "whatever `java` is on `PATH`"). The `./mill` launcher downloads that JDK via Coursier once (cached under `~/Library/Caches/Coursier/arc` on macOS) and runs the daemon, compiler and tests on it, so the shell's `java`/`JAVA_HOME` no longer matter. If you still see this error, check the header wasn't reverted to `system`, then restart the daemon: `./mill shutdown && ./mill __.compile`.

**Files:** `build.mill`

---

### Large blank gaps under form inputs (`mp-field` in a column)

**Symptom:** ~180px of empty space below inputs in the staff login card, the configurator category select, etc.

**Cause:** `mp-field` set `flex-grow: 1; flex-basis: 180px` for wrapping field rows. Inside a *column* flex container, `flex-basis` applies to height.

**Solution:** `mp-field` no longer sets a basis; only `.mp-field-row > .mp-field` gets `flex-basis: 180px`. Use `mp-field-row` for side-by-side fields.

**Files:** `ui/kit/src/main/scala/mpbuilder/ui/kit/theme/KitTheme.scala (+ the `*Theme` section of the owning UI library)`

---

### Media-query override of a `displayNone` rule has no effect (`Style.row`)

**Symptom:** The hamburger menu (`mp-mobile-only`) and DataTable mobile "Back" button never appeared on tablet/mobile.

**Cause:** In Kyo UI, `Style.row` / `Style.column` emit only `flex-direction`, not `display`. A media rule `Style.row…` cannot undo a base `Style.displayNone`.

**Solution:** Re-display explicitly: `Style.display(Display.flex).row…` in the media rule.

**Files:** `ui/kit/src/main/scala/mpbuilder/ui/kit/theme/KitTheme.scala (+ the `*Theme` section of the owning UI library)`

---

### Kyo effect silently never runs (`Unit < Async` method body discards an effect)

**Symptom:** State "disappears": a cart/order saved through an in-memory repository is not found
afterwards (`CartNotFound`), an OTP code is never delivered, while everything compiles.

**Cause:** A Kyo computation is a *value*. `def save(c: Cart): Unit < Async = ref.updateAndGet(_ + …)`
type-checks through Scala's value discarding: the `Map < Sync` computation is lifted as a pure value and
thrown away, so the update never executes.

**Solution:** Use the unit-returning `ref.update(f)` (`mpbuilder.shared.Effects`) or append `.unit`. The
build enables `-Wvalue-discard`, which reports these sites — treat that warning as an error in backend code.

**Files:** `build.mill`, `modules/shared/src/main/scala/mpbuilder/shared/Effects.scala`, `modules/*/02-o-memory/…/InMemory*.scala`

---

### `This method requires a ConcreteTag, but the type … has type parameters` (kyo-http `.error`, pre-ZIO)

**Symptom:** Registering a generic error envelope on a kyo-http route (`route.error[NotFound[E]](HttpStatus.NotFound)`) fails to compile.

**Cause:** kyo-http dispatches typed errors by `ConcreteTag`, which only supports non-generic types.

**Solution:** Declare concrete envelope case classes per BFF (`StorefrontRoutes.NotFound(message, error: StorefrontError)` …) and register one per status via the module's `apiErrors` extension.

**Files:** `modules/{storefront,backoffice}/02-i-http/…/*Routes.scala`

---

### `Method too large: …BackofficeRoutes.<init>` when compiling kyo-http routes (pre-ZIO)

**Symptom:** The backoffice route module type-checks but fails while emitting bytecode.

**Cause:** `bodyJson[T]` / `.error[…]` are inline; 69 routes in one `Seq(...)` expand into a single constructor larger than the JVM's 64 KB method limit.

**Solution:** Build routes in several methods (one per area) and concatenate them (`authRoutes ++ ordersRoutes ++ …`).

**Files:** `modules/backoffice/02-i-http/src/main/scala/mpbuilder/backoffice/http/BackofficeRoutes.scala`

---

### PostgreSQL tests: `Connect to 127.0.0.1:<port> failed … Connection refused` (Colima / Docker VM)

**Symptom:** The test PostgreSQL container starts and is healthy, but every connection to its mapped port is refused.

**Cause:** The Docker VM (seen with Colima/Lima) stopped forwarding newly published ports to the host — even `docker run -p 5432 postgres` is unreachable. Not a code problem.

**Solution:** Restart the VM (`colima restart`), or point the tests at a reachable server:
`TEST_DATABASE_URL=postgresql://user:pw@127.0.0.1:5432/postgres ./mill __.test` (role needs `CREATEDB`; each test creates and later drops its own database).

**Files:** `platform/src/test/scala/mpbuilder/platform/PostgresTestSupport.scala`

---

### Kyo `for` comprehension: `value flatMap is not a member of A | Nothing < Abort[E]`

**Symptom:** A generator like `x <- if cond then pure else Abort.fail(e)` (or a `match`) does not compile.

**Cause:** Without an expected type the branches infer a union of a pure value and a pending effect, which has no `map`/`flatMap`.

**Solution:** Ascribe the expression: `(if cond then pure else Abort.fail(e)): A < Abort[E]`, or bind it to a typed `val` first.

**Files:** any Kyo code (e.g. `apps/server/prod/src/main/scala/mpbuilder/app/AppConfig.scala`)

---

### Kyo UI `<select>` snaps back to its first option after a change

**Symptom:** Picking a value in a `select` updates state, but the dropdown immediately shows the first option again (e.g. the Backoffice Margin Simulator).

**Cause:** Kyo UI re-renders reactive regions as HTML strings. `select.value(x)` only emits a `value="x"` attribute on `<select>`, which browsers ignore; kyo-ui does not set the DOM `value` property afterwards.

**Solution:** Also mark the current option: `option.value(v).selected(v == current)(label)`. Every select in `ui-core`/`ui-admin-core` follows this pattern.

**Files:** `ui/backoffice/src/main/scala/mpbuilder/admin/views/PricingManagerView.scala`, `ui/configurator/src/main/scala/mpbuilder/ui/configurator/ConfiguratorView.scala`

---

### Kyo UI: `Found: List[kyo.UI.Ast.Div]  Required: Seq[kyo.UI.Ast.HtmlChildVal]` when splatting children

**Symptom:** `div(...)((head +: list)*)` or `div(...)((list :+ extra)*)` does not compile, while `div(...)(list.map(...)*)` does.

**Cause:** Prepending or appending widens the element type to something like `HtmlContent & Interactive` or `UI`. The element-to-child conversion only applies to a directly mapped list, so the widened `Seq` doesn't match the varargs type.

**Solution:** Pass the extra element as a separate child and wrap the list: `div(...)(head, UI.fragment(list*), extra)`.

**Files:** `ui/backoffice/src/main/scala/mpbuilder/admin/views/customers/CustomerProfileTab.scala`

---

### Backoffice freezes when a view runs a `\p{…}` regex (Scala.js targets ES2015)

**Symptom:** Clicking a button (e.g. Customers → *+ New Customer*) freezes the browser tab. JVM UI tests pass, because the same code works on the JVM.

**Cause:** The Scala.js bundles use the default `esVersion` (ES2015). Scala.js's `java.util.regex` only supports the ASCII POSIX `\p{…}` classes there. A Unicode class such as `\p{M}` (combining marks) throws a `PatternSyntaxException` ("Unicode character family … requires ES2018") at runtime. The old customer-ID slug ran `replaceAll("\\p{M}", "")` while the registration form was rendering.

**Solution:** Don't use Unicode-property regex (`\p{L}`, `\p{M}`, …) in cross-compiled UI or domain code. Write a small character loop instead. For example, strip diacritics with `java.text.Normalizer` (NFD) and drop the chars `\u0300`–`\u036f`, as `CustomerDrafts.slug` does. Lookbehind (`(?<=…)`) and named groups also need ES2018.

**Files:** `ui/backoffice/src/main/scala/mpbuilder/admin/views/customers/CustomerDrafts.scala`, `ui/backoffice/src/main/scala/mpbuilder/admin/views/customers/CustomerCreateForm.scala`

---

### PostgreSQL test suites fail with `Connection refused` on 127.0.0.1:<random port>

**Symptom:** All `postgres` cases in `02-o-db`, `platform` and `app` tests fail with `SqlConnectionConnectFailedException … Connection refused`, while the in-memory cases pass. A manually started `docker run -p 127.0.0.1:55432:5432 postgres` is unreachable too.

**Cause:** The local Docker VM does not forward newly published ports to the host (older containers may still be reachable). kyo-pod's container starts fine but the JVM cannot connect.

**Solution:** Restart Docker Desktop / the VM, or point the tests at a reachable PostgreSQL with a `CREATEDB` role: `TEST_DATABASE_URL=postgresql://user:pw@host:5432/postgres ./mill …`. Throwaway databases are created and dropped per run.

**Files:** `platform/src/test/scala/mpbuilder/platform/PostgresTestSupport.scala`

---

### Artwork upload silently rejected / "This file type is not accepted"

**Symptom:** A file that used to upload is now rejected, or a renamed file is refused.

**Cause:** Uploads are validated by content (`FileFormat.sniff`) against `allowedFormats` in `ArtworkStoragePolicy.default`; the file name and declared MIME type are ignored. External `https:` links are refused. The facade reports `ArtworkFailure(ArtworkError.FileRejected(<BlobError>))`.

**Solution:** Send the real bytes as a `data:` URL, add the format to `allowedFormats` if it should be accepted, or raise the tier's `maxFileBytes` (then rebuild). Tests should use realistic payloads (e.g. `%PDF-1.7…`).

**Files:** `modules/shared/src/main/scala/mpbuilder/shared/FileFormat.scala`, `modules/artwork/01-c-core/src/main/scala/mpbuilder/artwork/ArtworkApi.scala` (`ArtworkStoragePolicy.default`)

---

### Configurator draft resets right after opening the builder programmatically

**Symptom:** Something loaded into the configurator (e.g. a cart line opened with *Edit*) is replaced by the
category's first preset a moment later in the browser, while JVM UI tests pass.

**Cause:** `StorefrontState.navigate` writes `location.hash`; the browser's `hashchange` listener (`StorefrontBoot.followHash`)
calls `navigate` again (`syncHash = false`) with the same route, and entering `AppRoute.Builder` used to always run
`selectCategory` / `applyPreset`.

**Solution:** `navigate` only starts a fresh product when the builder route differs from the current one. Load
state into the configurator *after* `navigate`, and don't rely on re-navigating to the same builder route to reset it.

**Files:** `ui/storefront/src/main/scala/mpbuilder/ui/storefront/AppState.scala`, `ui/storefront/src/main/scala-js/mpbuilder/ui/storefront/StorefrontBoot.scala`


---

### Kyo UI: `Found: Seq[kyo.UI] @Repeated, Required: Seq[HtmlChildVal]` / `does not conform to upper bound HtmlContent`

**Symptom:** Compile errors when passing `children: UI*` into an element, or in a `signal.render { … }` whose
branches return different element types (e.g. `button` vs `UI.empty`).

**Cause:** Element apply takes `HtmlChildVal`s, not `UI` varargs, and `render` infers the least upper bound of the branches, which isn't an `HtmlContent`.

**Solution:** Wrap varargs as `UI.fragment(children*)`, and ascribe the branches as `: UI`.

**Files:** `ui/kit/src/main/scala/mpbuilder/ui/kit/components/LoadingIndicators.scala`, `ui/storefront/src/main/scala/mpbuilder/ui/storefront/ProductDetailView.scala`

---

### Upload parts take seconds per MiB on the server (zio-http `inStream[Byte]`)

**Symptom:** Multi-part uploads over HTTP are very slow (a 16 MiB file took ~37 s against `LocalFileBlobStorage`); a
thread dump shows a `zio-default-blocking` thread busy in `FiberRuntime.runLoop`.

**Cause:** zio-http's Endpoint API validates a streamed body element by element (`ZPipeline.mapZIO(validate)` in
`BodyCodec.Multiple`). For `inStream[Byte]` that is one effect per byte and one-byte chunks downstream, so a sink
writing per chunk makes one blocking write per byte.

**Solution:** Declare binary bodies as `.inStream[Chunk[Byte]](using octets, summon)` (`ApiServer.octets`: an
`application/octet-stream` codec whose decoder groups the body into its network chunks) and flatten them in
`ApiServer.consumingBody`. Never use `inStream[Byte]`.

**Files:** `modules/api-kernel/src/main/scala-jvm/mpbuilder/api/server/ApiServer.scala`, `modules/{storefront,backoffice}/02-i-http/…/*Routes.scala`

---

### A plain zio-http route answers `500` for a malformed path segment

**Symptom:** `GET /api/v1/admin/production-outputs/<id>/files/NoSuchRole` (or a design-asset download with an invalid
id) answers `500` with an empty body, and the server logs `Unhandled exception in request handler …
RuntimeException: unknown value 'NoSuchRole'`.

**Cause:** On `Endpoint` routes a failing path codec becomes a `400`; on plain `Routes(Method.GET / … -> handler …)`
zio-http turns it into a defect.

**Solution:** Plain routes capture path segments as `PathCodec.string(name)` and decode them in the handler with
`ApiServer.pathSegment(codec, raw)`, which answers `400`. Prefer `Endpoint` routes; plain routes are only for
streamed downloads with per-file headers.

**Files:** `modules/api-kernel/src/main/scala-jvm/mpbuilder/api/server/ApiServer.scala`, `modules/{storefront,backoffice}/02-i-http/…/*Routes.scala`

---

### CORS preflight answers 204 but without `Access-Control-Allow-Headers`

**Symptom:** Cross-origin requests with `Authorization` or `X-Order-Key` fail in the browser; the preflight returns
2xx with `Access-Control-Allow-Origin` but no allowed headers.

**Cause:** zio-http's `Middleware.cors` answers with the intersection of the requested and the configured headers,
compared case-sensitively. Browsers send `Access-Control-Request-Headers` lowercased (`content-type,authorization`).

**Solution:** `ApiHttpServer.cors` lists every allowed header in canonical and lowercase spelling.
`PlatformE2ESpec` checks the preflight with lowercase header names.

**Files:** `apps/server/core/src/main/scala/mpbuilder/app/http/ApiHttpServer.scala`

---

### A ZIO effect silently never runs (nested in `map`)

**Symptom:** A write, notification or check simply doesn't happen; no error, no warning.

**Cause:** `io.map(x => otherIO)` compiles to `ZIO[…, ZIO[…]]`: the inner effect is a returned value and never runs.

**Solution:** Use `flatMap` in ZIO code; in Laminar views, `.run` / `.runWith` require `UIO[Unit]`, so returning a
nested `ZIO` from an event handler fails to compile. To scan a module, write `-Vprint:typer` to `out/scalac-extra`
(every module's `scalacOptions` reads it through a `Task.Input`), compile, search the output for `ZIO[…, ZIO[`,
then delete the file. (Mill's `Task.env` can't be used for this: it reads the Mill daemon's environment, not the
shell's.)

**Files:** `build.mill` (`scalacExtra`), `ui/kit/src/main/scala/mpbuilder/ui/kit/reactive/UiRuntime.scala`

---

### Scala.js UI tests fail with `Cannot find module 'jsdom'` or `node: command not found`

**Symptom:** `./mill ui.<lib>.test` fails before running specs with a Node or `jsdom` resolution error.

**Cause:** UI specs run on Scala.js under Mill's `JsEnvConfig.JsDom`, which launches Node.js with
`NODE_PATH=<repo>/node_modules`.

**Solution:** Ensure Node.js (v24+) is on `PATH` and run `npm ci` at the repository root to populate `node_modules/jsdom`.

**Files:** `package.json`, `build.mill` (`UiJsModule.UiTests`)

---

### ZIO Test: `No tests were executed` for a new spec

**Symptom:** A `ZSpec` compiles, but `./mill <module>.test` runs none of its tests.

**Cause:** The ZIO Test sbt framework discovers only `object`s.

**Solution:** Declare specs as `object XSpec extends ZSpec`, never `class`.

**Files:** `modules/testkit/src/main/scala/mpbuilder/testkit/ZSpec.scala`

---

### zio-schema Schema: an enum with constructor parameters round-trips wrongly

**Symptom:** A Scala 3 enum whose cases are all singletons but which takes constructor parameters
(`enum OrderPriority(val rank: Int)`) encodes as an object (`{"Rush": {}}`) but fails to decode it (expects a string).
Since the jsoniter rewrite this only affects the OpenAPI description (`JsonSchemaContractSpec` reports it).

**Cause:** zio-schema-json's derived codec treats such enums inconsistently between encoder and decoder.

**Solution:** Give them an explicit `SchemaSupport.enumByName("OrderPriority", OrderPriority.values)` schema and the
matching `JsonSupport.enumByName` codec (plain case-name strings). Related: in recursive error ADTs carrying a
`NonEmptyChunk[Self]`, declare the Schema's `NonEmptyChunk` given *before* the enum's own given, or derivation fails
with a forward-reference error (the jsoniter side handles it with the by-name `nonEmptyChunkCodec`).

**Files:** `modules/json/src/main/scala-jvm/mpbuilder/json/schema/SchemaSupport.scala`, `modules/json/src/main/scala/mpbuilder/json/JsonSupport.scala`

---

### jsoniter: a nested enum is written as `{"White":{}}` instead of `"White"` (or the other way round)

**Symptom:** `JsonSchemaContractSpec` reports different JSON for an enum inside another type, or a client fails to
decode it.

**Cause:** jsoniter derives a nested type that has no `given` inline, with the *enclosing* type's configuration.
`JsonSupport.derived` picks the configuration per type (all-object enums → strings, other sums → wrapped), so the
nested enum inherits the wrong one.

**Solution:** Give every enum / sealed trait its own `given JsonValueCodec[X] = derived` in its context's `*Codecs`
(nested ones too, e.g. `FinishSnapshot.Side`, named explicitly to avoid export clashes).

**Files:** `modules/json/src/main/scala/mpbuilder/json/*Codecs.scala`

---

### jsoniter: `constructor NonEmptyChunk cannot be accessed` / a codec ignores a `given` in `JsonSupport`

**Symptom:** `JsonCodecMaker.make` fails on a `NonEmptyChunk` field, or derives its own codec for a type whose
codec is a `given` in `JsonSupport`.

**Cause:** `import JsonSupport.*` does not import givens (Scala 3), so the macro never sees `nonEmptyChunkCodec`.

**Solution:** `import mpbuilder.json.JsonSupport.{*, given}` (or `DomainCodecs.given`, which exports them).

---

### An endpoint body silently uses zio-http's own JSON instead of jsoniter

**Symptom:** `EndpointCodecsSpec` lists an endpoint; nothing else fails (both codecs write the same JSON).

**Cause:** zio-http resolves a body codec from the `Schema` (`HttpContentCodec.fromSchema`, implicit scope) whenever
the lexical `ApiServer.jsonContent` given can't be used — the route file lacks `import ApiServer.given`, or there is
no `JsonValueCodec` for the body type (e.g. a new `List[X]` output).

**Solution:** Import `mpbuilder.api.server.ApiServer.given` in the route module and add the codec to `*ApiCodecs`
(`given xList: JsonValueCodec[List[X]] = derived`).

**Files:** `modules/api-kernel/src/main/scala-jvm/mpbuilder/api/server/ApiServer.scala`, `apps/server/core/src/test/scala/mpbuilder/app/EndpointCodecsSpec.scala`

---

### Magnum: a regex in SQL matches the wrong thing (`'\s+'`)

**Symptom:** A PostgreSQL regex like `regexp_replace(col, '\s+', ' ')` written inside `sql"…"` behaves as if the
backslash were missing.

**Cause:** Magnum's `sql` interpolator processes escape sequences like a standard `s""` string.

**Solution:** Double the backslash in Scala source (`'\\s+'`).

**Files:** `modules/*/02-o-db/…`

---

### Testcontainers: `Could not find a valid Docker environment` (colima)

**Symptom:** PostgreSQL-backed test suites fail at start-up although `docker ps` works in the shell.

**Cause:** colima (and other non-default Docker contexts) expose the socket somewhere other than
`/var/run/docker.sock`; the forked test JVM doesn't know the active Docker context.

**Solution:** `build.mill`'s `dockerTestEnv` reads the active context's endpoint (`docker context inspect`) and passes
it to backend test JVMs as `DOCKER_HOST` (+ `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE` for Ryuk). An explicit
`DOCKER_HOST` or `TEST_DATABASE_URL` takes precedence.

**Files:** `build.mill`, `platform/src/test/scala/mpbuilder/platform/PostgresTestSupport.scala`
