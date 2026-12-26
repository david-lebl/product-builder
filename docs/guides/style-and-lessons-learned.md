# Preferred Style & Lessons Learned (ZIO + Laminar)

> Distilled engineering preferences and recurring mistakes from past sessions and PR reviews on the `zio` branch.
> Keep this guide short and actionable. When a bugfix or review uncovers a repeatable mistake,
> add a 2–3 line rule here (and in the relevant `.agents/skills/*/SKILL.md`) instead of leaving it
> buried in a changelog.

---

## 1. Preferred Engineering Style

### Design & Evolution
- **Change at the root (pre-production):** Rename, reshape, or delete types, ports, routes, and DTOs directly and update all call sites in the same PR. No deprecated aliases, shims, parallel `v2` routes, or `Option` fields kept for old data.
- **Prefer a clean general abstraction over another special case**, and delete dead code you make obsolete.
- **Never trust client-computed business values:** Always re-configure and re-price checkout/quick-order items on the server (`StorefrontFacade`), never accept a client-supplied price snapshot.

### Scala 3 & ZIO Backend
- **Plain constructors over `ZLayer`s:** Wire services via `*Live.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, and `AppAssembly.assemble`.
- **Type-safe domain modeling:** Use Scala 3 opaque types validated via `zio.prelude.Validation[E, A]` (`.unsafe` only in tests/seed fixtures; non-empty lists use `zio.NonEmptyChunk`). Always use `Money` (`BigDecimal`, `HALF_UP`), never `Double`.
- **Strict context isolation:** `01-c-core` depends only on `modules/shared`; repository ports are `private[<ctx>]`; third-party SDKs belong in `platform/*`, never directly in `02-o-*` adapters.
- **Relational for transactional data, JSONB for documents/snapshots:** Map transactional tables to private `*Row derives DbCodec` case classes (Magnum) and evaluate search filters in SQL; reserve JSONB (`jsoniter-scala`) for configuration documents and immutable snapshots.
- **IDs & files:** Draw IDs from `IdSequence`; stream artwork bytes through staged uploads into `BlobStorage` and store `StoredFile` keys (never URLs) on aggregates.

### Laminar + ZIO UI
- **Keep `ui/kit` domain-free** and keep `apps.runtime.showcase` out of all `ui/*` main modules.
- **Lowest-owner CSS & i18n:** Put every stylesheet rule and Fluent translation key in the lowest UI library that uses it, and keep EN & CS complete in every change.
- **Non-blocking UI:** Event handlers only update `VarRef` state via `.run` / `.runWith`; async loads observe state via `mpbuilder.ui.kit.task.Loaders` under a `Scope`.

### Testing
- **All specs extend `ZSpec` as an `object`** (never `class`).
- **Deterministic synchronization only:** Never use `sleep` in tests. Await UI loads with `state.settled` / `configurator.settled`, and synchronize concurrent backend work with latches/promises (`ManualClock` for time).

---

## 2. Recurring Mistakes to Avoid

### ZIO, jsoniter-scala, Magnum & zio-http
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Using `.map(x => zioEffect)` instead of `flatMap` | Nests `ZIO[…, ZIO[…]]` whose inner effect **silently never runs** (`-Wvalue-discard` misses it) | Use `flatMap` / `for`; check with `-Vprint:typer` if unsure |
| Omitting a `given JsonValueCodec` for an enum, sealed trait, or opaque type | Nested types inherit enclosing config; opaque types dealias and **bypass smart constructors** | Define explicit `given` codecs and import `JsonSupport.{*, given}` |
| Forgetting `import ApiServer.given` in route modules | `zio-http` silently falls back to `HttpContentCodec.fromSchema` | Always `import ApiServer.given` and run `EndpointCodecsSpec` |
| Using `.inStream[Byte]` for binary uploads in `zio-http` | Validates byte-by-byte (1-byte chunks; 16 MiB takes ~37 s) | Use `.inStream[Chunk[Byte]](using octets, summon)` |
| Configuring `Middleware.cors` headers in Title-Case only | `zio-http` compares `Access-Control-Request-Headers` case-sensitively; browsers send lowercase | List allowed headers in both Title-Case and lowercase |
| Writing `'\s+'` inside Magnum's `sql"…"` | Magnum processes Scala escapes; PostgreSQL receives `'s+'` | Double-escape (`'\\s+'`) or bind as a parameter |
| Writing a `ZSpec` as a `class` instead of `object` | ZIO Test discovery silently skips it (0 tests run) | Always declare specs as `object XSpec extends ZSpec` |
| Using `.either` / `.catchAll` in a long-running background loop | Defects kill the loop | Use `.exit` or `.catchAllCause` |
| Accepting client-built prices/snapshots on checkout | Allows price tampering over HTTP | Send item configuration/inputs only; re-price server-side in the facade |

### Laminar + ZIO UI & Scala.js
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Reusing a bare `child <-- signal.map(…)` across parent remounts | Silently renders **empty** on every second mount | Build reactive regions with `onMountInsert` / `signal.render` |
| Calling `Subscription.kill()` unconditionally in a finalizer | Throws if the `Owner` already killed the subscription | Guard with `if !sub.isKilled then sub.kill()` |
| Reading `v.now()` right after `v.set(x)` inside an Airstream observer | `Var.set` schedules a new transaction; `now()` returns the stale value | Compute the next value locally or use `VarRef.updateAndGet` |
| Using `\p{L}`, `\p{M}`, lookbehinds, or named regex groups | Passes JVM tests, crashes Scala.js ES2015 in browser | Write a small character loop (e.g., NFD `Normalizer` + char range filter) |
| Using `type="number"` for reactive numeric inputs | No `selectionStart` → caret resets & overwrites on re-render | Use `type="text"` with `Digits` / `Decimal` `InputFilter` + `FocusKeeper` |
| Re-rendering a modal shell on every input keystroke | Modal flickers and drops focus while typing | Re-render shell only on config changes; bind child refs and read on confirm |
| Scoping embedded widget CSS reset as `.widget *` | Raises specificity to `(0,1,0)`, zeroing bare `button`/`input` padding | Use zero-specificity `:where(.widget *)` |

### Domain, Pricing & Build
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Adding a pricing/speed/scoring rule to only one pricelist | UI uses `pricelistCzkSheet`, tests/API also use USD & CZK | Add rules to **all** pricelists in `SamplePricelist.scala` |
| Mixing base-priced materials with area-priced ink methods | `PricingEngine` silently returns `None` (zero ink cost) | Add matching compatibility constraints in `SampleRules.scala` |
| Running `./mill taskA taskB` or parallel `fullLinkJS` | Mill 1.x runs only the first task; parallel `fullLinkJS` hits OOM | Use wildcards for `fastLinkJS`; link one `fullLinkJS` bundle per invocation |
