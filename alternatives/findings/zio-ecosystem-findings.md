# ZIO Ecosystem Findings — Bugs, Gaps & Upstream Suggestions

> Gathered while porting the whole platform (9 bounded contexts, 2 BFFs, ~133 HTTP operations, PostgreSQL
> persistence, browser SPAs and Design Studio) from Kyo to **ZIO 2 + Laminar 17** — first the backend (#306), then
> JSON from zio-schema to jsoniter-scala (#307), then the frontend from Kyo UI to Laminar + ZIO (#322, removing Kyo
> completely). The full-stack result lives on the [`zio`](../zio.md) branch. Counterpart of
> [kyo-ecosystem-findings.md](kyo-ecosystem-findings.md), [typelevel-ecosystem-findings.md](typelevel-ecosystem-findings.md)
> and [laminar-ecosystem-findings.md](laminar-ecosystem-findings.md). Purpose: material for upstream issues and PRs.

**Environment:** ZIO 2.1.27 (+ `zio-streams`), zio-prelude 1.0.0-RC49, zio-schema 1.9.2 (+ `zio-schema-json`,
`zio-schema-derivation`), zio-http 3.12.0 (Netty), Magnum 2.0.0 (`magnumzio`, `magnumpg`), HikariCP 7.1.0,
PostgreSQL JDBC 42.7.15, Testcontainers 1.21.4, jsoniter-scala 2.43.0, Laminar 17.2.1 (UI, Node 24 + jsdom 26.1.0),
`scalajs-dom` 2.8.1, `scalajs-java-securerandom` 1.0.0, Scala 3.9.0, Scala.js 1.22.0, JDK 25, Mill 1.1.3, macOS arm64
with colima, PostgreSQL 17. (`kyo-zio` 1.0.0-RC7 was used only in the intermediate #306/#307 snapshot and removed in #322.)

Tags as in the Kyo document: **Bug** (wrong behaviour), **Footgun** (correct by the rules but easy to get silently
wrong), **Gap** (missing capability we worked around), **Perf**, **DX** (friction). "Verified" means reproduced in
isolation, caught by a failing test, or read in the library sources.

## Summary

| # | Library | Kind | Finding | Impact |
|---|---|---|---|---|
| 1 | zio-http | **Perf / Footgun** | `inStream[Byte]` validates the body byte by byte → one-byte chunks (16 MiB upload: 37 s) | High |
| 2 | zio-http | **Bug** | `Middleware.cors` matches `Access-Control-Request-Headers` case-sensitively; browsers send lowercase | High |
| 3 | zio-http | **Bug?** | A failing path codec on a plain `Routes` route is a defect (500 + ERROR log); on an `Endpoint` it is a 400 | Medium |
| 4 | zio-http | **Footgun** | A missing custom body codec silently falls back to the Schema-based codec (implicit scope) | Medium |
| 5 | zio-http | **DX** | Body decode failures answer an HTML page unless `Accept: application/json`, outside any typed error | Low |
| 6 | zio-http | **Gap** | OpenAPI: streamed binary bodies render as arrays; the default byte codec is `application/x-bdoc` | Low |
| 7 | zio-http | **DX** | `HttpCodec.error` only takes a `Schema`, not an `HttpContentCodec` | Low |
| 8 | zio-schema-json | **Bug** | Singleton-case enum with constructor parameters encodes as an object but decodes as a string | Medium |
| 9 | zio-schema | **DX** | Recursive ADT through `NonEmptyChunk[Self]`: given order matters, forward-reference error | Low |
| 10 | zio-schema-json | **DX** | `None` written as `null`; empty collections omitted only for fields with a default | Low |
| 11 | zio-schema-json | **Perf** | Encoding a 64 KB catalog per request: −28 % throughput vs kyo-schema, 2× slower than jsoniter | Medium |
| 12 | jsoniter-scala | **Footgun** | A nested type without its own `given` is derived with the enclosing type's config | Medium |
| 13 | jsoniter-scala | **Footgun** | Opaque types are dealiased by default: a missing `given` silently bypasses the smart constructor | Medium |
| 14 | jsoniter-scala | **DX** | `make` configs are compile-time literals; no generic `List[A]` / `Map[K, V]` codecs | Low |
| 15 | ZIO core | **Footgun** | `.map(_ => otherZio)` nests the effect, which never runs; `-Wvalue-discard` doesn't see it | High |
| 16 | ZIO core | **DX** | `.orDie` needs `E <: Throwable`; domain-error ADTs need `orDieWith` | Low |
| 17 | ZIO Test | **Footgun** | The sbt framework discovers only `object`s: a `class` spec silently runs nothing | Low |
| 18 | Magnum | **Footgun** | `sql"…"` processes escape sequences: `'\s+'` reaches PostgreSQL as `'s+'` | Low |
| 19 | Testcontainers | **DX** | Doesn't follow the active Docker context (colima): "Could not find a valid Docker environment" | Low |
| 20 | Scala.js + Kyo removal | **Gap** | `UUID.randomUUID` needs `java.security.SecureRandom`, which only links with `scalajs-java-securerandom` (Kyo had pulled it in transitively) | Low |
| 21 | ZIO (Scala.js) + Laminar | **DX** | Forking a ZIO fiber from a DOM event runs after the event, so controlled inputs lag and lose the caret; needs a synchronous prefix helper | Medium |

What worked well is listed at the end.

---

## 1. zio-http: `inStream[Byte]` handles bodies byte by byte — **Perf / Footgun** (verified in source)

`Endpoint(...).inStream[Byte]` is the obvious way to receive a raw upload. zio-http's `BodyCodec.Multiple` validates
a streamed body element by element (`ZPipeline.mapZIO(validate)`), so for `Byte` every byte becomes its own effect
and its own one-element chunk. A sink that writes per chunk (our `LocalFileBlobStorage`) then made one blocking
write per byte. A 16 MiB upload took ~37 s; a thread dump showed a `zio-default-blocking` thread spinning in
`FiberRuntime.runLoop`.

**Workaround:** a custom `HttpContentCodec[Chunk[Byte]]` for `application/octet-stream` whose `streamDecoder` is
`ZPipeline.identity[Byte].chunks`, declared as `.inStream[Chunk[Byte]](using octets, summon)` and flattened in the
handler. Uploads then ran at ~205 MiB/s, 2.4× faster than kyo-http.
**Suggestion:** validate per chunk (or skip validation when the schema has none), and document `Byte` streams.

## 2. zio-http: case-sensitive CORS header matching — **Bug** (verified, E2E test)

`Middleware.cors` answers a preflight with the intersection of `Access-Control-Request-Headers` and the configured
allowed headers, compared case-sensitively. Browsers send the requested names lowercased (`content-type,
authorization`), so with `Content-Type`, `Authorization` configured the preflight answers 2xx **without**
`Access-Control-Allow-Headers` and every authenticated cross-origin request fails in the browser. Header names
are case-insensitive (RFC 9110 §5.1).

**Workaround:** list every allowed header in both spellings. **Suggestion:** compare case-insensitively.

## 3. zio-http: path decoding failures on plain routes are defects — **Bug?** (verified)

`Routes(Method.GET / "files" / PathCodec.string("x").transformOrFailLeft(...) -> handler(...))` with a value that
fails to decode answers `500` with an empty body and logs `Unhandled exception in request handler …
RuntimeException: unknown value 'y'`. The same codec on an `Endpoint` answers `400`.

**Workaround:** capture `PathCodec.string` and decode inside the handler (`ApiServer.pathSegment`).
**Suggestion:** treat a failed path decode on a plain route as "no match" (404) or `400`, never a defect.

## 4. zio-http: silent fallback to the Schema-based codec — **Footgun** (verified by a mutation test)

`.in[A]` / `.out[A]` take an implicit `HttpContentCodec[A]`; `HttpContentCodec.fromSchema` sits in implicit scope.
We provide our own (jsoniter-backed) codec as a lexical `given` that needs a `JsonValueCodec[A]` and a `Schema[A]`.
If the codec for a body type is missing, or a route file forgets the import, the lexical candidate fails and the
compiler quietly picks `fromSchema`. Everything compiles and works, just with a different JSON implementation.

**Workaround:** `EndpointCodecsSpec` walks every documented endpoint's codec tree and checks the binary codec class;
it fails when the import is removed. **Suggestion:** an opt-out of the implicit-scope fallback, or a way to set the
JSON codec factory once per `Routes`/server.

## 5. zio-http: codec errors bypass typed errors and default to HTML — **DX** (verified)

A request body that fails to decode answers `400` with an HTML page ("Codec Error … MalformedBody") unless the client
sends `Accept: application/json`, in which case the body is `{"name": "MalformedBody", "message": …}`. Neither goes
through the endpoint's declared error type, so clients see two error shapes.
**Suggestion:** default to JSON for JSON endpoints, and allow mapping codec errors into the endpoint's error codec.

## 6. zio-http OpenAPI: binary streams — **Gap** (verified)

The default codec for `inStream[Byte]` is documented as `application/x-bdoc`. With an explicit octet-stream codec
the media type is right, but `OpenAPIGen` still renders the streamed body as an array instead of
`type: string, format: binary`. Cosmetic, but generated clients get it wrong.

## 7. `HttpCodec.error` only takes a `Schema` — **DX**

`HttpCodec.error[A](status)(using Schema[A])` builds its content codec from the Schema, so a custom JSON codec
needs `HttpCodec.content[A]("error-response")(using codec) ++ HttpCodec.status(status)`.
**Suggestion:** an overload taking `HttpContentCodec[A]`.

## 8. zio-schema-json: enums with constructor parameters — **Bug** (verified)

```scala
enum OrderPriority(val rank: Int):
  case Normal extends OrderPriority(0)
  case Rush   extends OrderPriority(1)
```

With `DeriveSchema.gen`, the encoder writes `{"Rush": {}}` and the decoder expects `"Rush"`, so the value does not
round-trip. Plain singleton enums (no constructor parameters) work.
**Workaround:** a `Schema[String].transformOrFail` by case name (`SchemaSupport.enumByName`).

## 9. zio-schema derivation: recursive ADTs through `NonEmptyChunk` — **DX**

An error enum with a case `Invalid(errors: NonEmptyChunk[CatalogError])` needs a named
`given Schema[NonEmptyChunk[CatalogError]] = Schema.nonEmptyChunk(using Schema.defer(catalogErrorSchema))` declared
*before* the enum's own given, or derivation fails with a forward-reference error.

## 10. zio-schema-json format details — **DX**

`None` fields are written as `null`. Empty collections are left out only when the field has a default value, and
written (`[]`) otherwise. Both are legal, but the rule is undocumented; we found it only by comparing encoders
field by field.

## 11. zio-schema-json throughput — **Perf** (measured, not profiled)

On the same server, `GET /storefront/catalog` (64 KB JSON, encoded per request) served 23–27 k requests/s with
zio-schema-json vs 26–32 k with kyo-schema and 53 k with jsoniter-scala (p99 4.0 ms → 1.4 ms). Quotes (5 KB) went from
64 k to 75–77 k requests/s. See [benchmarks](../benchmarks.md).

## 12. jsoniter-scala: nested types inherit the enclosing config — **Footgun** (verified by a contract test)

`JsonCodecMaker.make[A](config)` uses an implicit codec for a nested type if one exists, otherwise it derives the
nested type inline **with `A`'s config**. To match zio-schema's format we pick the config per type (all-object enums
→ strings, other sums → `{"Case": {}}` via `circeLikeObjectEncoding`), so a nested enum without its own `given`
silently got the wrong encoding. 60 nested enums needed explicit givens.

## 13. jsoniter-scala: opaque types are dealiased — **Footgun** (verified in source)

The macro dealiases opaque types (`opaqueDealias`). If a validated opaque type (`EmailAddress`, ids) has no
`given` in scope, its codec is derived from the underlying `String` and **no validation runs on decode**. Nothing
warns.
**Suggestion:** a config flag to reject opaque types without an implicit codec.

## 14. jsoniter-scala: compile-time configs, no generic collection codecs — **DX**

`make`'s config must be a compile-time literal ("fails to compile if its configuration depends on code from the
same compilation module"), so it can't come from a shared `val`. We used `inline` helpers, and a `summonFrom` on
the `Mirror` so the config choice constant-folds. Top-level `List[A]` / `Map[K, V]` bodies each need their own
`make`, and auto-named givens of such types clash through `export`, so they have to be named.

## 15. ZIO: nested effects from `map` never run — **Footgun** (verified, two real bugs)

`facade.verify(x).map(_ => repo.save(y))` has type `ZIO[R, E, ZIO[R, E, Unit]]`. The inner effect is a returned
value and never runs. `-Wvalue-discard` doesn't flag it, because nothing is discarded. It caused two real bugs in
`StorefrontFacadeLive` during the port (a draft check and the pending-uploads check at checkout).

**Workaround:** a `-Vprint:typer` scan for `ZIO[…, ZIO[` after compiling (see `docs/guides/troubleshooting.md`). In
the Laminar UI (#322), `.run` / `.runWith` event-handler helpers strictly require `UIO[Unit]`, which caught several
nested-effect handlers ported from Kyo's auto-flattening `map` and prevents new ones at compile time.
**Suggestion:** a lint/warning for `map` whose result type is itself a `ZIO`.

## 16. ZIO: `.orDie` needs a `Throwable` error — **DX**

`orDie` requires `E <:< Throwable`; with domain-error ADTs it is `orDieWith(e => new RuntimeException(e.toString))`
everywhere, so we added an `.orDieAny` extension.

## 17. ZIO Test discovers only `object`s — **Footgun**

`ZTestFramework` ignores `class XSpec extends ZIOSpecDefault`, and the run reports no tests rather than an error.

## 18. Magnum: `sql"…"` processes escapes — **Footgun** (verified)

The interpolator behaves like `s""` for escape sequences, so `regexp_replace(col, '\s+', ' ')` must be written
`'\\s+'`.

## 19. Testcontainers ignores the active Docker context — **DX**

With colima (or any non-default context), Testcontainers fails although `docker ps` works. The build reads
`docker context inspect` and passes `DOCKER_HOST` + `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE` to the test JVMs.

## 20. `SecureRandom` on Scala.js once Kyo is gone — **Gap** (linking error)

`UUID.randomUUID()` (order access keys in the cross-compiled ordering core) refers to `java.security.SecureRandom`,
which Scala.js only links when `org.scala-js::scalajs-java-securerandom` is on the classpath. Kyo's Scala.js artifacts
pulled it in transitively, so the intermediate ZIO backend + Kyo UI build didn't notice; removing Kyo from the UI (#322)
broke Scala.js linking. (Hit identically on `cats` in #319.)
**Workaround:** add `org.scala-js:scalajs-java-securerandom_sjs1_2.13:1.0.0` to `backendJsExtraDeps`.

## 21. ZIO on Scala.js: running UI state updates inside the DOM event — **DX**

Laminar event handlers run synchronously; forking a ZIO fiber from `onInput` / `onClick` runs on a later JS turn,
causing controlled `<input>` elements to re-render with the old value first and jump the caret (same class of issue as
[Laminar #6](laminar-ecosystem-findings.md) and [Typelevel #17](typelevel-ecosystem-findings.md)).
**Workaround:** `UiRuntime` in `ui/kit` runs synchronous state prefixes immediately inside the DOM event and forks only
asynchronous work onto tracked daemon fibers (exposing `idle` for tests), while keeping the entire reactive + task
bridge in `ui/kit` to 308 lines (`VarRef`, `UiRuntime`, `Loaders`).

---

## What worked well (worth telling upstream)

- **zio-http's Endpoint API**: typed routes, per-status error envelopes via `HttpCodec.enumeration`, and an
  OpenAPI document with `components` (0.42 MB vs kyo-http's 32.8 MB of inlined schemas).
- **Uploads and memory**: 2.4× kyo-http's upload throughput once #1 is avoided, and 30 % less resident memory under load.
- **Magnum**: direct-style SQL with `DbCodec` derivation and a first-class ZIO transactor kept the relational
  adapters short.
- **zio-prelude `Validation`** and `zio.NonEmptyChunk` replaced two hand-written types.
- **jsoniter-scala**: twice the catalog throughput of zio-schema-json and smaller browser bundles, with zio-schema kept
  on the JVM to describe the same JSON for OpenAPI.
- **ZIO + Laminar on Scala.js**: once Kyo was removed completely (#322), `ui/kit`'s reactive bridge shrank to 308 lines
  (`VarRef`, `UiRuntime`, `Loaders`), all six `fullLinkJS` bundles dropped by 50 % gzip vs Kyo (7.29 → 3.65 MB), clean
  UI compile dropped to 43.7 s, and cross-compiled `ZSpec` runs the same test DSL on both JVM and Node + jsdom.
- **ZIO Test + Testcontainers**: reliable fresh-database-per-test contract specs.
