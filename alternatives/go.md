# Go (`go`)

| | |
|---|---|
| **Branch** | [`go`](https://github.com/david-lebl/product-builder/tree/go), in the `go/` folder on top of `zio` |
| **Scope** | Backend only, without PDF rendering; serves the unchanged Scala.js frontend |
| **Pull requests** | [#414](https://github.com/david-lebl/product-builder/pull/414) |
| **Findings** | [Go](findings/go-ecosystem-findings.md) |

## Stack

One Go 1.27 module with a package per bounded context, covering all contexts, both APIs and the server.

| Concern | Library |
|---|---|
| Concurrency | Goroutines and `context`; blocking code throughout |
| JSON | `encoding/json/v2` with an own strict check on top, matching jsoniter-scala |
| Database | pgx 5; reuses the Scala SQL migrations unchanged |
| HTTP | `net/http`; `/openapi.json` is a static copy exported from Scala |
| Decimals | apd 3 |
| Files and mail | Local files or GCS over REST, `net/smtp` |
| Tests | `testing`, a PostgreSQL container, fixtures and HTTP exchanges recorded from Scala |

## Strengths

- Second only to Rust in quotes and memory, and it starts just as fast.
- Uploads as fast as TypeScript, more than twice as fast as every other stack.
- The shortest build of the compiled stacks, about 4 s from nothing, and a test suite that takes seconds, PostgreSQL
  included.
- An 18 MB binary, the smallest of the native ones, with only two libraries at run time (pgx and apd).
- Plain blocking code: no effect type and no async functions.

## Weaknesses

- Two languages to maintain: the frontend and the browser demo still need the Scala domain code, so every domain change is
  made twice.
- Catalog throughput is about half of Rust's and 60 % of ZIO's: nearly all of the time in the handler goes into
  encoding JSON with `encoding/json/v2`.
- No sum types: enums with data need several declarations each, and the compiler does not check that all cases are handled
  ([#3](findings/go-ecosystem-findings.md)).
- Missing or `null` fields are accepted silently unless the application checks them
  ([#2](findings/go-ecosystem-findings.md)), and nothing has a timeout by default
  ([#4](findings/go-ecosystem-findings.md)).
- PDF rendering is a stub, and the OpenAPI document has to be exported from Scala again after route changes.

## Differences visible from outside

- Same JSON as `zio`.
- Stricter with unusual requests: an explicit `null` for a field with a default value, duplicate JSON names and decimals of
  more than 60 digits get a `400`.
- Database statements have a 30 s deadline, and a shutdown aborts requests that still run after 15 s.

## Parity

Fixtures for 394 types and 391 recorded HTTP exchanges match, and Scala's own end-to-end test (`PlatformE2ESpec`) passes
against the Go server.

## Maintenance

After a change in the Scala domain or API, export the fixtures again on the `rust` branch and copy them (see
`go/fixtures/README.md`), update the Go packages
and check both sides:

```bash
go vet ./... && go test -race ./...          # in go/, Docker must run
(cd go && go build -o ../out/mp-server ./cmd/mp-server)
GO_SERVER_BIN=$PWD/out/mp-server ./mill apps.server.dev.test.testOnly mpbuilder.app.dev.PlatformE2ESpec
```
