# Kyo UI (`kyo-ui`)

| | |
|---|---|
| **Branch** | [`kyo-ui`](https://github.com/david-lebl/product-builder/tree/kyo-ui), created from `develop` @ `964c4376` (2026-12-10) |
| **Status** | **The UI on `develop`**: the reference every UI alternative is compared with |
| **History** | Rewritten from Laminar onto Kyo UI in [#157](https://github.com/david-lebl/product-builder/pull/157) (storefront, calculator, backoffice; merged 2026-11-25) and [#168](https://github.com/david-lebl/product-builder/pull/168) (Design Studio) |
| **Library findings** | [analysis/kyo-ecosystem-findings.md](../../analysis/kyo-ecosystem-findings.md): kyo-ui / kyo-i18n entries #21, #23–#28 |

## Stack

| Concern | Kyo UI |
|---|---|
| Rendering | `kyo.UI` element AST; reactive regions are rendered to HTML and morphed into the DOM (`DomBackend`) |
| State | Kyo `SignalRef` / `Signal`, the same effect system as the facades: no bridge |
| Events | Kyo effects; every handler of a page runs on one drain fiber, in order |
| Loads | `mpbuilder.ui.kit.task.Loaders` over Kyo structured concurrency (one `Scope` per key value) |
| Styling | typed `kyo.Style` / `Stylesheet` per library |
| i18n | `kyo-i18n` (Fluent subset, `I18n.let` handle, `t(key)` as a Kyo `Signal`) |
| Modules | `ui.<lib>.jvm` / `ui.<lib>.js`: every UI library cross-compiles |
| Tests | kyo-test on the **JVM** (`ui.<lib>.jvm.test`): views rendered to HTML strings, state driven through Kyo effects |

## Strengths

- **One effect system from the UI to the database.** Views, state and facades are all Kyo; no interop layer and no
  second reactive model.
- **UI tests on the JVM.** They need no Node or jsdom, compile with the backend and share its test framework.
- **Typed styles.** CSS properties and values are checked by the compiler.
- **No extra toolchain for tests**: no Node or jsdom, and warm test runs are slightly faster (8.3 s vs 9.5 s for the
  six suites; [comparison.md](comparison.md)).

## Weaknesses

- **One event queue per page** ([findings #23](../../analysis/kyo-ecosystem-findings.md)): a handler that awaits I/O
  freezes the UI, so handlers must never await loads.
- **HTML re-rendering**: regions are re-rendered as HTML and morphed, so DOM properties need care (`<select>`
  snapping back, #24) and focus/caret preservation lives in the library.
- **JVM tests miss Scala.js-only failures** (#28), such as ES2015 regex limits.
- **Larger bundles and slower clean builds**: every bundle is 19–32 % larger gzipped than with Laminar (5.70 → 7.29 MB
  for all six), and the UI libraries compile twice (JVM + JS): 104–278 s vs 60–64 s from clean
  ([comparison.md](comparison.md)).
- **Pre-1.0 and young**: typing friction around children (#26), missing CSS features (#21, #25), a private Fluent
  parser (#27), and few users to learn from.

## Keeping this alternative alive

While `develop` is on Kyo UI, `kyo-ui` is a frozen snapshot; `develop` itself is the maintained Kyo UI. If `develop`
moves to another UI stack, bring `kyo-ui` up to date with the last Kyo UI `develop` commit first, so the snapshot keeps
every feature built until then. Then update the tables in [README.md](README.md) and
[../README.md](../README.md).
