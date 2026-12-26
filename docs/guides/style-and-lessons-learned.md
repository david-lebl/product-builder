# Preferred Style & Lessons Learned

> Distilled engineering preferences and recurring mistakes from past sessions and PR reviews.
> Keep this guide short and actionable. When a bugfix or review uncovers a repeatable mistake,
> add a 2–3 line rule here (and in the relevant `.agents/skills/*/SKILL.md`) instead of leaving it
> buried in a changelog.

---

## 1. Preferred Engineering Style

### Design & Evolution
- **Change at the root (pre-production):** Rename, reshape, or delete types, ports, routes, and DTOs directly and update all call sites in the same PR. No deprecated aliases, shims, parallel `v2` routes, or `Option` fields kept for old data.
- **Prefer a clean general abstraction over another special case**, and delete dead code you make obsolete.
- **Never trust client-computed business values:** Always re-configure and re-price checkout/quick-order items on the server (`StorefrontFacade`), never accept a client-supplied price snapshot.

### Scala 3 & Kyo Backend
- **Plain constructors over `Layer`s:** Wire services via `*Live.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, and `AppAssembly.assemble`.
- **Type-safe domain modeling:** Use Scala 3 opaque types validated via `mpbuilder.shared.Validation[E, A]` (`.unsafe` only in tests/seed fixtures). Always use `Money` (`BigDecimal`, `HALF_UP`), never `Double`.
- **Strict context isolation:** `01-c-core` depends only on `modules/shared`; repository ports are `private[<ctx>]`; third-party SDKs belong in `platform/*`, never directly in `02-o-*` adapters.
- **Relational for transactional data, JSONB for documents/snapshots:** Map transactional tables to private snake_case `*Row` case classes and evaluate search filters in SQL; reserve JSONB for configuration documents and immutable snapshots.
- **IDs & files:** Draw IDs from `IdSequence`; stream artwork bytes through staged uploads into `BlobStorage` and store `StoredFile` keys (never URLs) on aggregates.

### Kyo UI & Cross-Platform Purity
- **Keep shared UI DOM-free and `ui/kit` domain-free:** Browser glue belongs in `ui/browser` or `src/main/scala-js` boot modules, passed in as callbacks/ports.
- **Lowest-owner CSS & i18n:** Put every stylesheet rule and Fluent translation key in the lowest UI library that uses it, and keep EN & CS complete in every change.
- **Non-blocking UI:** Event handlers only mutate signals; async loads observe signals via `mpbuilder.ui.kit.task.Loaders` under a `Scope`.

### Testing
- **Deterministic synchronization only:** Never use `sleep` in tests. Await UI loads with `state.settled` / `configurator.settled`, and synchronize concurrent backend work with latches/promises.
- **Contract parity:** Keep `02-o-memory` and `02-o-db` contract tests passing together, and run `ui.e2e.test` whenever translations or cross-app flows change.

---

## 2. Recurring Mistakes to Avoid

### Kyo Backend & HTTP
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Calling `ref.updateAndGet(f)` in a `Unit < Async` body | Value-discarded Kyo effects **silently never execute** | Use `ref.update(f)` or `.unit`; treat `-Wvalue-discard` warnings as errors |
| Mixed pure/effect `if` or `match` inside `for` | Infers `A \| Nothing < Abort[E]`, failing `flatMap` | Ascribe the expression: `(if … then … else …): A < Abort[E]` |
| Generic error envelopes in `kyo-http` `.error[T]` | `ConcreteTag` rejects parameterized types | Define concrete per-BFF envelope case classes |
| Putting dozens of inline `kyo-http` routes in one `Seq` | Exceeds the JVM 64 KB `<init>` bytecode limit | Split into per-area helper methods concatenated with `++` |
| Adding a new SQL migration without updating `MigrationSet` | Migration file is silently skipped at startup | Always register every `V<n>__*.sql` in the context's `MigrationSet` |
| Accepting client-built prices/snapshots on checkout | Allows price tampering over HTTP | Send item configuration/inputs only; re-price server-side in the facade |

### Kyo UI & Scala.js
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Awaiting network I/O inside an event handler | Freezes Kyo UI's single DOM drain fiber against HTTP | Set a signal in the handler; run loads via `Loaders` (`latest` / `observe`) |
| Using `\p{L}`, `\p{M}`, lookbehinds, or named regex groups | Passes JVM tests, crashes Scala.js ES2015 in browser | Write a small character loop (e.g., NFD `Normalizer` + char range filter) |
| Using `type="number"` for reactive numeric inputs | No `selectionStart` → caret resets & overwrites on re-render | Use `type="text"` with `Digits` / `Decimal` `InputFilter` and parse/validate in state |
| Setting only `select.value(current)` | Browser ignores the attribute on re-render and snaps to option 1 | Mark `option.value(v).selected(v == current)(label)` |
| Re-rendering a modal shell on every input keystroke | Modal flickers and drops focus while typing | Re-render shell only on config changes; bind reactive child refs and read on submit |
| Overriding `Style.displayNone` with `Style.row` | `Style.row` only sets `flex-direction`, stays hidden | Write `Style.display(Display.flex).row` explicitly |
| Scoping embedded widget CSS reset as `.widget *` | Raises specificity to `(0,1,0)`, zeroing bare `button`/`input` padding | Use zero-specificity `:where(.widget *)` |
| Splatting `(head +: list)*` or mixed `signal.render` branches | Widens element type and fails `HtmlChildVal` / `HtmlContent` | Use `UI.fragment(list*)` and ascribe heterogeneous branches as `: UI` |

### Domain & Pricing
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Adding a pricing/speed/scoring rule to only one pricelist | UI uses `pricelistCzkSheet`, tests/API also use USD & CZK | Add rules to **all** pricelists in `SamplePricelist.scala` |
| Mixing base-priced materials with area-priced ink methods | `PricingEngine` silently returns `None` (zero ink cost) | Add matching compatibility constraints in `SampleRules.scala` |
| Using an outer wildcard `case _` in `PricingEngine` fallbacks | Makes fallback pricing branches unreachable | Nest `Option` matches cleanly on `case None =>` |

### Build, Mill & CI
| Mistake | Why it hurts | Do this instead |
|---|---|---|
| Running `./mill taskA taskB` | Mill 1.x silently executes only the first task | Use wildcards (`'apps.web._.fastLinkJS'`) or separate `./mill` commands |
| Linking multiple `fullLinkJS` bundles in one `./mill` run | Hits JVM heap OOM in the Mill daemon | Link one `fullLinkJS` bundle per invocation (`./mill shutdown` between runs) |
| Switching JDKs or reverting `mill-jvm-version` to `system` | Kyo 1.0.0-RC7 requires JDK 25 (class version 69.0) | Leave `//| mill-jvm-version: temurin:25.0.1` in `build.mill` untouched |
