# Go backend: conventions

`go/` is a rewrite of the Scala/ZIO backend (`modules/`, `platform/`, `apps/runtime/`, `apps/server/`). The Scala.js
frontend is unchanged and talks to this server, so URLs, JSON, status codes and error messages must match. **The Scala
code is the specification**, including its order of results and its message texts.

Out of scope: PDF rendering (`modules/design/02-o-pdf`, `platform/pdf`). A stub renderer stands in, as on the other
non-JVM stacks.

## Layout

| Package | Scala source |
|---|---|
| `wire` | the generic half of `modules/json/JsonSupport.scala`: sum types, validated scalars, required fields |
| `shared` | `modules/shared` with its codecs |
| `platform/{config,db,blob,mail}` | `platform/*` |
| `modules/<ctx>` | `modules/<ctx>/01-c-core`: public model, errors, events, the `Service` interface |
| `modules/<ctx>/internal/core` | the `core` package: repository ports, service implementation, engines |
| `modules/<ctx>/memory`, `modules/<ctx>/db` | `02-o-memory`, `02-o-db` (its `migrations/` are copies of the Scala scripts) |
| `modules/<ctx>/<adapter>` | other adapters (`customers/ares`, `notifications/email`, `notifications/events`, …) |
| `apikernel` | `modules/api-kernel` plus the `net/http` helpers |
| `storefront`, `backoffice` | the BFFs: facade, wire models, routes |
| `seed`, `demodata` | `apps/runtime/{seed,demo-data}`, embedded as JSON exported from Scala |
| `wiring`, `server`, `cmd/mp-server` | `apps/runtime/wiring`, `apps/server/*` |

`layering/` checks the imports. A context never imports another context; `internal/` makes the compiler hide its core.

## Go style

- Go 1.27. Standard library first: `net/http`, `encoding/json/v2`, `log/slog`, `slices`, `maps`. Third party: `pgx`,
  `apd` (inside `shared.Decimal`), `go-cmp` (tests). Ask before adding another.
- Write Go, not transliterated Scala or Rust: early returns, small functions, plain loops, zero values that work, no
  builder or functional-option machinery, no `Option`/`Result` types, no generic combinators.
- Names: exported names follow the Scala ones, without stutter (`catalog.Service`, `catalog.Error`). Initialisms keep the
  Scala spelling (`Id`, `Url`, `Pdf`) so both code bases can be searched for the same name.
- Comments say what the code cannot: a rule's reason, a contract, a trap. No comments that restate the code, no
  references to the Rust or Scala source ("port of …"), no section banners.
- Keep files under about 600 lines, split by topic.
- `context.Context` is the first parameter of anything that does I/O or needs the time. Read the time only with
  `shared.Now(ctx)`; tests pin it with `shared.WithManualClock`.
- Constructors are plain functions taking their dependencies; no global state besides immutable tables.
- Logging: `slog`. No `fmt.Print*` outside `cmd/`.

## Modelling Scala types

| Scala | Go |
|---|---|
| case class | struct with `json:"camelCase"` tags on every field |
| `Option[A]` field | `*A` with `omitzero`; `shared.Ptr(v)` builds one |
| Scala `toString` in a message | `shared.ShowCase`, `shared.ShowSet`; `shared.HashOrder` for ids listed in `HashMap` order |
| `List`, `Set` | slice; keep a `Set` free of duplicates and in insertion order (that is what Scala writes for small sets) |
| `NonEmptyChunk` | `wire.NonEmpty[A]` |
| `Map` | map (key type implements `UnmarshalText`); when the order is observable, a slice of pairs |
| opaque `String` with validation | `type X string` + `NewX(raw) (X, error)` + `UnmarshalText` via `wire.DecodeText`; `X("…")` is the unchecked form |
| enum of plain cases | `type X string`, constants, `var Xs = []X{…}` in declaration order, `UnmarshalText` via `wire.DecodeEnum` |
| enum / sealed trait with data | a sealed interface `XCase` (unexported marker method), one struct per case, `type X = wire.Sum[XCase]`, `var _ = wire.Register(…)` |
| `BigDecimal`, `Money`, `PositiveMm`, … | `shared.Decimal`, `shared.Money`, …; never `float64` for money; `==` on them does not compile, use `Equal` / `Cmp` |
| `Instant`, `LocalDate` | `shared.Instant`, `shared.LocalDate` |
| field with a default value | tag it `wire:"default"` and set the default in the struct's `UnmarshalJSONFrom` (decode into a method-less copy of the type that already holds the defaults) |
| `Validation.validateWith` | collect into `shared.Errors` |

Switch over a sum with a type switch on `.V`. A `default:` branch that panics with the type guards a switch that must be
exhaustive.

A nil slice or map is written as `[]` or `{}`; do not initialise them for JSON's sake.

## Errors

- A domain error is a struct implementing the context's sealed `Error` interface (`error` plus a marker method), with
  Scala's message as `Error()`. Services return plain `error`; callers use `errors.AsType[catalog.Error](err)`.
- Everything else (database down, corrupt row) is returned unchanged or wrapped with `%w` and becomes a 500. Scala's
  defects (`orDie`) are such errors, not panics.
- Never return a typed nil. Never ignore an error without a comment.

## Data sharing and concurrency

- Values handed out by a repository or a cache are shared and **must not be modified**: copy before changing
  (`slices.Clone`, `maps.Clone`, struct copy). Large documents (catalog, rule set, pricelists) are passed as pointers.
- In-memory repositories guard their maps with a `sync.RWMutex` and make read-modify-write steps atomic, as Scala's
  `Ref.modify` does. Never hold a lock while calling out.
- Everything must pass `go test -race`.

## Persistence

- `platform/db`: `db.Rows[Row]`, `db.Row[Row]`, `db.Scalar`, `db.Where`, `d.Tx`. Row structs hold domain types directly;
  the codecs handle decimals (scale kept), instants, dates, ids, text arrays and JSONB (any struct or `wire.Sum`).
- Name columns in `SELECT`, evaluate filters in SQL, keep Scala's transactions and compare-and-set updates.
- `modules/<ctx>/db` exposes `var Migrations` (`db.Migrations("<ctx>", files, "migrations")`) and `New(…) <ctx>.Service`.

## Tests

- Port the scenarios of the Scala specs, not their syntax: table tests where cases differ only in data, one test per
  behaviour otherwise, names saying the behaviour. `testkit.Equal` compares with a diff.
- `modules/<ctx>/fixtures_test.go`: `testkit.RoundTrips` over `fixtures/<ctx>` (fails on a file without a codec) and
  `testkit.Messages` for every `*.messages.json`.
- Adapters of one port share a contract test that runs over memory and `testkit.Database`.
- No sleeps for synchronisation; use channels, `testing/synctest`, or a manual clock.

## Checks

```bash
cd go
gofmt -l .          # prints nothing
go vet ./...
go test -race ./...
```

`fixtures/` was exported from the Scala codecs and server; its README describes every folder and the JSON quirks. The
exporter lives on the `rust` branch. Do not edit fixtures by hand.
