# Troubleshooting: Kyo UI & Scala.js

Back to [Troubleshooting Index](README.md).

---

### Every click freezes for seconds after opening a product page (real backend only)

**Symptom:** Against the HTTP backend (`HttpStorefrontFacade`), opening a product detail page makes the whole UI unresponsive: further clicks (navigation, menu, cart) only take effect seconds later, all at once. The in-memory demo feels fine and JVM UI tests pass.

**Cause:** Kyo UI's DOM backend (kyo-ui 1.0.0-RC7, `kyo/internal/DomBackend.scala`) runs **every** event handler (`onClick`, `onInput`, …) on ONE single-consumer drain fiber, sequentially, to preserve event ordering. A handler that awaits network I/O blocks every later event until it returns. `navigate` used to await all preset quotes and then all price matrices one by one.

**Solution:** Event handlers only set signals (route, currency, preset selection, draft, …); loads are derived from them with `mpbuilder.ui.kit.task.Loaders`, a thin layer over Kyo's structured concurrency: `latest(key)(load)` / `observe(key)(setup)` run `Signal.observe` on a scoped `Fiber.init`, so every key value gets its own `Scope`, which Kyo closes — interrupting that value's loads and waiting for them — before the next value starts. Superseded loads therefore never publish, and everything stops with the `Scope` that started it (`StorefrontState.init` and `ConfiguratorController.init` require one: `KyoApp`'s run, the calculator widget's `Scope.run`, a kyo-test leaf). Publish each result as it arrives. Tests await the loads with `state.settled` / `configurator.settled` instead of sleeping.

**Files:** `ui/kit/src/main/scala/mpbuilder/ui/kit/task/Loaders.scala`, `ui/storefront/src/main/scala/mpbuilder/ui/storefront/AppState.scala`, `ui/configurator/src/main/scala/mpbuilder/ui/configurator/ConfiguratorState.scala`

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

### Large blank gaps under form inputs (`mp-field` in a column)

**Symptom:** ~180px of empty space below inputs in the staff login card, the configurator category select, etc.

**Cause:** `mp-field` set `flex-grow: 1; flex-basis: 180px` for wrapping field rows. Inside a *column* flex container, `flex-basis` applies to height.

**Solution:** `mp-field` no longer sets a basis; only `.mp-field-row > .mp-field` gets `flex-basis: 180px`. Use `mp-field-row` for side-by-side fields.

**Files:** `ui/kit/src/main/scala/mpbuilder/ui/kit/theme/KitTheme.scala` (+ the `*Theme` section of the owning UI library)

---

### Media-query override of a `displayNone` rule has no effect (`Style.row`)

**Symptom:** The hamburger menu (`mp-mobile-only`) and DataTable mobile "Back" button never appeared on tablet/mobile.

**Cause:** In Kyo UI, `Style.row` / `Style.column` emit only `flex-direction`, not `display`. A media rule `Style.row…` cannot undo a base `Style.displayNone`.

**Solution:** Re-display explicitly: `Style.display(Display.flex).row…` in the media rule.

**Files:** `ui/kit/src/main/scala/mpbuilder/ui/kit/theme/KitTheme.scala` (+ the `*Theme` section of the owning UI library)

---

### Kyo UI `<select>` snaps back to its first option after a change

**Symptom:** Picking a value in a `select` updates state, but the dropdown immediately shows the first option again (e.g. the Backoffice Margin Simulator).

**Cause:** Kyo UI re-renders reactive regions as HTML strings. `select.value(x)` only emits a `value="x"` attribute on `<select>`, which browsers ignore; kyo-ui does not set the DOM `value` property afterwards.

**Solution:** Also mark the current option: `option.value(v).selected(v == current)(label)`. Every select in `ui/configurator` and `ui/backoffice` follows this pattern.

**Files:** `ui/backoffice/src/main/scala/mpbuilder/admin/views/PricingManagerView.scala`, `ui/configurator/src/main/scala/mpbuilder/ui/configurator/ConfiguratorView.scala`

---

### Kyo UI: `HtmlChildVal` / `HtmlContent` compile errors when splatting or branching

