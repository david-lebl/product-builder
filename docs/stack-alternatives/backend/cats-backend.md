# cats-effect Backend (`cats-backend`)

| | |
|---|---|
| **Branch** | [`cats-backend`](https://github.com/david-lebl/product-builder/tree/cats-backend) (= [#314](https://github.com/david-lebl/product-builder/pull/314)'s head), based on `develop` @ `75d16fd9` |
| **Status** | Alternative: complete, all tests green, not merged |
| **Pull requests** | [#314](https://github.com/david-lebl/product-builder/pull/314) (open, not to be merged as is) |
| **Changelog** (on the branch) | [`docs/changelog/2026-12-11-backend-to-cats-effect.md`](https://github.com/david-lebl/product-builder/blob/cats-backend/docs/changelog/2026-12-11-backend-to-cats-effect.md) |
| **Library findings** | [analysis/typelevel-ecosystem-findings.md](../../analysis/typelevel-ecosystem-findings.md) (16 entries) |

## What it is

The whole backend on the Typelevel stack:
- context cores
- memory and Postgres adapters
- BFF facades
- HTTP routes and servers
- `platform`
- every backend test

Module boundaries, URLs, error semantics and features are the same as on `develop`; `./mill verifyDeps` passes
unchanged. The Kyo UI stays and calls the cats-effect facades through a hand-written bridge,
`mpbuilder.ui.shared.Cats` (`Cats.get` / `Cats.run`), because kyo-cats is not published for Kyo 1.0.0-RC7.

| Concern | Kyo (`develop`) | `cats-backend` |
|---|---|---|
| Effects | `A < (Async & Abort[E])`, `AtomicRef` | cats-effect 3 `IO[A]` / `EitherT[IO, E, A]`, `Ref`, `Deferred`, fs2 streams |
| Validation | own `Validation` / `NonEmptyChunk` | unchanged (stack-neutral) |
| JSON | kyo-schema | circe (`ConfiguredCodec`), Tapir `Schema`s for OpenAPI on the JVM |
| Persistence | kyo-sql native driver | Doobie over JDBC + HikariCP |
| HTTP | kyo-http | Tapir endpoints on http4s (Ember server), OpenAPI + Swagger UI from Tapir, Ember client; `fetch` in the browser |
| Config | Kyo `System.Parser` | ciris `ConfigDecoder`s under the same `EnvReader` |
| Tests | kyo-test, kyo-pod | munit via `modules/testkit` `CESpec` (keeps the `"group" - { "case" in … }` layout), cats-effect-testkit `TestControl`, Testcontainers |
| Mains | `KyoApp` | `IOApp` |
| UI | Kyo UI | Kyo UI with `Cats.get` around facade calls (#314); since the follow-up, the `laminar-ui` frontend on `IO` — no Kyo left (see below) |

## What was achieved

- **Same behaviour, all green:**
  - 386 munit + 101 kyo-test cases pass: 487, the same as `develop`. The full `./mill __.test` takes 30 s after
    compiling (Kyo: 22 s, ZIO + jsoniter: 30 s, same session).
  - `verifyDeps`, scalafmt and all six bundles (`fastLinkJS` and `fullLinkJS`) pass.
  - Not yet done: running the bundles in a browser.
- **Wire format unchanged.** circe is configured to write what kyo-schema wrote (enums as `{"Case":{}}`, defaults
  filled in on read, `BigDecimal` as strings), so JSONB documents and Design Studio documents decode as before.
- **OpenAPI** lists all 137 operations, including the three file-download routes (kyo-http and zio-http left
  them out): 0.28 MB with 957 component schemas (Kyo: 32.8 MB inlined; ZIO: 0.42 MB, 133 operations).
- **Performance** (2026-12-11, same session as Kyo and ZIO + jsoniter; details in
  [benchmarks.md](benchmarks.md#session-3-kyo-vs-zio--jsoniter-vs-cats-effect)):

  | | Kyo | ZIO + jsoniter | cats-effect |
  |---|---|---|---|
  | `/healthz` req/s (p99) | **121.1 k** (0.50 ms) | 112.0 k (0.62 ms) | 96.8 k (0.87 ms) |
  | catalog req/s (p99) | 26.1 k (2.78 ms) | **52.6 k** (1.39 ms) | 14.7 k (5.55 ms) |
  | preset quote req/s (p99) | 74.6 k (0.95 ms) | **75.0 k** (0.99 ms) | 52.7 k (1.90 ms) |
  | 16 MiB upload | 84 MiB/s | 206 MiB/s | **220 MiB/s** |
  | start → first `/healthz` | **1.6–1.9 s** | 2.3 s | 1.9 s |
  | RSS idle / after load | 1 000 / 1 850 MB | **360 / 1 250 MB** | 370 / 1 610 MB |
  | prod assembly jar | 124.9 MB | **117.2 MB** | 145.6 MB (177 jars) |

  Uploads and idle memory are as good as ZIO's. JSON-heavy responses are slow: about 70 % of the catalog's CPU time
  is circe building and printing a `Json` tree ([findings #16](../../analysis/typelevel-ecosystem-findings.md)).
- **Browser bundles** (`fullLinkJS`, raw / gzip -9, MB; Kyo and ZIO numbers from [benchmarks.md](benchmarks.md),
  measured in an earlier session):

  | Bundle | Kyo | ZIO + jsoniter | cats-effect |
  |---|---|---|---|
  | demo | 8.52 / 1.64 | 7.86 / 1.59 | 7.68 / **1.56** |
  | demo-calculator | 3.67 / **0.84** | 3.81 / 0.89 | 3.62 / 0.85 |
  | storefront | 8.19 / 1.36 | 5.70 / 1.19 | 5.40 / **1.12** |
  | backoffice | 9.23 / 1.49 | 5.97 / 1.25 | 5.70 / **1.18** |
  | calculator | 5.36 / 0.95 | 3.74 / 0.86 | 3.50 / **0.80** |
  | studio | 5.25 / 1.01 | 4.37 / 1.00 | 4.20 / **0.95** |

- **Bugs found on the way and fixed on the branch** (all from the port itself; `develop` doesn't have them):
  - An effect built inside `map` and never run in `StorefrontFacadeLive.verifyDrafts` (the draft-ownership check),
    caught by `StorefrontFacadeSpec`; a typer-output scan found no other nested effects.
  - Recursive Tapir schemas that hung the first request touching them
    ([findings #2](../../analysis/typelevel-ecosystem-findings.md)).
  - The live HTTP E2E suite hung under the parallel test run: tests called a blocking JDK HTTP client in plain
    `IO`, which starves the Ember sockets polled by that worker ([findings #1](../../analysis/typelevel-ecosystem-findings.md));
    blocking calls in the PDF pipeline moved to `IO.blocking` as well.
  - Refused uploads answered with a connection reset instead of their status, and an upload part that hung for a
    minute ([findings #3, #4, #10](../../analysis/typelevel-ecosystem-findings.md)).
- **Guards that are new with this stack:** `discarded non-Unit value` is a compile error in backend modules.

### Follow-up: the Laminar UI on cats-effect (no Kyo left)

A follow-up on branch `refactor/laminar-cats-effect` (stacked on #314) merges the
[`laminar-ui`](../ui/laminar-ui.md) frontend into this branch and ports its state workflows from Kyo to `IO`
([changelog](../../changelog/2026-12-12-laminar-ui-on-cats-effect.md)). The `Cats` bridge, kyo-ui, kyo-i18n,
kyo-test and every other Kyo artifact are gone; the UI calls the `EitherT[IO, E, A]` facades directly, page and loader
lifetimes are `Resource`s, and the UI suites run on `CESpec` (now cross-compiled) on Node + jsdom.
- **All green:** 492 cases in 65 suites (`./mill __.test`, Postgres and live HTTP suites included; UI: the 101 cases of
  `laminar-ui`), `verifyDeps`, all six bundles with `fullLinkJS`.
- **Smallest bundles so far:** all six 13.5 MB raw / 3.44 MB gzip / 2.61 MB brotli (Laminar on the Kyo backend:
  30.6 / 5.70 / 3.88; Kyo UI: 40.2 / 7.29 / 4.94) — see [ui/comparison.md](../ui/comparison.md).
- **Guards:** `discarded non-Unit value` is an error in UI modules too; `onClick.run` / `runWith` / `Run.fork` reject a
  nested `IO[IO[…]]` at compile time (three such handlers were found and fixed); `CESpec` fails a test body that yields
  an effect.

## Benefits

- One mainstream, stable (1.x / 3.x) ecosystem with many maintainers; http4s, Doobie and Tapir are widely deployed.
- Tapir describes every route once for both the server and the OpenAPI document, download routes included.
- The smallest browser bundles of the three backends (cats-effect is small when linked).
- Typed errors stay explicit in signatures (`EitherT[IO, E, A]`), as with Kyo's `Abort[E]`.

## Differences visible from outside

- **Over-limit `Expect: 100-continue` uploads** answer `413` (Kyo: `417`), as on `zio-backend`.
- **Request bodies that don't decode** answer Tapir's plain-text `400` (Kyo: `{"status","error"}`).
- **Absent `Option` fields** are written as `null` (kyo-schema omits them); both forms decode on every side.
- **OpenAPI**: the six recursive rule predicate types and the recursive error lists are described as plain objects;
  error envelopes are one output whose status depends on the error.

## Costs and risks

- **Two effect systems in the browser bundles** (Kyo UI + cats-effect facades), bridged by our own `Cats` object
  instead of a maintained library. An `IO` in a Kyo position compiles and never runs. (Resolved by the Laminar
  follow-up above: one effect system, no bridge.)
- **`EitherT` everywhere**: more syntax than Kyo's `Abort` (`.liftE`, `EitherT.liftF`, `.value`) and an allocation per
  step; cats-mtl was considered and rejected ([findings #14](../../analysis/typelevel-ecosystem-findings.md)).
- **JSON throughput**: circe makes the catalog 44 % slower than Kyo and 3.6× slower than ZIO + jsoniter. Moving the
  HTTP codecs to jsoniter-scala (keeping circe for JSONB) would be the fix, as a `cats-backend` follow-up.
- **The largest server jar** (145.6 MB, 177 jars: http4s, Tapir, Doobie, circe and their dependencies).
- **Three descriptions per wire type** on the JVM: circe codec, Tapir schema (generated, 272), and the domain type.
- **Ember defaults need care** for uploads (chunked client bodies, connection close on unread bodies, timeouts).
- Docker required for the Postgres suites (Testcontainers), as on `zio-backend`.

## Keeping this alternative alive

`cats-backend` is a snapshot based on `develop` @ `75d16fd9`. To refresh it, merge `develop` into it and port the new
backend code, following the branch's `CLAUDE.md` (*cats-effect (backend)*, *Laminar UI on cats-effect*). Kyo `map`
flattens effects and cats-effect's does not, so every ported `map` that returns an effect must become `flatMap`;
and Kyo's `AtomicRef.modify` returns `(result, state)` where cats-effect's `Ref.modify` expects `(state, result)`.
Re-run [the benchmarks](benchmarks.md) after a refresh that touches hot paths.
