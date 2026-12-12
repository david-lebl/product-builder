# Typelevel Ecosystem Findings: Bugs, Gaps & Upstream Suggestions

> Gathered while porting the whole platform (9 bounded contexts, 2 BFFs, 137 HTTP operations, PostgreSQL
> persistence, browser SPAs and Design Studio) from Kyo to **cats-effect 3 + Tapir + Laminar 17** — first the backend
> (#314), then Laminar UI on cats-effect (#319, removing Kyo completely, entries #17–#20), then shared cross-compiled
> Tapir endpoint definitions between backend routes and frontend HTTP clients (#321, entries #21–#22). The full-stack
> result lives on the [`cats`](../cats.md) branch. Counterpart of
> [kyo-ecosystem-findings.md](kyo-ecosystem-findings.md), [zio-ecosystem-findings.md](zio-ecosystem-findings.md) and
> [laminar-ecosystem-findings.md](laminar-ecosystem-findings.md). Purpose: material for upstream issues and PRs.

**Environment:** cats-effect 3.7.1 (+ cats-effect-testkit), cats-core 2.13.0, fs2 3.15.0, circe 0.14.17
(`circe-generic` `ConfiguredCodec`), Doobie 1.0.0-RC12 (+ `doobie-hikari`, `doobie-postgres`), http4s 0.23.39
(Ember server and client), Tapir 1.14.2 (`tapir-core`, `tapir-http4s-server`, `tapir-json-circe`, `tapir-openapi-docs`,
`tapir-swagger-ui-bundle`, `tapir-sttp-client4`), sttp4 4.1.3 (`http4s-backend`, `cats` `FetchCatsBackend`),
apispec `openapi-circe` 0.12.1, ciris 3.15.2, log4cats 2.8.0, munit 1.3.6, Testcontainers 2.0.3, Laminar 17.2.1
(UI, Node 22+/24 + jsdom 26.1.0), `scalajs-java-securerandom` 1.0.0, Scala 3.9.0, Scala.js 1.23.0, JDK 25, Mill 1.1.3,
macOS arm64 with colima, PostgreSQL 17.

Tags as in the other documents: **Bug** (wrong behaviour), **Footgun** (correct by the rules but easy to get silently
wrong), **Gap** (missing capability we worked around), **Perf**, **DX** (friction). "Verified" means reproduced in
isolation, caught by a failing or hanging test, or read in the library sources.

## Summary

| # | Library | Kind | Finding | Impact |
|---|---|---|---|---|
| 1 | cats-effect + fs2-io | **Footgun** | A blocking call in plain `IO(…)` can starve the sockets registered on that worker's poller: a server stops answering, depending on scheduling | High |
| 2 | Scala 3 + Tapir | **Footgun** | A recursive `lazy given Schema` (derived through its own field) deadlocks on first use: the thread parks, no error | High |
| 3 | http4s Ember client | **Footgun** | `withBodyStream` sends `Transfer-Encoding: chunked`; a server that answers early leaves the request hanging until the idle timeout | High |
| 4 | http4s Ember server | **Footgun** | Answering without reading the request body closes the connection: the client sees a reset instead of the response | Medium |
| 5 | cats-effect | **Footgun** | `.map(_ => io)` nests the effect, which never runs; `-Wvalue-discard` doesn't see it | High |
| 6 | Tapir | **DX** | `Schema.derived` fails ("does not match Derived") when a field's Schema comes from a user `given` with context bounds | Medium |
| 7 | Tapir | **DX** | Body decode failures answer Tapir's plain-text `400`, outside the endpoint's error output | Low |
| 8 | circe | **DX** | `ConfiguredCodec.derived` does not derive nested types: every nested case class / enum needs its own `given` | Medium |
| 9 | circe | **DX** | No `Codec[String]` (only `Encoder` + `Decoder`), so `using Codec[A]` helpers don't work for primitives | Low |
| 10 | http4s Ember server | **DX** | The request body is single-use; draining "the rest" of a partly read body needs your own byte counter | Low |
| 11 | Kyo ↔ cats-effect | **Gap** | No `kyo-cats` published for Kyo 1.0.0-RC7; the UI bridge is hand-written | Medium |
| 12 | cats-effect (Scala.js) | **Gap** | `IO.realTimeInstant` is JVM-only; cross-compiled code uses `IO.realTime` | Low |
| 13 | Testcontainers 2.x | **DX** | `PostgreSQLContainer` moved package and artifact; colima still needs `DOCKER_HOST` | Low |
| 14 | cats-mtl | **DX** | `Raise`/`Handle` capabilities need context-function receivers, which extension methods can't take | Low |
| 15 | munit | **DX** | Flat test names only; the nested `"group" - { "case" in … }` layout of the other stacks needs a wrapper | Low |
| 16 | circe + Tapir | **Perf** | Responses are encoded through a `Json` tree, a `String` and a UTF-8 copy; absent `Option`s are printed as `null`. The 66 KB catalog runs at 56 % of kyo-schema's and 28 % of jsoniter-scala's throughput | Medium |
| 17 | cats-effect (Scala.js) | **DX** | `unsafeRunAndForget` from a DOM event starts on the next macrotask; a handler that sets UI state needs `syncStep` to apply it inside the event | Medium |
| 18 | Scala.js + Kyo removal | **Gap** | `UUID.randomUUID` needs `java.security.SecureRandom`, which only links with `scalajs-java-securerandom` (Kyo had pulled it in transitively) | Low |
| 19 | cats-effect `Ref` | **Footgun** | `modify` returns `(newState, result)`; Kyo's `AtomicRef`-style code ported as `(result, newState)` still compiles when both have the same type | Medium |
| 20 | `scala.concurrent.duration` + Laminar | **DX** | `import scala.concurrent.duration.*` brings a `span` value that makes Laminar's `span(…)` ambiguous | Low |
| 21 | Tapir (Scala.js) | **DX** | `tapir-core_sjs1_3:1.14.2` requires Scala.js 1.23.0; cross-compiled endpoints still require `Schema[A]` in scope on JS even when only the client interpreter runs | Medium |
| 22 | Tapir + sttp4 (Scala.js) | **Perf** | Interpreting shared endpoints with `tapir-sttp-client4` + `FetchCatsBackend` adds ~+70 KB gzip per HTTP browser bundle (+0.29 MB across four HTTP bundles) | Low |

What worked well is listed at the end.

---

## 1. Blocking a compute worker starves its sockets — **Footgun** (verified: thread dump, hang under load)

Since cats-effect 3.6 the work-stealing pool polls I/O itself: fs2-io sockets (and so Ember's server connections)
register with the poller of one worker thread, which polls between fibers. A blocking call made in plain `IO { … }`
(in our case a test calling the JDK `HttpClient.send` against the Ember server under test) parks that worker, and every
socket registered on its poller stops making progress, even though the other workers are idle. Work stealing moves
fibers, not poller registrations. The live HTTP E2E suite passed alone and hung forever under the parallel
`./mill __.test` run: the thread dump showed one `io-compute` thread in `HttpClientImpl.send`, all others parked, and the
server never answered. Before 3.6 the same mistake only cost throughput.

**Workaround:** every blocking call in `IO.blocking` (test HTTP clients, `Files.*`, process probes, SMTP test
server waits). **Suggestion:** make the starvation checker (`cpuStarvationCheck`) or a debug mode warn when a worker
with registered I/O hasn't polled for a while, and call out the I/O consequence in the `IO.blocking` docs.

## 2. Recursive Tapir schemas deadlock on first use — **Footgun** (verified, hanging test)

`CatalogError` has a case holding `NonEmptyChunk[CatalogError]`; six rule predicate types are recursive too. Written
the natural way,

```scala
given catalogErrorSchema: Schema[CatalogError] = Schema.derived
```

compiles, and the first request touching an endpoint that mentions the type **hangs forever**: Scala 3 compiles the
given to a `lazy val`, derivation reaches the same given while initialising it, and the second access waits on the
initialisation lock held by the same evaluation. No exception, no log line; a thread dump shows the request fiber's
carrier thread parked in `LazyVals$.objCAS`/`wait`. The test suite only timed out.

**Workaround:** recursive types get a non-derived schema (`Schema.anyObject` with a name), so the OpenAPI document
describes them as plain objects; `NonEmptyChunk[CatalogError]` gets its own named given.
**Suggestion (Tapir):** a `Schema.derivedRecursive` / `Schema.defer` that breaks the cycle with a `SRef`, and a note
in the derivation docs. **Suggestion (Scala 3):** detect a lazy given re-entering itself on the same thread and
throw, as Scala 2's `lazy val` cycle did with a `StackOverflowError`.

## 3. Ember client sends streamed bodies chunked — **Footgun** (verified, E2E test)

`Request[IO](PUT, uri).withBodyStream(fs2.Stream.chunk(Chunk.array(bytes)))` is sent with
`Transfer-Encoding: chunked` and no `Content-Length`, even though the size is known. Our upload route refuses an
unsupported file after reading its first bytes and drains the rest by `Content-Length`; with a chunked body there is
nothing to drain by, and the client waited for a response until `idleConnectionTime` (1 minute), then retried. A
browser (`fetch`/`XMLHttpRequest` with an `ArrayBuffer`) always sends `Content-Length`.

**Workaround:** `withEntity(bytes)` (sized) instead of `withBodyStream`. Also: Ember logs a warning when `timeout >=
idleConnectionTime`, and the defaults (`timeout` 45 s, idle 60 s) don't suit long uploads; we set 10 / 11 minutes.
**Suggestion:** document that `withBodyStream` means chunked, or a `withBodyStream(stream, length)` overload.

## 4. Ember server closes the connection when the request body is not read — **Footgun** (verified)

A route that answers `413`/`422` before reading the request body (an over-limit or refused upload) makes Ember close
the connection after writing the response. A client that is still sending the body (every HTTP client does, unless
it waits for `100-continue`) gets `Connection reset` instead of the status, so the UI showed "network error" instead
of "file too large". Correct per RFC 9112 §9.6 for a server that won't read the body, but surprising as a default.

**Workaround:** `ApiServer.consumingBody` drains up to a bound (`maxDiscarded`) after an early refusal before
answering; the over-limit check on `Content-Length` answers `413` before any body is sent.
**Suggestion:** an Ember option to drain small unread bodies (as Netty-based servers do), or a log line explaining the
close.

## 5. Nested effects in `map` never run — **Footgun** (caught by a test)

As with ZIO ([ZIO findings #15](zio-ecosystem-findings.md)): Kyo's `map` flattens a returned effect, so a mechanical
port of `x.map(v => check(v))` to cats-effect compiles to `IO[IO[Unit]]` or `EitherT[IO, E, IO[Unit]]` and the inner
check silently never runs. In a `Unit`-returning position `-Wvalue-discard` doesn't help, because the outer value *is*
used. One case slipped through (`StorefrontFacadeLive.verifyDrafts`: the draft-ownership check) and was caught by
`StorefrontFacadeSpec`.

**Workaround:** scan the typer output (`-Vprint:typer`) for `.map[IO[` / `.map[EitherT[`, and make `discarded non-Unit
value` an error in backend modules. The UI port (#319) hit it again (three `onClick.run(save.map(ok => close))` handlers
whose `close` never ran): the kit's `run` / `runWith` / `Run.fork` now take `IO[A]` with `NotGiven[A <:< IO[?]]`, so a
nested effect in a handler doesn't compile, and `CESpec` fails a test whose body yields an effect. **Suggestion:** a
cats-effect (or Scala) lint for `F[F[_]]` results of `map`, like WartRemover's, shipped as a scalac plugin.

## 6. Tapir `Schema.derived` through user givens with context bounds — **DX** (verified)

With circe codecs written as `given [A: Encoder: Decoder]: Codec[NonEmptyChunk[A]]` and matching schema givens
`given [A: Schema]: Schema[NonEmptyChunk[A]]`, automatic derivation of an enclosing case class failed with
`schemaForCaseClass … does not match Derived[…]`: Magnolia's auto-derivation doesn't compose with user givens that
need further implicit search.

**Workaround:** semi-automatic derivation, one `given Schema[X] = Schema.derived` per type that has a codec
(272 of them, generated next to the codecs in `ApiSchemas` / `*ApiSchemas`). **Suggestion:** a clearer error that
names the missing given, as circe's `ConfiguredCodec` does.

## 7. Tapir decode failures bypass the error output — **DX**

A body that fails to decode answers `400` with Tapir's plain-text message from the default `DecodeFailureHandler`,
not the endpoint's JSON `ApiError` envelope. Customisable (`DecodeFailureHandler` / `ServerOptions`), but every
other stack in this repo answered JSON by default. Not customised on the branch; recorded as a wire difference.

## 8. circe `ConfiguredCodec` doesn't derive nested types — **DX**

`given Codec[ProductCatalog] = ConfiguredCodec.derived` fails until every nested case class and enum in it has its own
`given` (unlike jsoniter-scala, which derives nested types inline, or circe's own `deriveConfiguredCodec` in Scala 2
with `generic.auto`). The domain has ~270 types reachable from the wire; we added the missing givens with a script.
Two types with the same simple name in different objects (`ProductSpecSnapshot.*`, `SideInkSnapshot.*`) also need
named givens, because anonymous givens get names from the type and clash.

**Suggestion:** an opt-in recursive derivation (`ConfiguredCodec.derivedDeep`), or name the missing type in the
error.

## 9. No `Codec[String]` — **DX**

circe has `Encoder[String]` and `Decoder[String]` but no `Codec[String]`, so a helper written as
`def keyedMap[K, V](using Codec[V])` doesn't apply to `Map[K, String]`. Helpers take `(using Encoder[V], Decoder[V])`.
**Suggestion:** `Codec` instances for the primitives, or `Codec.from` as an implicit fallback.

## 10. Ember request bodies are single-use — **DX** (verified)

Draining "what is left" of a request body after reading part of it can't re-run `req.body`: a second run starts from
the current position of the socket, so a byte counter is needed to know how much is left (`Content-Length` minus the
bytes consumed). Our first version re-ran the stream with `take(remaining)` and waited 60 s for bytes that never came.
**Suggestion:** document the single-use semantics next to `Request.body`.

## 11. No kyo-cats for Kyo 1.0.0-RC7 — **Gap**

kyo-zio exists for RC7, kyo-cats does not (last published for an earlier Kyo). The Kyo UI needs to call `IO` /
`EitherT` facades and the HTTP transport needs the other direction, so `mpbuilder.ui.shared.Cats` implements both
(~50 lines): `get` runs the `IO` with `unsafeToFutureCancelable`, completes a Kyo promise and cancels the `IO` when
the Kyo fiber is interrupted; `run` starts a Kyo fiber inside `IO.async` and interrupts it on cancellation. It has the
same footgun as kyo-zio ([Kyo findings #22](kyo-ecosystem-findings.md)): an `IO` in a Kyo position compiles as a pure
value and never runs. **Suggestion (Kyo):** publish kyo-cats with each release. *(Obsolete on `cats` since #319: the
Laminar UI runs its workflows on `IO` directly and the bridge is deleted.)*

## 12. `IO.realTimeInstant` is JVM-only — **Gap**

Code shared by the JVM and the browser (the context cores) can't call `IO.realTimeInstant`; `Effects.now` uses
`IO.realTime.map(d => Instant.ofEpochMilli(d.toMillis))` (Scala.js has `java.time.Instant` through the
`scala-java-time` polyfill already on the classpath). **Suggestion:** a cross-platform `realTimeInstant`, or a doc note.

## 13. Testcontainers 2.x package move — **DX**

`org.testcontainers.containers.PostgreSQLContainer` is now `org.testcontainers.postgresql.PostgreSQLContainer` in the
`testcontainers-postgresql` artifact; old snippets don't compile. As in [ZIO findings #19](zio-ecosystem-findings.md),
Testcontainers doesn't follow the active Docker context (colima), so the build sets `DOCKER_HOST` from it.

## 14. cats-mtl capabilities and extension methods — **DX**

We considered cats-mtl `Raise[F, E]` for typed errors over plain `IO`. Its Scala 3 style (`Raise[F, E] ?=> …`
context functions, `Handle.allow`) doesn't fit helpers written as extension methods (`.someOrFail(e)`,
`.orFail(e)`), because an extension can't take a context-function receiver. `EitherT[IO, E, A]` was chosen instead:
more allocation, but explicit and composable with cats syntax.

## 15. munit test layout — **DX**

munit names tests flatly (`test("name")`). To keep the `"group" - { "case" in { … } }` layout of the Kyo and ZIO
branches (and diff-able test names), `modules/testkit` has `CESpec`, which registers nested names, runs `IO`,
`EitherT` (a `Left` fails the test) and `Resource` bodies, adds per-test timeouts and test-scoped finalizers.


---

## 16. circe encoding dominates JSON-heavy responses — **Perf** (measured, JFR)

The storefront catalog (≈ 66 KB of JSON) answers 14.7 k requests/s on `cats`, against 26.1 k on Kyo
(kyo-schema) and 52.6 k on ZIO + jsoniter-scala, in the same session
([benchmarks](../benchmarks.md)).
A JFR profile under that load puts about 70 % of CPU samples in circe:
- `ConfiguredEncoder` builds an immutable `Json` tree (`JsonObject` maps, one allocation per field)
- `Printer` prints that tree to a `String` (`PrintingFolder.onString`, `StringBuilder.append`)
- Tapir's http4s interpreter encodes the `String` to UTF-8 bytes once more (8 %)

cats-effect, fs2 and http4s themselves show up with a few percent. Also, `Configuration` has no option to
omit `None` fields, so the catalog carries 259 `null`s (71 KB vs 66 KB) unless the printer uses
`dropNullValues`.

**Workaround / suggestion:** encode hot responses with jsoniter-scala (`jsoniter-scala-circe` or Tapir's
`tapir-jsoniter-scala`), as `zio` did; or at least use `Printer.noSpaces.copy(dropNullValues = true)` and
`printToByteBuffer` to skip the `String` copy. Upstream: a streaming encoder that writes derived codecs straight to
bytes, without the tree.

## 17. Running a handler's state change inside the DOM event — **DX**

On Scala.js `io.unsafeRunAndForget()` schedules the fiber on the macrotask executor, so a click or keystroke handler
that only sets UI state applies it *after* the event: a controlled `<input>` re-renders with the old value first and
the caret jumps. The Kyo UI had the distinction in the types (`Sync` ran inside the event, `Async` was forked).
**Workaround:** the kit's `Run.handle` runs `io.syncStep(Int.MaxValue)` inside the event and forks only the remainder
from its first asynchronous boundary (a facade call over HTTP, a timer), so state changes are applied synchronously
and nothing waits in the handler. **Suggestion:** document `syncStep` as the way to drive `IO` from UI callbacks.

## 18. `SecureRandom` on Scala.js once Kyo is gone — **Gap** (linking error)

`UUID.randomUUID()` (order access keys in the cross-compiled ordering core) refers to `java.security.SecureRandom`,
which Scala.js only links with `org.scala-js::scalajs-java-securerandom`. Kyo's Scala.js artifacts pulled it in, so
the intermediate backend-only port didn't notice; removing Kyo from the UI (#319) made the in-memory bundles fail to
link. **Workaround:** the shim is in `backendJsExtraDeps` (published for Scala 2.13 only; Scala 3 uses the `_2.13`
artifact).

## 19. `Ref.modify` tuple order — **Footgun** (caught by a test)

cats-effect `Ref.modify` takes `state => (newState, result)`; Kyo-style code (and some other libraries) return
`(result, newState)`. When both have the same type — or, as in the Design Studio's fake sync server, `Left(cur)` vs a
`Map` — the swapped tuple either compiles and corrupts the state or fails far from the cause. The studio spec caught
it. **Suggestion:** a named-tuple (`(next = …, result = …)`) or two-function variant in the API.

## 20. `span` from `scala.concurrent.duration.*` — **DX**

`scala.concurrent.duration` has a package-level `span` (for `5.seconds span`-style DSLs); a wildcard import of it next
to `com.raquo.laminar.api.L.*` makes every `span(…)` element ambiguous. **Workaround:** import
`scala.concurrent.duration.DurationInt` (and `FiniteDuration`) explicitly in UI code.

## 21. Cross-compiled Tapir endpoints on Scala.js: Scala.js 1.23 and OpenAPI `Schema`s — **DX** (verified)

Sharing all 133 BFF endpoints in `01-i-http-api` (#321) hit two Scala.js details:
1. `tapir-core_sjs1_3:1.14.2` is compiled against **Scala.js 1.23.0** (upgrading from 1.22.0 was required).
2. `jsonBody[A]` requires an implicit `Schema[A]` even on Scala.js where only the client interpreter runs and OpenAPI
   metadata is never used. Deriving all 270+ OpenAPI `Schema`s on JS would inflate compile time and browser bundles.

**Workaround:** platform-split `ApiSchemas` — full `Schema.derived` givens stay in `scala-jvm`, while `scala-js`
provides a single `given anySchema[A]: Schema[A] = Schema.any[A]`. All 133 endpoint definitions stay 100 % shared, and
zero OpenAPI schema metadata enters the browser bundles.
**Suggestion:** document this platform-split `Schema.any` pattern in Tapir's Scala.js client guide, or provide a
built-in `sttp.tapir.Schema.anyForClient` import.

## 22. Shared Tapir + sttp4 client bundle overhead — **Perf** (measured)

Replacing the hand-rolled `fetch` / Ember HTTP transport in `ui/http-client` with `tapir-sttp-client4`
(`SttpClientInterpreter` + `FetchCatsBackend`, #321) adds about **+70 KB gzip per HTTP bundle** (`storefront`
0.58 → 0.65 MB, `backoffice` 0.63 → 0.67 MB, `calculator` 0.43 → 0.54 MB, `studio` 0.51 → 0.61 MB; all six bundles
3.44 → 3.73 MB gzip, while demo bundles actually shrank slightly thanks to the Scala.js 1.23.0 upgrade). In exchange,
`StorefrontRoutes` shrank 773 → 209 lines, `BackofficeRoutes` shrank 934 → 252 lines, and duplicated HTTP paths,
methods, headers, and status codes in `ui/http-client` disappeared completely.

---

## What worked well

- **Doobie** — positional `Read` derivation for snake_case row classes needed no naming config; `Meta` instances made
  the opaque-type column bindings (`SqlColumns`) shorter than in Kyo or Magnum; `Fragment` composition kept `SqlWhere`
  small; HikariCP as a `Resource`.
- **Shared Tapir endpoints** — one cross-compiled endpoint definition drives http4s server routes, the OpenAPI document
  (all 137 operations, including file-download routes), and the JVM & Scala.js HTTP clients (`tapir-sttp-client4` +
  `FetchCatsBackend`), with platform-split `Schema.any` keeping OpenAPI derivations out of the browser bundles.
  `streamBinaryBody(Fs2Streams[IO])` streams uploads per chunk.
- **fs2** — byte streams with real chunking: uploads and downloads never go byte by byte; `ContentIngest` verifies
  content as it passes.
- **cats-effect-testkit `TestControl`** — `ManualClock` (expiry, rate limits, timeouts) without sleeping.
- **circe** — enums keep the `{"Case":{}}` wire format of the Kyo build with `Configuration.default.withDefaults`, so
  the wire and JSONB documents did not change.
- **ciris** — `ConfigDecoder`s slotted under our error-accumulating `EnvReader` unchanged.
- **cats-effect on Scala.js with Laminar** — Airstream subscriptions drive `IO` fibers cleanly: the kit's `Loaders`
  (one `Resource` scope per key value, cancelled before the next) is ~150 lines, `Resource` replaces Kyo's `Scope`
  for page and test lifetimes, `munit` + `CESpec` run the same nested specs on Node/jsdom as on the JVM, and removing
  Kyo cut all six browser bundles from 7.29 to 3.44 MB gzip (3.73 MB with shared Tapir).
