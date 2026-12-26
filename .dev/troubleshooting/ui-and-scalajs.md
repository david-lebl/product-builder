# Troubleshooting: Laminar UI & Scala.js

Back to [Troubleshooting Index](README.md).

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

**Files:** `ui/kit/src/main/scala/mpbuilder/ui/kit/theme/KitTheme.scala`

---

### Backoffice freezes when a view runs a `\p{…}` regex (Scala.js targets ES2015)

**Symptom:** Clicking a button (e.g. Customers → *+ New Customer*) freezes the browser tab. JVM tests pass, because the same code works on the JVM.

**Cause:** The Scala.js bundles use the default `esVersion` (ES2015). Scala.js's `java.util.regex` only supports ASCII POSIX `\p{…}` classes there. A Unicode class such as `\p{M}` (combining marks) throws `PatternSyntaxException` ("Unicode character family … requires ES2018") at runtime.

**Solution:** Never use Unicode-property regex (`\p{L}`, `\p{M}`, …) in cross-compiled UI or domain code. Write a small character loop instead (e.g. `java.text.Normalizer` NFD + drop `\u0300`–`\u036f`). Lookbehind (`(?<=…)`) and named groups also need ES2018.

**Files:** `ui/backoffice/src/main/scala/mpbuilder/admin/views/customers/CustomerDrafts.scala`, `ui/backoffice/src/main/scala/mpbuilder/admin/views/customers/CustomerCreateForm.scala`

---

### Configurator draft resets right after opening the builder programmatically

**Symptom:** Something loaded into the configurator (e.g. a cart line opened with *Edit*) is replaced by the category's first preset a moment later in the browser.

**Cause:** `StorefrontState.navigate` writes `location.hash`; the browser's `hashchange` listener (`StorefrontBoot.followHash`) calls `navigate` again (`syncHash = false`) with the same route, and entering `AppRoute.Builder` used to always run `selectCategory` / `applyPreset`.

**Solution:** `navigate` only starts a fresh product when the builder route differs from the current one. Load state into the configurator *after* `navigate`, and don't rely on re-navigating to the same builder route to reset it.

**Files:** `ui/storefront/src/main/scala/mpbuilder/ui/storefront/AppState.scala`, `ui/storefront/src/main/scala-js/mpbuilder/ui/storefront/StorefrontBoot.scala`
