# 2026-12-10 — Backend Rewritten from Kyo to ZIO

**PR:** [#306](https://github.com/david-lebl/product-builder/pull/306)
**Author:** Claude (agent)
**Type:** refactoring

## Summary

The whole backend (context cores, memory and Postgres adapters, BFF facades, HTTP routes, servers, platform and
every backend test) moved from Kyo 1.0.0-RC7 to ZIO-native libraries. The Kyo UI libraries and web bundles stay on
Kyo and call the ZIO facades through kyo-zio. Behaviour is meant to be unchanged; the JSON wire format changed in
details (see *Measured Impact*), and the bugs the new test runs exposed were fixed along the way.

| Concern | Before (Kyo) | After |
|---|---|---|
| Effects | `A < (Async & Abort[E])`, `AtomicRef`, kyo-combinators | `IO[E, A]` / `UIO[A]`, `Ref`, `Promise`, zio-streams |
| Validation | own `mpbuilder.shared.Validation`, own `NonEmptyChunk` | `zio.prelude.Validation`, `zio.NonEmptyChunk` |
| JSON | kyo-schema | zio-schema + zio-schema-json (`modules/json`) |
| Persistence | kyo-sql (native wire driver) | Magnum (`magnumzio`, `magnumpg`) over JDBC + HikariCP |
| HTTP | kyo-http routes/server/client | zio-http Endpoint API, Netty server, `OpenAPIGen`, `Client` |
| Tests | kyo-test, kyo-pod | ZIO Test via `modules/testkit` (`ZSpec`), Testcontainers |
| Mains | `KyoApp` | `ZIOAppDefault` |

## Changes Made

- **build.mill**: ZIO / zio-prelude / zio-schema / zio-http / Magnum / HikariCP / PostgreSQL JDBC / Testcontainers
  dependency sets; Kyo limited to `kyoUiDeps` (+ `kyo-zio`, `kyo-combinators`) and UI tests. Backend test modules
  depend on the new `modules/testkit`, run on `zio.test.sbt.ZTestFramework` and get `dockerTestEnv` (active Docker
  context → `DOCKER_HOST`, so colima works). Every module reads extra scalac flags from `out/scalac-extra`
  (diagnostics only).
- **modules/shared**: `Effects` rewritten for ZIO; own `ByteSize`; `EventBus`, `CachedValue`, `BlobStorage`
  (`ByteStream = ZStream[Any, BlobError, Byte]`), `ContentIngest` on ZIO / ZStream; own `Validation` deleted.
- **modules/testkit** (new): `ZSpec` (nested `"group" - { "case" in … }` layout over `ZIOSpecDefault`, throwing
  `assert` macro showing both sides), `ManualClock`.
- **Context cores, `02-o-memory`, BFF `01-c-core`**: ported to ZIO (`Ref`, `foreachPar` with bounded parallelism,
  `exit` / `foldCauseZIO` where Kyo's `Abort.run[Throwable]` used to catch panics).
- **modules/json**: zio-schema codecs; `JsonSupport` (`validated`, `decimalString`, `stringOpaque`, `keyedMap`,
  `enumByName`, …). `BigDecimal`/`Money` stay JSON strings; discriminated wire types use `@discriminatorName("kind")`.
- **platform**: Magnum `Database` (Hikari, `run` / `tx` / `attempt`, `DbError` with SQLState mapping), JDBC
  `Migrations` (advisory lock + checksums), `SqlColumns`/`SharedColumns` as `DbCodec`s (+ `json[A]`, `textArray`),
  `EnvReader` over ZIO `Config` primitives, blob stores / mail / PDF runners on `attemptBlocking`,
  Testcontainers `PostgresTestSupport`.
- **All `02-o-db` adapters** on Magnum direct style; **02-o-ares** on zio-http `Client` / `fetch`; **02-o-pdf** on
  `acquireReleaseWith` + `attemptBlocking`.
- **api-kernel / `02-i-http`**: zio-http `Endpoint`s with one `Failure[E]` envelope per status, `RouteRegistry`
  (implements and collects endpoints for OpenAPI), `RateLimiter` as a `HandlerAspect`, downloads as plain routes,
  binary part bodies through `ApiServer.octets`.
- **apps/server/{core,prod,dev}**: `ApiHttpServer` (Netty, request streaming disabled with a one-part + 1 MiB
  limit, `Middleware.cors`, `/openapi.json`, `/docs`), `AppServer.run` with scoped background loops, ZIO mains.
- **ui/***: facade calls wrapped in `ZIOs.get`; `ui/shared` `KyoOps` holds the Kyo-side helpers formerly in
  `Effects`; `ui/http-client` facades and transports are ZIO (zio-http `Client` on the JVM, `fetch` in the browser),
  the upload transport stays a Kyo port; `ui/browser` `BrowserBlobStore` implements the ZIO `BlobStorage`;
  `apps/web/*` entrypoints adapted.
- **Docs**: CLAUDE.md, README, `backend-persistence-and-http-api.md` (§8 now *ZIO conventions*),
  `running-the-platform.md`, `troubleshooting.md`, the `platform-and-adapters` skill, CI comment.

## Decisions & Rationale

- **ZIO-native libraries only** (no Tapir, Doobie, Circe): zio-http's Endpoint API gives typed routes plus OpenAPI,
  zio-schema serves both the wire and JSONB, Magnum keeps SQL explicit with a first-class ZIO transactor.
- **The UI stays on Kyo** and bridges at the facade boundary (`ZIOs.get`), so no UI code or test had to be
  rewritten beyond wrapping calls; the Kyo UI rules (drain fiber, `Loaders`) are unchanged.
- **No `ZLayer` wiring**: services keep their plain constructors (`*.make`, `AppAssembly.assemble`), mirroring the
  previous design; only tests use the ZIO environment (`ShowcaseTestEnv`).
- **`ZSpec` veneer** instead of rewriting 450+ test cases into `suite`/`test`/`assertTrue`: the nested layout and
  `assert` reads the same as before, on top of real ZIO Test.
- **`inStream[Chunk[Byte]]` with a custom octet-stream codec** for upload parts, instead of plain routes: the
  endpoint stays typed and documented, without zio-http's per-element body validation.

## Issues Encountered

- **Silent effect drops**: `map` returning a ZIO (nested effect) and ZIO values lifted as Kyo values compile but never
  run. Found with a `-Vprint:typer` scan; fixed two real cases in `StorefrontFacadeLive` (`verifyDrafts`,
  the pending-uploads check in `submitCheckout`) and two in the storefront `AppState`. See troubleshooting.
- **Upload parts took ~37 s for a 16 MiB file on file storage**: zio-http `inStream[Byte]` validates every byte → one-byte chunks →
  one blocking write per byte. Fixed with `ApiServer.octets` (troubleshooting).
- **CORS preflight lacked `Access-Control-Allow-Headers`**: zio-http compares requested headers case-sensitively;
  allowed headers are now listed in both spellings (troubleshooting).
- **Plain download routes answered `500` for a malformed path segment** (e.g. an unknown production-file role):
  zio-http turns a failing path codec on a plain (non-`Endpoint`) route into a defect. They now capture the raw text
  and decode it with `ApiServer.pathSegment` → `400` (troubleshooting; `PlatformE2ESpec` covers it).
- Over-limit `Expect: 100-continue` uploads now get `413` from Netty (Kyo answered `417`); test updated.
- zio-schema quirks (enums with constructor params; `NonEmptyChunk` given order in recursive ADTs), Magnum's
  escape processing in `sql""`, Testcontainers + colima, ZIO Test discovering only `object`s — all in
  troubleshooting.

## Measured Impact (vs `develop` 6024fb4a)

One machine (12-core Apple Silicon, 32 GB, JDK 25), clean checkouts of both commits built one after the other; load
generator (JDK `HttpClient`, HTTP/1.1, 32 connections, 8 s warm-up + 20 s measured) on the same host as the
in-memory dev server (`MemoryMain`). Single build runs, so build times are ±10 %.

| | `develop` (Kyo) | ZIO | Change |
|---|---|---|---|
| Cold `./mill __.compile` | 109 s | 94 s | −14 % |
| `./mill __.test` (after compile) | 23 s, 487 tests | 29 s, 487 tests | +23 % |
| `apps.server.prod.assembly` jar | 124.8 MB (127 jars) | 114.4 MB (143 jars) | −8 % |
| Dev server start → `/healthz` 200 | 1.6 s | 2.3 s | +45 % |
| RSS idle / after load runs | 770–940 / 1 640 MB | 650–670 / 1 160 MB | −20…−30 % |
| `GET /healthz` req/s (p99) | 121 k (0.51 ms) | 112 k (0.62 ms) | −8 % |
| `GET …/catalog` req/s (p99) | 32 k (2.2 ms) | 23 k (4.7 ms) | −28 % |
| `POST …/builder/preset-quote` req/s (p99) | 78 k (0.96 ms) | 64 k (1.20 ms) | −18 % |
| 16 MiB upload over HTTP (best of 5) | 0.18 s (88 MiB/s) | 0.08 s (208 MiB/s) | 2.4× faster |
| `/openapi.json` | 32.8 MB, schemas inlined | 0.42 MB, 600 component schemas | −99 % |
| Documented operations | 137 | 133 (3 plain download routes + `/docs` undocumented) | −4 |

`fullLinkJS` bundles, raw / gzip -9 (the UI bundles link ZIO as well as Kyo now):

| Bundle | `develop` | ZIO |
|---|---|---|
| demo | 8.52 MB / 1.64 MB | 8.30 MB / 1.70 MB |
| demo-calculator | 3.67 MB / 0.84 MB | 3.81 MB / 0.89 MB |
| storefront | 8.19 MB / 1.36 MB | 6.44 MB / 1.30 MB |
| backoffice | 9.23 MB / 1.49 MB | 6.66 MB / 1.33 MB |
| calculator | 5.36 MB / 0.95 MB | 4.48 MB / 0.97 MB |
| studio | 5.25 MB / 1.01 MB | 4.85 MB / 1.09 MB |

Wire format: single-case enums are JSON strings (`"CZK"`, was `{"CZK":{}}`), `None` is `null`, empty collections
are omitted; the catalog response shrank from 66.0 KB to 63.3 KB. Clients and servers change together, so nothing
outside the repository is affected.

## Follow-up Items

- [ ] The OpenAPI document renders streamed request bodies as arrays (zio-http `OpenAPIGen`); post-process to
      `format: binary` if API consumers need it.
- [ ] `GET …/storefront/catalog` serves ~28% fewer requests/s than on `develop` (zio-schema JSON encoding of the
      whole catalog per request); cache the encoded catalog per version if it ever matters.
- [ ] Decode failures of request bodies answer zio-http's `{"name","message"}` (HTML without
      `Accept: application/json`) instead of a JSON envelope; map them to `ApiError` if API consumers need one shape.
- [ ] Smoke-test the static demo and the production bundles in a browser (JVM UI tests and `fastLinkJS` pass, but
      the browser paths through `ZIOs.get` / `fetch` were not run).
- [ ] Recreate local dev databases (`docker compose down -v`): JSONB documents written by kyo-schema may not decode.
