# ZIO Backend (`zio-backend`)

| | |
|---|---|
| **Branch** | [`zio-backend`](https://github.com/david-lebl/product-builder/tree/zio-backend) @ `dada046a`, based on `develop` @ `6024fb4a` |
| **Status** | Alternative: complete, all tests green, not merged |
| **Pull requests** | [#306](https://github.com/david-lebl/product-builder/pull/306) (Kyo → ZIO) and [#307](https://github.com/david-lebl/product-builder/pull/307) (JSON via jsoniter-scala, stacked on #306) |
| **Changelogs** (on the branch) | `docs/changelog/2026-12-10-backend-to-zio.md`, `docs/changelog/2026-12-10-json-to-jsoniter.md` |
| **Library findings** | [analysis/zio-ecosystem-findings.md](../../analysis/zio-ecosystem-findings.md) (19 entries) |

## What it is

The whole backend on ZIO-native libraries:
- context cores
- memory and Postgres adapters
- BFF facades
- HTTP routes and servers
- `platform`
- every backend test

Module boundaries, URLs, error semantics and features are the same as on `develop`; `./mill verifyDeps` passes
unchanged. The Kyo UI stays and calls the ZIO facades through **kyo-zio** (`ZIOs.get`).

| Concern | Kyo (`develop`) | `zio-backend` |
|---|---|---|
| Effects | `A < (Async & Abort[E])`, `AtomicRef` | `IO[E, A]` / `UIO[A]`, `Ref`, `Promise`, zio-streams |
| Validation | own `Validation` / `NonEmptyChunk` | `zio.prelude.Validation`, `zio.NonEmptyChunk` |
| JSON | kyo-schema | **jsoniter-scala** (wire, JSONB, browser); zio-schema on the JVM only, describing the JSON for OpenAPI |
| Persistence | kyo-sql native driver | Magnum (`magnumzio`, `magnumpg`) over JDBC + HikariCP |
| HTTP | kyo-http | zio-http Endpoint API, Netty, `OpenAPIGen`, JVM `Client`; `fetch` in the browser |
| Tests | kyo-test, kyo-pod | ZIO Test via `modules/testkit` `ZSpec` (keeps the `"group" - { "case" in … }` layout), Testcontainers |
| Mains | `KyoApp` | `ZIOAppDefault` |
| UI | Kyo UI | Kyo UI, unchanged apart from `ZIOs.get` around facade calls |

## What was achieved

- **Same behaviour, all green:**
  - 394 ZIO Test + 101 kyo-test cases pass, against `develop`'s 487 test cases.
  - `verifyDeps`, scalafmt and all six bundles (`fastLinkJS` and `fullLinkJS`) pass.
  - Not yet done: running the bundles in a browser.
- **Performance** (details in [benchmarks.md](benchmarks.md)):
  - Catalog: 53 k requests/s, +65 % over Kyo, p99 1.4 ms vs 2.2 ms.
  - Quotes: 77 k requests/s, on par with Kyo.
  - Uploads: 2.4× faster.
  - Memory: about 30 % less resident memory under load.
  - Browser bundles: 1–16 % smaller (gzip), except demo-calculator.
  - Costs: `/healthz` is 7 % slower and start-up is 0.7 s slower.
- **OpenAPI**: 0.42 MB with 600 component schemas, instead of 32.8 MB with everything inlined.
- **Bugs found on the way and fixed on the branch.** All of them came from the port itself; `develop` doesn't have them:
  - Two ZIO effects built inside `map` and never run in `StorefrontFacadeLive`: a draft check, and the pending-uploads check at checkout.
  - Two facade calls in the storefront `AppState` lifted as Kyo values and never run.
  - CORS preflights missing lowercase header names.
  - Per-byte upload bodies (37 s for 16 MiB).
  - 500s for malformed path segments on download routes.
- **Guard tests that are new with this stack:**
  - `JsonSchemaContractSpec`: the jsoniter codecs and the OpenAPI Schemas write and read the same JSON for the fixture data.
  - `EndpointCodecsSpec`: no endpoint silently uses zio-http's own JSON codec.
  - A storefront UI test that raced a background quote now waits for it (`state.settled`). `develop` had the same race; it was fixed there together with this document.

## Differences visible from outside

- **JSON wire format:**
  - Enums whose cases are all objects are strings (`"CZK"`, was `{"CZK":{}}`).
  - `None` fields are left out.
  - Empty collections are written.
  
  Clients and servers change together. Stored JSONB documents and Design Studio documents in IndexedDB written by
  the Kyo build may not decode: recreate dev databases with `docker compose down -v`.
- **Over-limit `Expect: 100-continue` uploads** answer `413` (Kyo: `417`).
- **Request bodies that don't decode** answer zio-http's `{"name","message"}`, or HTML without
  `Accept: application/json` (Kyo: `{"status","error"}`).
- **The three file-download routes and `/docs`** are served but not listed in `/openapi.json`.

## Costs and risks

- **Two effect systems in the browser bundles** (Kyo UI + ZIO facades). The kyo-zio bridge is a footgun: a ZIO
  value in a Kyo position compiles and never runs ([Kyo findings #22](../../analysis/kyo-ecosystem-findings.md)).
- **Two JSON descriptions per type** (jsoniter codec + zio-schema Schema), held together by the two guard tests.
- **Slower test run** (29 s vs 23 s) and Docker required for the Postgres suites (Testcontainers, as before Kyo).

## Keeping this alternative alive

`zio-backend` is a snapshot based on `develop` @ `6024fb4a`. To refresh it, merge `develop` into it and port the new
backend code. The UI and domain logic merge cleanly; effect code needs translating, which is easiest by following
the conventions in the branch's `CLAUDE.md` (*ZIO effects (backend)*, *Kyo UI over ZIO facades*, *JSON*). Re-run
[the benchmarks](benchmarks.md) after a refresh that touches hot paths.
