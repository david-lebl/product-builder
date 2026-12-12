# Laminar Ecosystem Findings — Bugs, Gaps & Upstream Suggestions

> Gathered while porting the whole frontend (8 UI libraries, ~35 k lines, 6 web bundles, the Design Studio canvas)
> from Kyo UI to Laminar — first over the Kyo backend ([`laminar-ui`](../archive/laminar-on-kyo.md), PR #310), and
> then native on both [**ZIO + Laminar**](../zio.md) (PR #322) and [**cats-effect + Laminar**](../cats.md) (PR #319).
> Counterpart of the Kyo UI entries in [kyo-ecosystem-findings.md](kyo-ecosystem-findings.md) (#21, #23–#28). Purpose:
> material for upstream issues and PRs to [raquo/Laminar](https://github.com/raquo/Laminar) /
> [raquo/Airstream](https://github.com/raquo/Airstream) and the Scala.js test tooling.

**Environment:** Laminar 17.2.1 (Airstream 17.2.1), `scalajs-dom` 2.8.0/2.8.1, Scala 3.9.0, Scala.js 1.22.0/1.23.0
(ES2015 target), Mill 1.1.3, `scalajs-env-jsdom-nodejs` 1.1.1, jsdom 26.1.0, Node 22/24, macOS arm64 — tested with
Kyo 1.0.0-RC7 (`laminar-ui`), ZIO 2.1.27 (`zio`), and cats-effect 3.7.1 (`cats`).

Tags as in the other findings documents: **Bug** (wrong behaviour), **Footgun** (correct by the rules but easy to
get silently wrong), **Gap** (missing capability we worked around), **DX** (friction). "Verified" means reproduced in
isolation, caught by a failing test, or read in the library sources.

## Summary

| # | Library | Kind | Finding | Impact |
|---|---|---|---|---|
| 1 | Laminar | **Bug?** / **Footgun** | A `child <--` region that a parent region re-wraps when it is mounted again comes up **empty**, with no error | High |
| 2 | Airstream | **Footgun** | `Subscription.kill()` throws when the owner already killed the subscription | Medium |
| 3 | Airstream | **Gap / DX** | Derived signals (`map`, `combineWith`) have no public `now()`; imperative code must observe them to read them | Medium |
| 4 | Airstream | **Footgun** | A `Var.set` inside an observer runs in a later transaction, so `now()` right after it still returns the old value | Low |
| 5 | Laminar | **DX** | `L.*` exports hundreds of short names that clash with domain identifiers, `kyo.*`, and `scala.concurrent.duration.span` | Low |
| 6 | Effect runtimes ↔ Laminar | **Footgun** | Forking an async effect (Kyo / ZIO / cats-effect) from a Laminar handler runs after the event, so controlled inputs lag and lose the caret | Medium |
| 7 | scalajs-env-jsdom-nodejs | **Gap** | The window is created with `resources: "usable"` and no option; jsdom fetches every `<img>` / `<iframe>` and a failed fetch aborts the run | Medium |
| 8 | jsdom | **Gap** | No `URL.createObjectURL`: boot code that creates blob URLs crashes under jsdom | Low |
| 9 | Mill | **DX** | Scala.js tests look up `node` in the Mill daemon's environment, not the invoking shell's | Low |

What worked well is listed at the end.

---

## 1. Laminar: a re-wrapped `child <--` region is empty on the next mount — **Bug? / Footgun** (verified in isolation)

The kit first built reactive regions as a plain inserter, `child <-- signal.map(f)`, and pages were values
(a `Modifier[HtmlElement]` built once and reused). When a parent region re-renders on mount (here: the route
region, a `combineWith` that re-emits when it restarts), it wraps the *same* child modifier in a fresh element.
Pure Laminar reproduction (run on Node + jsdom; `render(container, app)`, read `innerHTML`, `unmount()`, three times):

```scala
val x     = Var("x")
val page  = child <-- x.signal.map(v => span(s"page=$v"))   // one region, reused by the parent below
val route = Var("account").signal.combineWith(Var(0).signal)
val app   = div(child <-- route.map(_ => div(page)))         // re-wrapped on every (re)mount

// mount 1: <div><!----><div><!----><span>page=x</span></div></div>
// mount 2: <div><!----><div><!----></div></div>             ← region empty, nothing logged
// mount 3: <div><!----><div><!----><span>page=x</span></div></div>
```

Every second mount showed empty regions (`<div class="mp-contents"><!----></div>`): the catalog after navigating
back to it, the account page after a language switch while unmounted. Four storefront tests failed with it, and it
cost the most debugging time of the port: nothing is logged, and the first mount always works.

**Workaround:** build regions with `onMountInsert`, so every mount gets a fresh inserter and fresh elements
(`ui/kit/…/dsl/Dsl.scala`, `render`):

```scala
def render(f: A => UI): UI =
  onMountInsert[HtmlElement](_ => child <-- signal.map(a => contents(f(a))))
```

The kit's `RenderSpec` (5 cases) fails without it.
**Suggestion:** confirm whether an inserter that is bound to a new parent while its previous parent is being
replaced should keep its child; if this is by design, say in the docs that an inserter modifier must not be shared
between elements, and that `onMountInsert` is the way to reuse a region.

## 2. Airstream: killing a subscription twice throws — **Footgun** (verified in isolation and in source)

`Subscription.kill()` throws `Exception("Can not kill Subscription: it was already killed.")`
(`ownership/Subscription.scala`). The kit's `Loaders` tie each Airstream subscription to a Kyo `Scope` as well
(the Kyo side interrupts the loads), so at page teardown the owner killed the subscription first and the `Scope`
finalizer then threw. The scaladoc even names this case ("calling .kill() manually when `owner` has already killed
this subscription").
**Workaround:** `if !subscription.isKilled then subscription.kill()`.
**Suggestion:** make `kill()` idempotent, or add `killIfAlive()`; integrations with other resource systems always
have two owners.

## 3. Airstream: no `now()` on derived signals — **Gap / DX** (verified in source)

`Signal.now()` is `protected[airstream]`; only `StrictSignal` (a `Var`'s signal, `mapLazy`) exposes it. The
facades are driven by Kyo code that needs the *current* value of combined state (session token + language +
currency) outside any element. We added a kit `peek`, which observes the signal under a throw-away `ManualOwner`,
reads it and kills the subscription, and we kept most state in `Var`s (`state.Ref`) so `now()` works.
**Suggestion:** a strict variant of `combineWith` (like `mapLazy`), or a documented `signal.observeNow()` helper.

## 4. Airstream: `Var.set` in an observer is applied after the current transaction — **Footgun** (verified in isolation; documented)

Inside an observer, `v.set(x)` schedules a new transaction, so `v.now()` on the next line still returns the old value
(Airstream README, *Var transaction delay*): `b.set(10); b.now()` inside an observer of `a` gave `0`, and `10` after
`a.set(1)` returned. A Kyo-side `Ref.updateAndGet` written as "`update`, then return
`now()`" would hand out stale values whenever it runs inside an Airstream callback (loaders do). Found while designing
the kit's `state.Ref`, before it bit.
**Workaround:** compute the next value from `now()`, `set` it and return the computed value (`Ref.updateAndGet`).
**Suggestion:** none; the behaviour is deliberate. A hint in `Var.update`'s scaladoc would help.

## 5. Laminar: `L.*` name clashes — **DX**

`import com.raquo.laminar.api.L.*` brings in short names (`border`, `color`, `label`, `title`, `placeholder`,
`section`, `name`, `min`, `max`, `Span`, `Signal`, `span`, …). They shadow or clash with domain parameters
(`label: String`, `color: String`), with the theme's `Palette.border`, with `kyo.Signal` / `kyo.Span`, and on `cats`
with `scala.concurrent.duration.span` ([Typelevel #20](typelevel-ecosystem-findings.md)).
**Workaround:** `Palette.border` was renamed `borderDefault`; files import Laminar as `L.{*, given}` and qualify the
rare clashes (`L.label`, `L.title`); import `DurationInt` explicitly instead of `scala.concurrent.duration.*`. Not an
upstream issue, but worth knowing before a port.

## 6. Effect runtimes ↔ Laminar: forking an effect from a handler makes controlled inputs lag — **Footgun** (across all three runtimes)

Laminar handlers run synchronously; an effect forked onto a fiber from `onInput` / `onClick` runs *after* the DOM event
has returned. For a controlled `<input>` (value bound to state, state set by `onInput`), the DOM briefly shows the old
value, and when two keystrokes arrive before the fiber runs, the re-render drops the second one for a moment and moves
the caret. Every effect system hit this exact constraint:
- **Kyo (`laminar-ui`)**: `Runner` picks by static type — `A < Sync` runs inside the event (`Sync.Unsafe`), only
  `A < Async` is forked.
- **ZIO (`zio`)**: `UiRuntime` runs synchronous state prefixes immediately inside the event and forks only async work
  ([ZIO #21](zio-ecosystem-findings.md)).
- **cats-effect (`cats`)**: `Run.handle` runs `io.syncStep(Int.MaxValue)` inside the event and forks only the remainder
  from the first async boundary ([Typelevel #17](typelevel-ecosystem-findings.md)).

In all three stacks, handlers only mutate UI state and background loads observe that state via `Loaders`.
**Suggestion (effect libraries):** document "run synchronously until the first async boundary, then fork" as the
standard pattern for Scala.js UI callbacks.

## 7. scalajs-env-jsdom-nodejs: `resources: "usable"` is hard-coded — **Gap** (verified in source)

The env builds its `JSDOM` with `resources: "usable"` (needed to load the test bundle as a `file:` script) and has no
option to change it. jsdom therefore fetches every http(s) `<img>` / `<iframe>` the views render (demo images, fake
blob links, Design Studio iframe), and a refused connection (`ECONNREFUSED`) or failed navigation aborts the test run.
**Workaround:** on `laminar-ui` and `cats`, `ui/jsdom-setup.js` (preloaded with `node --require`) patches jsdom's
`ResourceLoader` to skip `http(s):` URLs; on `zio`, `Dom.offlineFrames` intercepts `<iframe src>` → `data-test-src`
during tests so iframe assertions keep working without network errors.
**Suggestion:** a `resources` / custom `ResourceLoader` option in `JSDOMNodeJSEnv.Config`.

## 8. jsdom: no `URL.createObjectURL` — **Gap**

The demo boot (`BrowserBlobStore`) creates blob URLs; under jsdom it throws. Only the headless smoke run needed a
stub; unit tests don't boot the app. Known upstream (jsdom has no Blob URL support).

## 9. Mill: Scala.js tests run with the daemon's environment — **DX**

`jsEnvConfig` resolved `node` from the Mill daemon's `PATH`, which is whatever shell started the daemon (often an IDE
without Node). **Workaround:** `UiJsTests.jsEnvConfig` reads `NODE` / `PATH` through `Task.env` (a `Task.Input`),
so it follows the invoking shell.

## What worked well (worth telling upstream)

- **Precise DOM updates.** Laminar patches only the nodes a signal feeds; nothing is re-rendered as HTML and
  morphed, so focus, caret, scroll position and `<select>` values survive without special handling (the kit's
  `Preserve` is only needed when a whole region is rebuilt).
- **Synchronous, glitch-free events.** Each event is handled on its own; a slow handler cannot hold up the next
  one (the Kyo UI freeze in [kyo-ecosystem-findings #23](kyo-ecosystem-findings.md) cannot happen), and Airstream
  transactions never show half-updated combined state.
- **`svg.*`** covered the Design Studio canvas overlays, icons and QR codes without raw HTML.
- **`onMountInsert`, `split` and `onMountCallback`** gave exact lifecycle control once #1 was understood.
- **Testing the real thing.** Tests run the linked Scala.js code on Node + jsdom, so they caught an ES2015 regex
  restriction (`\p{M}`) that the former JVM render tests could not (see `docs/guides/troubleshooting.md`).
- **Mature docs and API stability.** The conversion of about 35 k lines was mostly mechanical.

## Next steps

- [ ] Open an issue (or doc PR) on raquo/Laminar with the reproduction from #1.
- [ ] Ask for an idempotent `Subscription.kill()` (#2) on raquo/Airstream.
- [ ] Propose a `resources` option for scalajs-env-jsdom-nodejs (#7).