**Symptom:**
- `div(...)((head +: list)*)` or `div(...)((list :+ extra)*)` fails with `Found: List[kyo.UI.Ast.Div] Required: Seq[kyo.UI.Ast.HtmlChildVal]`.
- Passing `children: UI*` fails with `Found: Seq[kyo.UI] @Repeated, Required: Seq[HtmlChildVal]`.
- Heterogeneous `signal.render { … }` branches (e.g. `button` vs `UI.empty`) fail with `does not conform to upper bound HtmlContent`.

**Cause:** Prepending/appending or branching widens the element type past the direct conversion to `HtmlChildVal` / `HtmlContent`.

**Solution:** Pass extra elements as separate children and wrap lists/varargs with `UI.fragment(list*)` / `UI.fragment(children*)`; ascribe heterogeneous `signal.render` branches as `: UI`.

**Files:** `ui/backoffice/src/main/scala/mpbuilder/admin/views/customers/CustomerProfileTab.scala`, `ui/kit/src/main/scala/mpbuilder/ui/kit/components/LoadingIndicators.scala`, `ui/storefront/src/main/scala/mpbuilder/ui/storefront/ProductDetailView.scala`

---

### Backoffice freezes when a view runs a `\p{…}` regex (Scala.js targets ES2015)

**Symptom:** Clicking a button (e.g. Customers → *+ New Customer*) freezes the browser tab. JVM UI tests pass, because the same code works on the JVM.

**Cause:** The Scala.js bundles use the default `esVersion` (ES2015). Scala.js's `java.util.regex` only supports the ASCII POSIX `\p{…}` classes there. A Unicode class such as `\p{M}` (combining marks) throws a `PatternSyntaxException` ("Unicode character family … requires ES2018") at runtime. The old customer-ID slug ran `replaceAll("\\p{M}", "")` while the registration form was rendering.

**Solution:** Don't use Unicode-property regex (`\p{L}`, `\p{M}`, …) in cross-compiled UI or domain code. Write a small character loop instead. For example, strip diacritics with `java.text.Normalizer` (NFD) and drop the chars `\u0300`–`\u036f`, as `CustomerDrafts.slug` does. Lookbehind (`(?<=…)`) and named groups also need ES2018.

**Files:** `ui/backoffice/src/main/scala/mpbuilder/admin/views/customers/CustomerDrafts.scala`, `ui/backoffice/src/main/scala/mpbuilder/admin/views/customers/CustomerCreateForm.scala`

---

### Configurator draft resets right after opening the builder programmatically

**Symptom:** Something loaded into the configurator (e.g. a cart line opened with *Edit*) is replaced by the category's first preset a moment later in the browser, while JVM UI tests pass.

**Cause:** `StorefrontState.navigate` writes `location.hash`; the browser's `hashchange` listener (`StorefrontBoot.followHash`) calls `navigate` again (`syncHash = false`) with the same route, and entering `AppRoute.Builder` used to always run `selectCategory` / `applyPreset`.

**Solution:** `navigate` only starts a fresh product when the builder route differs from the current one. Load state into the configurator *after* `navigate`, and don't rely on re-navigating to the same builder route to reset it.

**Files:** `ui/storefront/src/main/scala/mpbuilder/ui/storefront/AppState.scala`, `ui/storefront/src/main/scala-js/mpbuilder/ui/storefront/StorefrontBoot.scala`

---

### Kyo UI: a `value(SignalRef)` input drops characters under fast (automated) typing

**Symptom:** Typing quickly into a text input bound with `.value(ref)` loses characters in the middle. For example, browser automation typing "0123456789" into the catalog search leaves "019", and "I want nice shiny business cards" becomes "I want nice shinycards". Typing at human speed and pasting both work.

**Cause:** Kyo UI 1.0.0-RC7's two-way binding writes the ref's value back into the DOM. When the drain fiber lags behind the keystrokes, it writes back an older value over text typed since then (a `MutationObserver` shows `value="abcd"` written while the field already held `abcdefghijklmn`). The same thing happens to the existing catalog search, so this is not specific to one component.

**Solution / workarounds:** Type in short bursts in browser automation. In components, keep extra per-keystroke work off the input: submit with a `form.onSubmit` (Enter) rather than `onKeyDown`, and don't re-render the input on unrelated signals (bind `disabled(signal)` on the button instead). Report upstream if it shows up with human typing.

**Files:** `ui/storefront/src/main/scala/mpbuilder/ui/storefront/assistant/AssistantPanel.scala`, `ui/storefront/src/main/scala/mpbuilder/ui/storefront/CatalogView.scala`
