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

### Facade-generated IDs collide after a server restart

**Symptom:** With PostgreSQL storage, the first order after a restart fails with a unique violation or overwrites `ord-1`.

**Cause:** `StorefrontFacade` used to number orders, lines and artwork from an in-memory counter that restarted at 0.

**Solution:** Facades take an `IdSequence` port: `IdSequence.inMemoryLayer()` in the static demo, `PostgresIdSequence.layer` (`platform.id_sequence`, starting at 10000) in persistent mode.

**Files:** `modules/shared/src/main/scala/mpbuilder/shared/BlobStorage.scala` (`IdSequence`), `platform/src/main/scala/mpbuilder/platform/db/PostgresIdSequence.scala`

---

### Frontend on another origin can't load data from the API (CORS preflight 405)

**Symptom:** The SPA served from e.g. `http://localhost:3000` with `window.__API_BASE_URL__ = "http://localhost:8080"` renders the catalog, but quotes, cart, login and all admin calls fail. Chrome reports *"Response to preflight request doesn't pass access control check: It does not have HTTP ok status"*, and `OPTIONS` requests return **405**.

**Cause:** Browsers send an `OPTIONS` preflight before every cross-origin JSON `POST`/`PUT`/`DELETE` and every request with an `Authorization` header. Plain `GET`s (catalog, showcases) skip the preflight, and JVM E2E clients do not send preflights either, so missing preflight handling only surfaces in the browser.

**Solution:** CORS is handled by kyo-http's server-wide CORS policy (`ApiHttpServer.serverConfig`), which answers preflights for every endpoint with 204. `PlatformE2ESpec` asserts a 2xx preflight for storefront and admin endpoints. If you change CORS handling, verify with:

```bash
curl -i -X OPTIONS localhost:8080/api/v1/storefront/builder/quote \
  -H "Origin: http://localhost:3000" -H "Access-Control-Request-Method: POST" \
  -H "Access-Control-Request-Headers: content-type,authorization"
```

**Files:** `apps/server/prod/src/main/scala/mpbuilder/app/http/HttpServer.scala`, `apps/server/prod/src/test/scala/mpbuilder/app/PlatformE2ESpec.scala`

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

### `This method requires a ConcreteTag, but the type … has type parameters` (kyo-http `.error`)

**Symptom:** Registering a generic error envelope on a kyo-http route (`route.error[NotFound[E]](HttpStatus.NotFound)`) fails to compile.

**Cause:** kyo-http dispatches typed errors by `ConcreteTag`, which only supports non-generic types.

**Solution:** Declare concrete envelope case classes per BFF (`StorefrontRoutes.NotFound(message, error: StorefrontError)` …) and register one per status via the module's `apiErrors` extension.

**Files:** `modules/{storefront,backoffice}/02-i-http/…/*Routes.scala`

---

### `Method too large: …BackofficeRoutes.<init>` when compiling kyo-http routes

**Symptom:** The backoffice route module type-checks but fails while emitting bytecode.

**Cause:** `bodyJson[T]` / `.error[…]` are inline; 69 routes in one `Seq(...)` expand into a single constructor larger than the JVM's 64 KB method limit.

**Solution:** Build routes in several methods (one per area) and concatenate them (`authRoutes ++ ordersRoutes ++ …`).

**Files:** `modules/backoffice/02-i-http/src/main/scala/mpbuilder/backoffice/http/BackofficeRoutes.scala`

---

### PostgreSQL tests: `Connect to 127.0.0.1:<port> failed … Connection refused` (Colima / Docker VM)

**Symptom:** The kyo-pod container starts and is healthy, but every connection to its mapped port is refused.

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

**Solution:** Also mark the current option: `option.value(v).selected(v == current)(label)`. Every select in `ui/configurator` and `ui/backoffice` follows this pattern.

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

### Kyo UI: a `value(SignalRef)` input drops characters under fast (automated) typing

**Symptom:** Typing quickly into a text input bound with `.value(ref)` loses characters in the middle. For example, browser automation typing "0123456789" into the catalog search leaves "019", and "I want nice shiny business cards" becomes "I want nice shinycards". Typing at human speed and pasting both work.

**Cause:** Kyo UI 1.0.0-RC7's two-way binding writes the ref's value back into the DOM. When the drain fiber lags behind the keystrokes, it writes back an older value over text typed since then (a `MutationObserver` shows `value="abcd"` written while the field already held `abcdefghijklmn`). The same thing happens to the existing catalog search, so this is not specific to one component.

**Solution / workarounds:** Type in short bursts in browser automation. In components, keep extra per-keystroke work off the input: submit with a `form.onSubmit` (Enter) rather than `onKeyDown`, and don't re-render the input on unrelated signals (bind `disabled(signal)` on the button instead). Report upstream if it shows up with human typing.

**Files:** `ui/storefront/src/main/scala/mpbuilder/ui/storefront/assistant/AssistantPanel.scala`, `ui/storefront/src/main/scala/mpbuilder/ui/storefront/CatalogView.scala`
