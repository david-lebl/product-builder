# Go Backend Ecosystem Findings

Footguns, gaps and performance notes from rewriting the whole JVM backend in **Go 1.27.5** with **pgx 5.14**,
**apd 3.2** and otherwise only the standard library (branch [`go`](../go.md)). Entries with a "Repro" line say how they
were reproduced.

---

## 1. `omitzero` calls `IsZero` through a pointer and drops present values (`Footgun`)

- **Impact:** High: money silently disappears from JSON.
- **Details:** An optional amount is `*Decimal` with `omitzero`, so that `nil` means absent. When the type has an
  `IsZero() bool` method, `encoding/json` asks the method instead of comparing the pointer with `nil`. A pointer to `0` is
  then "zero" and the field is left out. The natural method name of a number type is what triggers it.
- **Repro:** a struct with `*T` and `omitzero`, where `T` has `IsZero`; the same struct without the method keeps the field.
- **Workaround:** `Decimal` and `Money` have no `IsZero`; callers use `Sign()`.
- **Upstream suggestion:** a `go vet` check for `omitzero` on a pointer to a type with `IsZero`.

## 2. `encoding/json/v2` cannot require a field or refuse `null` (`Gap`)

- **Impact:** High for an API that must reject incomplete requests: an absent or `null` price decodes as the zero value.
- **Details:** v2 is stricter than v1 (duplicate names, invalid UTF-8, case-sensitive names) but has no "required" option,
  and `null` sets a plain field to its zero value. Hooks see one value at a time and cannot report a missing sibling.
- **Workaround:** `wire.Decode` reads the body twice: once into the struct, once as tokens against a plan built by
  reflection from the struct's tags. About 235 lines. The second pass had its own bugs, found only by review: a `null` body
  for a pointer type and the 32-bit check of optional integers.
- **Upstream suggestion:** an `UnmarshalOptions` value or tag for required members.

## 3. No sum types (`DX`)

- **Impact:** Medium: the backend has about 75 types with several cases that carry data.
- **Details:** Each becomes a sealed interface with an unexported marker method, one struct per case, and a registration
  for the JSON names (`wire.Sum`, `wire.Register`). The compiler does not check that a type switch covers every case, so
  such switches end in a `default` that panics, and a test must reach it.
- **Effect:** an error type with 17 cases needs 17 structs, 17 marker methods and 17 `Error()` methods.

## 4. A statement without a deadline waits forever (`Footgun`)

- **Impact:** High in an outage: when PostgreSQL stops answering without closing its connections, every request hangs, so
  does the readiness probe, and the process does not end on SIGTERM.
- **Details:** `pgx`, `net/http` clients and `database/sql` have no default timeout; the caller has to pass a context with a
  deadline. HikariCP and Google's Java client bring 20–30 s defaults, so the Scala server was safe without anyone
  thinking about it. The first Go version had the gap in the database and in the GCS client.
- **Repro:** `docker pause` on the database: `/readyz` gave no answer in 60 s.
- **Workaround:** a `pgx.QueryTracer` that returns a context with a 30 s deadline covers all statements, batches and
  transactions in one place; `ResponseHeaderTimeout` for HTTP clients.
- **Upstream suggestion:** a statement timeout in `pgxpool.Config`.

## 5. The default garbage collector setting costs throughput when little memory is in use (`Perf`)

- **Impact:** Medium: raising it to 400 gave 39 % more quotes and 16 % more catalog requests per second, for about 80 MiB more
  memory after load ([benchmarks](../benchmarks.md#go-and-its-garbage-collector-setting)).
- **Details:** `GOGC=100` starts a collection whenever the heap has doubled. This server keeps only about 6 MB alive, so under
  load it collected about 145 times per second, against 23 with 400. The collector itself reported only 2 % of the CPU
  time, so most of the loss is elsewhere, for example in stopping and resuming 12 busy cores. We did not track it down.
- **Workaround:** `debug.SetGCPercent(400)` in `main` unless `GOGC` is set.

## 6. `ServeMux` answers requests nobody registered (`Footgun`)

- **Impact:** Low: visible differences from other servers.
- **Details:** `GET` routes also answer `HEAD`; a wrong method gets a 405; `/a//b` and `/a/./b` get a redirect, and so does
  `/files` when only `/files/{key...}` exists. None of it can be switched off.
- **Workaround:** a handler in front of the mux and a catch-all route ([handler.go](https://github.com/david-lebl/product-builder/blob/go/go/apikernel/handler.go)).

## 7. `io.ReadFull` hides an aborted upload (`Footgun`)

- **Impact:** High if missed: a truncated file is stored as complete.
- **Details:** `ReadFull` returns `io.ErrUnexpectedEOF` when the reader ends inside the buffer, the normal end of a file read
  in chunks. `net/http` reports a client that went away in the middle of a body with the same error value. Code that treats
  it as the end of the data accepts both.
- **Workaround:** call `Read` in a loop when the reader may be a request body.

## 8. `pgx` loses the scale of `NUMERIC` and the zone of `timestamptz` (`Footgun`)

- **Impact:** Medium: `99.00` comes back as `99`, and instants carry the zone of the machine.
- **Details:** `pgtype.Numeric` normalises trailing zeros away; `timestamptz` is returned in the local zone.
- **Workaround:** a codec that reads and writes `NUMERIC` as text, and `TimestamptzCodec{ScanLocation: time.UTC}`, both
  registered once per connection. The Rust stack met the same class of problem in `sqlx`
  ([Rust #1](rust-ecosystem-findings.md)).

## 9. Decimal arithmetic is outside the standard library (`Gap` / `Perf`)

- **Impact:** Low.
- **Details:** `math/big` has no decimal type. `apd` is exact and maintained, but it works on mutable pointers with a
  context, so it is wrapped in an immutable `shared.Decimal`. Its division dominated the price calculation until powers of
  ten got a shortcut.

---

## What worked particularly well

- **Standard library:** HTTP server, routing, JSON, logging and testing without a framework. Three direct dependencies, one of
  them only for tests.
- **Feedback loop:** a clean build including the standard library takes 4.4 s.
- **`internal/` packages:** the compiler hides each context's core from the others; a 130-line test checks the other
  layering rules.
- **Race detector and `testing/synctest`:** the whole suite runs under `-race`, and timeouts and background loops are tested
  without sleeping.
- **Blocking style:** no effect type, no coloured functions. The request's context carries cancellation everywhere.
- **Fixtures and recorded exchanges** from the Scala server settled every question about the wire format. A side-by-side run
  with 55,000 request pairs afterwards still found nine defects that they did not cover, all with malformed input or
  during an outage.
