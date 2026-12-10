# Laminar UI (`laminar-ui`)

| | |
|---|---|
| **Branch** | [`laminar-ui`](https://github.com/david-lebl/product-builder/tree/laminar-ui) @ `1335591e`, based on `develop` @ `6024fb4a` |
| **Status** | Alternative: complete, all tests green, not merged |
| **Pull request** | [#310](https://github.com/david-lebl/product-builder/pull/310) (Kyo UI → Laminar) |
| **Changelog** (on the branch) | `docs/changelog/2026-12-10-frontend-to-laminar.md` |
| **Library findings** | [analysis/laminar-ecosystem-findings.md](../../analysis/laminar-ecosystem-findings.md) (9 entries) |

## What it is

The whole frontend on **Laminar 17.2.1** (Airstream) instead of kyo-ui / kyo-i18n:
- all eight UI libraries (`ui/kit`, `shared`, `configurator`, `storefront`, `calculator`, `backoffice`, `studio`,
  `browser`), including the Design Studio canvas;
- the six web bundles (`apps/web/*`), whose entrypoints barely changed;
- every UI test, ported to Scala.js on Node + jsdom.

Domain, BFF contracts, HTTP API, backend, URLs, routes, CSS output and EN/CS copy are the same as on `develop`;
`./mill verifyDeps` passes with the same rules. The facades are still Kyo (`A < Async`), called from Airstream state
through a small bridge in the kit (`state.Ref`, `task.Run`, `task.Loaders`, `dsl.Runner`; about 590 lines).

| Concern | Kyo UI (`develop`) | `laminar-ui` |
|---|---|---|
| Rendering | `kyo.UI` AST; regions rendered to HTML and morphed into the DOM | Laminar elements; only the nodes a signal feeds are patched |
| State | Kyo `SignalRef` / `Signal` | Airstream `Var` / `Signal`; kit `Ref` = a `Var` with a Kyo-side `get` / `set` / `update` |
| Events | Kyo effects, one drain fiber per page, in order | Synchronous Laminar handlers; `onClick.run`: a `Sync` effect runs inside the event, an `Async` one is forked |
| Loads | `Loaders` over Kyo `Scope`s | `Loaders` over Airstream subscriptions + Kyo fibers and `Scope`s (same API, same rule) |
| Reactive regions | `signal.render` | `signal.render` = `onMountInsert` + `child <--`, keeping focus / caret / scroll (`Preserve`) |
| Styling | typed `kyo.Style` / `Stylesheet` | CSS strings per library (`KitTheme.css`, `SharedTheme.css`, …), same CSS output |
| i18n | kyo-i18n | the kit's own Fluent subset (`AppI18n`, 84 lines), same bundles and `‹key›` miss marker |
| Modules | `ui.<lib>.jvm` / `.js` | `ui.<lib>` (Scala.js only) + new cross-compiled `ui/ports` for what `ui/http-client` shares |
| Tests | kyo-test on the JVM | kyo-test on Scala.js, Node 22 + jsdom 26 (`npm ci`); `HtmlSnapshot` + real DOM events |

## What was achieved

- **Same behaviour, all green:** kit 14, storefront 42, backoffice 27, calculator 2, studio 12 and e2e 4 tests pass
  (101 test cases: the 96 of `develop`, ported, plus five `RenderSpec` cases), plus `ui.http-client.jvm.test`, `verifyDeps`, scalafmt, `__.compile`, and all six bundles
  linking with `fastLinkJS` and `fullLinkJS`. The demo bundle ran headless in jsdom (catalog, product detail,
  builder, account, admin sign-in, add to cart) without errors. Not yet done: a visual check in a real browser.
- **Smaller bundles:** every bundle is 19–32 % smaller gzipped (all six: 7.29 → 5.70 MB gzip, 4.94 → 3.88 MB
  brotli); the demo shrinks from 1.64 to 1.28 MB gzip ([comparison.md](comparison.md)).
- **No frozen UI by construction:** events are handled one by one and synchronously; a slow handler cannot hold up
  the next click ([Kyo findings #23](../../analysis/kyo-ecosystem-findings.md)).
- **Tests run the shipped runtime:** the UI suites execute the linked Scala.js code with the bundles' `esVersion`,
  so Scala.js-only failures (ES2015 regex limits, [Kyo findings #28](../../analysis/kyo-ecosystem-findings.md)) show
  up in CI, and stop-propagation is tested with a real DOM click instead of a marker attribute.
- **Plain CSS:** every CSS feature is available (`dvh`, inset shadows, fallbacks, `max-height: none`), so the kyo-ui
  style gaps ([#21](../../analysis/kyo-ecosystem-findings.md), #25) are gone.
- **Bugs found on the way and fixed on the branch:**
  - Regions empty on every second mount ([Laminar findings #1](../../analysis/laminar-ecosystem-findings.md)); fixed
    in the kit's `render`, with the `RenderSpec` regression tests.
  - A double `Subscription.kill()` at page teardown (Laminar findings #2).
  - Two quote-dependent storefront assertions that read the quote before the background load finished (one is
    also fixed on `develop` by #308).

## Benefits

- **A mature, widely used UI library** (Laminar 17, stable API, documentation, community answers), rather than a
  pre-1.0 one with few users.
- **Precise DOM updates**: focus, caret, scroll position and `<select>` values survive updates without special
  handling ([Kyo findings #24](../../analysis/kyo-ecosystem-findings.md) cannot occur).
- **Smaller downloads** for every bundle (see above), and faster builds: clean UI compile 60–64 s instead of
  104–278 s, all six `fullLinkJS` links 115 s instead of 151 s.
- **UI libraries compile once** (Scala.js only) instead of twice (JVM + JS).
- **Upstream feedback** on Laminar, Airstream and the Scala.js test tooling
  ([findings](../../analysis/laminar-ecosystem-findings.md)).

## Costs and risks

- **Two reactive models**: UI state in Airstream, effects in Kyo, joined by the kit bridge. Mixing them has rules
  (`Sync` vs `Async` handlers, `Var` transactions, owners vs `Scope`s; findings #2–#4, #6).
- **Node is a build prerequisite**: Node 22+ and `npm ci` for the UI tests, locally and in CI
  (`actions/setup-node`).
- **UI tests need Node and can't run on the JVM**: warm runs are slightly slower (9.5 s vs 8.3 s for the six suites,
  Node + jsdom start per suite), although after a clean build they are faster (21–22 s vs 88–120 s;
  [comparison.md](comparison.md)).
- **Untyped CSS**: style strings are not checked by the compiler; a typo is a silently ignored rule.
- **A lifecycle footgun to respect**: never a bare `child <--` over shared elements; always `signal.render`
  (Laminar findings #1).
- **Slightly more code**: about +2 % in `ui/` (bridge, ports, CSS strings).

## Differences visible from outside

- None intended for shoppers or staff: same pages, copy, CSS, routes and API calls. The demo footer note says
  "Laminar" instead of "Kyo UI" (EN & CS).
- Markup details differ: no `data-kyo-*` attributes, regions are `display: contents` wrappers.
- For developers: Mill module names (`ui.kit`, not `ui.kit.jvm` / `.js`), the new `ui/ports` module, theme objects
  expose CSS strings, `AppI18n.t` is an Airstream `Signal[String]`, and `I18n.let` is gone.

## Keeping this alternative alive

`laminar-ui` is a snapshot based on `develop` @ `6024fb4a`. To refresh it, merge `develop` into it and port the new
UI code. Domain and backend changes merge cleanly; view code needs translating from Kyo UI to Laminar following the
branch's `CLAUDE.md` (*UI layering & DOM access*, *Event handlers never await network I/O*) and `docs/ui-guide.md`.
State classes mostly keep their shape (`Ref` keeps the Kyo-side API). Re-run [the comparison](comparison.md) after a
refresh that touches the kit or adds dependencies.
