# 2026-12-12 — Laminar UI on cats-effect: Kyo Removed from the Whole Project

**PR:** follow-up to [#314](https://github.com/david-lebl/product-builder/pull/314) (branch `refactor/laminar-cats-effect`, stacked on `refactor/backend-cats-effect`)
**Author:** Claude (agent)
**Type:** refactoring

## Summary

`cats-backend` (#314) moved the backend to cats-effect but kept the Kyo UI behind a `Cats.get` / `Cats.run` bridge.
This change merges the `laminar-ui` alternative ([#310](https://github.com/david-lebl/product-builder/pull/310):
every UI library and bundle on Laminar 17) into it and ports Laminar's state workflows from Kyo effects to
cats-effect `IO`, so the UI calls the `EitherT[IO, E, A]` facades directly. **No Kyo dependency, import or bridge is
left anywhere**: no `import kyo` or `io.getkyo` in any Scala source, build file or CI workflow; the remaining
mentions are history, findings and comparison docs. Domain, BFF contracts, HTTP API, URLs, routes, CSS output and EN/CS copy are unchanged; `./mill verifyDeps`
passes with the same rules.

## Changes Made

- **build.mill / ui/package.mill**: `kyoVersion`, `kyoUiDeps`, `kyoTestDeps`, `UiJvmModule` and the Kyo test runner
  are gone. `UiJsModule` = Laminar + cats-effect + fs2, `backendScalacOptions` (a discarded `IO` is a compile error in
  UI code too), `out/scalac-extra` support, munit tests depending on the now cross-compiled `modules.testkit.js`.
  `ui/ports` and `ui/http-client` are plain `BackendJvmModule` / `BackendJsModule`s. `backendJsExtraDeps` gains
  `scalajs-java-securerandom` (Kyo used to pull it in; `UUID.randomUUID` needs it on Scala.js).
- **modules/testkit**: `testkit.jvm` + `testkit.js`; `CESpec` uses a synchronized `ArrayDeque` (Scala.js has no
  `ConcurrentLinkedDeque`) and now **fails a test whose body yields an effect** (an `IO[IO[…]]` that never ran);
  `ManualClock` uses `IO.realTime`.
- **ui/kit**: the Kyo bridge is replaced by a cats-effect one: `state.Ref` (`IO` `get`/`set`/`update`/`modify`),
  `task.Run` (`now`, `handle` = `syncStep` inside the event + fork of the rest, `fork`, `future`), `task.Loaders`
  (`Resource` scopes per key value, cancelled before the next; `settled`), `dsl` `onClick.run(io)` / `runWith` with a
  `NotGiven[A <:< IO[?]]` guard against nested effects, `HtmlSnapshot.html: IO[String]`.
- **ui/ports**: `UploadTransport` / `FileSlicer` on `EitherT[IO, UploadIssue, …]`, `NetworkActivity.track(io)` with
  an uncancelable bracket; `Array[Byte]` instead of Kyo's `Span[Byte]`.
- **ui/shared, configurator, storefront, calculator, backoffice, studio, browser**: every `A < Sync` / `A < Async`
  workflow is an `IO`, `Abort`/`Result` handling is `.value.attempt` (`Right(Right(a))` / `Right(Left(e))` /
  `Left(defect)`), `Meter`/`Latch`/`Async.foreach` are `Semaphore`/`CountDownLatch`/`parTraverseN`, `AtomicRef` is a
  kit `Ref` or `IO.ref`, the editor's upload mutex is `Mutex[IO]`, page states (`StorefrontState.init`,
  `BackofficeState.init`, `ConfiguratorController.init`, `CalculatorView.render`) are `Resource`s.
- **ui/http-client**: the merged `#314` facades and transports; `HttpUploadTransport` and `BinaryUpload` (JVM Ember,
  JS `XMLHttpRequest` inside `IO.async` with `xhr.abort()` on cancellation) on `EitherT`.
- **apps/web**: entrypoints are `IOApp.Simple`s holding the boot `Resource` forever; the studio's backend sync and
  asset uploader use `EitherT.recoverWith` instead of `Abort` matching.
- **apps/server/dev tests**: `KyoUploads` removed; the E2E specs call the `EitherT` upload transport directly.
- **Tests**: kyo-test suites ported to `CESpec` (`.scoped` for page `Resource`s, `.ok` for facade calls,
  `CountDownLatch`, `untilDefinedM` for polling), same 101 UI cases as `laminar-ui`.
- **Docs**: `CLAUDE.md` (stack, commands, UI architecture & conventions, key paths), `README.md`,
  [typelevel-ecosystem-findings.md](../analysis/typelevel-ecosystem-findings.md) #17–#20 (+ #5, #11 updated),
  [cats-backend.md](../stack-alternatives/backend/cats-backend.md), the UI alternatives README and
  [comparison.md](../stack-alternatives/ui/comparison.md) (bundle sizes), `docs/INDEX.md`.

## Decisions & Rationale

- **Start from `laminar-ui`, not from the Kyo UI**: Laminar already replaced kyo-ui / kyo-i18n and the JVM render
  tests; only its state layer used Kyo effects, so porting that layer finishes the job with the least churn.
- **`syncStep` for event handlers**: Kyo distinguished `Sync` (ran inside the event) from `Async` (forked) in the
  types; `IO` doesn't, so `Run.handle` runs as far as the `IO` goes synchronously and forks only from its first
  asynchronous boundary — state changes still apply inside the event (no caret jumps in controlled inputs).
- **`Resource` for page and loader lifetimes**: it is cats-effect's `Scope`; tests hold them with `CESpec.scoped`,
  entrypoints with `useForever`.
- **Compile-time guard against nested effects in handlers** (`NotGiven[A <:< IO[?]]`): the typer scan found three
  `onClick.run(save.map(ok => close))` handlers whose second step never ran; they are fixed and the pattern no longer
  compiles.
- **No combined branch name in the alternatives table**: this is the `cats-backend` branch made Kyo-free, not a new
  layer alternative.

## Behaviour Differences

- Fixed while porting: three backoffice actions (save payment terms, change tier, add customer note) now close their
  editor / clear their field after a successful save — the Kyo-to-cats port of the Kyo UI had left those steps as
  never-run nested effects.
- A facade call made inside an event handler against the **in-memory** showcase may now complete within the event
  (its `IO` never suspends); over HTTP it is forked as before.

## Verification

- `./mill __.compile`, `./mill verifyDeps` (105 main modules), `./mill __.test`: 65 suites, **492 cases, 0 failures**
  (backend incl. PostgreSQL contract suites and live HTTP E2E via Testcontainers on colima; UI suites on Node 24 +
  jsdom 26: kit 14, storefront 42, backoffice 27, calculator 2, studio 12, e2e 4; `ui.http-client.jvm` 5).
- All six bundles link with `fullLinkJS` (sizes in [comparison.md](../stack-alternatives/ui/comparison.md)).
- A `-Vprint:typer` scan of every module for `.map[IO[` / `.map[EitherT[` / `.map[Resource[` left only
  `Option.map(…).getOrElse(IO.unit)` patterns.
- Not done: a visual check of the bundles in a real browser.
