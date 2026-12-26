# Preferred Style & Lessons Learned (cats-effect + Laminar)

> Distilled engineering preferences and recurring mistakes from past sessions and PR reviews on the `cats` branch.
> Keep this guide short and actionable. When a bugfix or review uncovers a repeatable mistake,
> add a 2–3 line rule here (and in the relevant `.agents/skills/*/SKILL.md`) instead of leaving it
> buried in a changelog.

---

## 1. Preferred Engineering Style

### Design & Evolution
- **Change at the root (pre-production):** Rename, reshape, or delete types, ports, routes, and DTOs directly and update all call sites in the same PR. No deprecated aliases, shims, parallel `v2` routes, or `Option` fields kept for old data.
- **Prefer a clean general abstraction over another special case**, and delete dead code you make obsolete.
- **Never trust client-computed business values:** Always re-configure and re-price checkout/quick-order items on the server (`StorefrontFacade`), never accept a client-supplied price snapshot.

### Scala 3 & Typelevel Backend
- **Plain constructors & `Resource`:** Wire services via `*Live.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, and `AppAssembly.assemble` with explicit `Resource` lifetimes.
- **Type-safe domain modeling:** Use Scala 3 opaque types validated via smart constructors (`.unsafe` only in tests/seed fixtures). Always use `Money` (`BigDecimal`, `HALF_UP`), never `Double`.
- **Strict context isolation:** `01-c-core` depends only on `modules/shared`; repository ports are `private[<ctx>]`; third-party SDKs belong in `platform/*`, never directly in `02-o-*` adapters.
- **Relational for transactional data, JSONB for documents/snapshots:** Map transactional tables to private `*Row` case classes (Doobie) and evaluate search filters in SQL; reserve JSONB (`jsoniter-scala`) for configuration documents and immutable snapshots.
- **IDs & files:** Draw IDs from `IdSequence`; stream artwork bytes through staged uploads into `BlobStorage` and store `StoredFile` keys (never URLs) on aggregates.

### Laminar + cats-effect UI
- **Keep `ui/kit` domain-free** and keep `apps.runtime.showcase` out of all `ui/*` main modules; keep direct DOM APIs in `ui/browser`, `*Boot`, and `mpbuilder.editor.browser`.
- **Lowest-owner CSS & i18n:** Put every stylesheet rule and Fluent translation key in the lowest UI library that uses it, and keep EN & CS complete in every change.
- **Non-blocking UI:** Event handlers only update state via `onClick.run` / `runWith` (`Run.handle` applies the synchronous prefix via `syncStep` inside the event); async loads observe state via `mpbuilder.ui.kit.task.Loaders` (`Resource`).

### Testing
- **Deterministic synchronization only:** Never use `sleep` in tests. Extend `CESpec`, bind `Resource`s with `.scoped`, await UI loads with `state.settled` / `configurator.settled`, and synchronize concurrent backend work with `Deferred`/latches.

---

## 2. Recurring Mistakes to Avoid

### cats-effect, Doobie, Tapir, http4s & jsoniter-scala
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Putting blocking I/O inside plain `IO { … }` | In CE 3.6+, parks a compute worker and **starves fs2-io sockets** on its poller (server/test hangs) | Always wrap blocking calls (`Files.*`, process probes, test HTTP clients) in `IO.blocking` |
| Deriving a recursive `lazy given Schema[T] = Schema.derived` in Tapir | Scala 3 lazy-val cycle **deadlocks forever on first use** (no exception) | Give recursive types a non-derived named `Schema.anyObject` |
| Using `.map(x => io)` instead of `flatMap` | Nests `IO[IO[…]]` whose inner effect **silently never runs** | Use `flatMap` / `for`; `Run` and `CESpec` reject nested effects in UI/tests |
| Swapping `(newState, result)` in `Ref.modify` | Compiles when both have the same type, silently corrupting state | Remember `Ref.modify` returns `(newState, result)` |
| Calling `IO.realTimeInstant` in cross-compiled code | JVM-only; fails Scala.js compile | Use `IO.realTime` in cross-compiled modules |
| Omitting a `given JsonValueCodec` for an enum, sealed trait, or opaque type | Nested types inherit enclosing config; opaque types dealias and **bypass smart constructors** | Define explicit `given` codecs and import `JsonSupport.{*, given}` |
| Sending known-size uploads with Ember client `withBodyStream` | Sends chunked encoding; early server refusal hangs until idle timeout | Use `withEntity(bytes)` so `Content-Length` is sent |
| Answering `413`/`422` in Ember without reading the body | Ember closes the connection; client sees `Connection reset` instead of the status | Drain up to a bound with `ApiServer.consumingBody` before responding |
| Accepting client-built prices/snapshots on checkout | Allows price tampering over HTTP | Send item configuration/inputs only; re-price server-side in the facade |

### Laminar + cats-effect UI & Scala.js
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Reusing a bare `child <-- signal.map(…)` across parent remounts | Silently renders **empty** on every second mount | Build reactive regions with `signal.render` / `onMountInsert` |
| Writing `import scala.concurrent.duration.*` in Laminar views | Its `span` value shadows Laminar's `span(…)` | Import `scala.concurrent.duration.DurationInt` explicitly |
| Calling `Subscription.kill()` unconditionally in a finalizer | Throws if the `Owner` already killed the subscription | Guard with `if !sub.isKilled then sub.kill()` |
| Reading `v.now()` right after `v.set(x)` inside an Airstream observer | `Var.set` schedules a new transaction; `now()` returns the stale value | Compute the next value locally instead of reading `now()` right after `set` |
| Using `\p{L}`, `\p{M}`, lookbehinds, or named regex groups | Passes JVM tests, crashes Scala.js ES2015 in browser | Write a small character loop (e.g., NFD `Normalizer` + char range filter) |
| Using `type="number"` for reactive numeric inputs | No `selectionStart` → caret resets & overwrites on re-render | Use `type="text"` with `Digits` / `Decimal` `InputFilter` |
| Re-rendering a modal shell on every input keystroke | Modal flickers and drops focus while typing | Re-render shell only on config changes; bind child refs and read on confirm |
| Scoping embedded widget CSS reset as `.widget *` | Raises specificity to `(0,1,0)`, zeroing bare `button`/`input` padding | Use zero-specificity `:where(.widget *)` |

### Domain, Pricing & Build
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Adding a pricing/speed/scoring rule to only one pricelist | UI uses `pricelistCzkSheet`, tests/API also use USD & CZK | Add rules to **all** pricelists in `SamplePricelist.scala` |
| Mixing base-priced materials with area-priced ink methods | `PricingEngine` silently returns `None` (zero ink cost) | Add matching compatibility constraints in `SampleRules.scala` |
| Running `./mill taskA taskB` or parallel `fullLinkJS` | Mill 1.x runs only the first task; parallel `fullLinkJS` hits OOM | Use wildcards for `fastLinkJS`; link one `fullLinkJS` bundle per invocation |
