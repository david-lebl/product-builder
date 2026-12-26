---
name: scala-ddd-style
description: >
  House rules for writing and reviewing Scala 3 domain code across bounded contexts
  (ADTs, opaque types, pure state transitions, ports, and codecs). Use when adding
  or changing domain types, aggregates, state machines, ports, commands, or codecs
  in modules/*/01-c-core and 02-* adapters, and when reviewing such changes.
---

# Scala 3 / DDD / FP Style

Apply to new code across all bounded contexts; when touching old code, move it toward these rules.

## 1. Layering & Boundaries

- Dependencies point inward only: `apps/*` → `02-*` adapters & `platform/*` → `01-c-core` → `modules/shared`.
- `01-c-core` imports nothing from `02-*`, `platform/*`, Doobie, Tapir, http4s, `jsoniter-scala`, or other contexts. No package cycles.
- Policy/settings values used by domain logic are domain types. Only env-var parsing (`apps/server/prod`) and wire codecs (`modules/json`) live at the edges.
- Read models / BFF views belong in the BFF (`01-c-api` / `01-c-core`) or query projections, not inside aggregate write models.
- Cross-context events are anti-corruption inputs: translated into this context's domain facts/commands in `02-i-events`.
- Persistence encoding (`*Row`, Doobie `Read`/`Write` instances, JSONB wrappers, storage key layouts) belongs to `02-o-db` / `platform/*`, never to domain value objects.
- Domain types are not HTTP wire types: HTTP DTOs and Tapir endpoints live in `01-i-http-api` and are mapped at the edge (`02-i-http`).

## 2. Make Illegal States Unrepresentable

- A status plus nullable fields that depend on it is an ADT: e.g. `enum Claim { case Pending(attempts: Int, nextAttemptAt: Instant); case Completed(at: Instant); case Failed(at: Instant, reason: FailureReason) }`.
- Fields that always move together are one `Option[Value]`, not two independent `Option`s.
- A boolean or sentinel that selects a case is an ADT: no `isCustom: Boolean` beside an optional override, no magic `0` meaning "unlimited", no `Option` meaning "default currency".
- Values that must agree are one value object: e.g. a validated pair/range or parsed typed ID, not raw strings checked later.
- Things that are not the same concept get different types: don't force a special case through every function with `if (kind == Special)`.
- Encode collection invariants in the type: `NonEmptyList` / `NonEmptyChain` for always-non-empty lists, `Map` keyed by unique ID instead of `Seq` with linear `find`, `Set` for unordered distinct values. Prefer explicit `Vector` / `List` / `Map` / `Set` in domain state over generic `Seq`.
- Never swallow a malformed value with `.toOption` or a silent fallback. Corrupt state fails loudly or is unrepresentable.

## 3. Types Over Primitives

- Every identifier is an opaque type validated via `cats.data.ValidatedNec` / `mpbuilder.shared.Validation[E, A]` (`.unsafe` only in tests/seed fixtures). No bare `String` / `UUID` for IDs, tokens, or codes.
- Money, dimensions, quantities, and ratios are distinct opaque types (`Money`, mm dimensions, rates). Never use `Double` for money and never pass bare `BigDecimal` for unrelated concepts.
- Parse and validation functions return a small error ADT (or `ValidatedNec[DomainError, A]`), not `Either[String, _]`.
- Repeated field groups become named value objects instead of tuples.

## 4. Pure Domain Logic & State Transitions

- Domain decisions and state transitions are pure functions (or `Either[DomainError, A]` / `EitherT[IO, DomainError, A]`): separate deciding/validating from persistence and side effects.
- No hidden derived state: if a value is derived from other fields + config, store the source of truth, not both.
- Avoid positional destructuring of wide case classes; use typed binders (`case e: OrderPlaced => e.orderId`).
- Time is a parameter (`now: Instant`), never read from `Instant.now()` inside pure domain logic.

## 5. Scala 3 Style

- `enum` for closed sets, `sealed trait` + `final case class` (or parameterized `enum`) for cases with data, `opaque type` for newtypes (`extension` for operations).
- Prefer `groupMapReduce`, `foldLeft`, `collect`, `Option.when` over nested `filter`/`distinct` (no O(n²) grouping).
- Sort by typed values (timestamps, typed orderings), not by stringified IDs.
- Prefer plain traits and function composition over template-method inheritance.
- Ports return what the domain needs to distinguish: e.g. `NotReady` vs `Unknown` is an ADT, not `Option` + `isReady`. Keep infrastructure types out of port signatures.
- Consider `derives CanEqual` + strict equality on domain types to catch cross-type `==` bugs at compile time.
- No dead code, no constant-returning "policy" indirection. A business rule is either configurable (settings/pricelist) or inline.

## 6. Comments and Naming

- No comments by default. Add one only when explaining a non-obvious invariant or trade-off, in domain language — never restate what data types or signatures already say.
- Name things for the domain, not the pattern: avoid redundant `Foo` / `Foos` / `FooManager` wrappers, and don't name a `flatMap`-like operation `andThen`.

## 7. Review Checklist

1. Does `01-c-core` import anything from an outer layer or another context? Any package cycle?
2. Can a status/field combination exist that the business forbids?
3. Is any `String`, `UUID`, `Boolean`, `Double`, or `BigDecimal` carrying a concept that has a name?
4. Are domain decisions pure, with time passed in as a parameter and no hidden derived state?
5. Is any error or malformed value silently swallowed (`.toOption`, wildcard fallback)?
6. Are wire DTOs or DB row concerns kept out of domain types?
7. Are tests covering both valid transitions, rejected invalid transitions, and codec/persistence round trips?
