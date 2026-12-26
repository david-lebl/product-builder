# Troubleshooting: ZIO Backend, Magnum, zio-http & JSON

Back to [Troubleshooting Index](README.md).

---

### A ZIO effect silently never runs (nested in `map`)

**Symptom:** A write, notification or check simply doesn't happen; no error, no warning.

**Cause:** `io.map(x => otherIO)` compiles to `ZIO[…, ZIO[…]]`: the inner effect is a returned value and never runs.

**Solution:** Use `flatMap` in ZIO code; in Laminar views, `.run` / `.runWith` require `UIO[Unit]`, so returning a nested `ZIO` from an event handler fails to compile. To scan a module, write `-Vprint:typer` to `out/scalac-extra` (every module's `scalacOptions` reads it through a `Task.Input`), compile, search the output for `ZIO[…, ZIO[`, then delete the file. (Mill's `Task.env` can't be used for this: it reads the Mill daemon's environment, not the shell's.)

**Files:** `build.mill` (`scalacExtra`), `ui/kit/src/main/scala/mpbuilder/ui/kit/reactive/UiRuntime.scala`

---

### ZIO Test: `No tests were executed` for a new spec

**Symptom:** A `ZSpec` compiles, but `./mill <module>.test` runs none of its tests.

**Cause:** The ZIO Test sbt framework discovers only `object`s.

**Solution:** Declare specs as `object XSpec extends ZSpec`, never `class`.

**Files:** `modules/testkit/src/main/scala/mpbuilder/testkit/ZSpec.scala`

---

### Upload parts take seconds per MiB on the server (zio-http `inStream[Byte]`)

**Symptom:** Multi-part uploads over HTTP are very slow (a 16 MiB file took ~37 s against `LocalFileBlobStorage`); a thread dump shows a `zio-default-blocking` thread busy in `FiberRuntime.runLoop`.

**Cause:** zio-http's Endpoint API validates a streamed body element by element (`ZPipeline.mapZIO(validate)` in `BodyCodec.Multiple`). For `inStream[Byte]` that is one effect per byte and one-byte chunks downstream, so a sink writing per chunk makes one blocking write per byte.

**Solution:** Declare binary bodies as `.inStream[Chunk[Byte]](using octets, summon)` (`ApiServer.octets`: an `application/octet-stream` codec whose decoder groups the body into its network chunks) and flatten them in `ApiServer.consumingBody`. Never use `inStream[Byte]`.

**Files:** `modules/api-kernel/src/main/scala-jvm/mpbuilder/api/server/ApiServer.scala`, `modules/{storefront,backoffice}/02-i-http/…/*Routes.scala`

---

### A plain zio-http route answers `500` for a malformed path segment

**Symptom:** `GET /api/v1/admin/production-outputs/<id>/files/NoSuchRole` (or a design-asset download with an invalid id) answers `500` with an empty body, and the server logs `Unhandled exception in request handler … RuntimeException: unknown value 'NoSuchRole'`.

**Cause:** On `Endpoint` routes a failing path codec becomes a `400`; on plain `Routes(Method.GET / … -> handler …)` zio-http turns it into a defect.

**Solution:** Plain routes capture path segments as `PathCodec.string(name)` and decode them in the handler with `ApiServer.pathSegment(codec, raw)`, which answers `400`. Prefer `Endpoint` routes; plain routes are only for streamed downloads with per-file headers.

**Files:** `modules/api-kernel/src/main/scala-jvm/mpbuilder/api/server/ApiServer.scala`, `modules/{storefront,backoffice}/02-i-http/…/*Routes.scala`

---

### CORS preflight 405 or missing `Access-Control-Allow-Headers`

**Symptom:** Cross-origin requests with `Authorization` or `X-Order-Key` fail in the browser; the preflight returns 405 or 2xx with `Access-Control-Allow-Origin` but no allowed headers.

**Cause:** zio-http's `Middleware.cors` answers with the intersection of the requested and configured headers, compared case-sensitively. Browsers send `Access-Control-Request-Headers` lowercased (`content-type,authorization`).

**Solution:** `ApiHttpServer.cors` lists every allowed header in canonical and lowercase spelling. `PlatformE2ESpec` checks the preflight with lowercase header names. Verify with:

```bash
curl -i -X OPTIONS localhost:8080/api/v1/storefront/builder/quote \
  -H "Origin: http://localhost:3000" -H "Access-Control-Request-Method: POST" \
  -H "Access-Control-Request-Headers: content-type,authorization"
```

**Files:** `apps/server/core/src/main/scala/mpbuilder/app/http/ApiHttpServer.scala`, `apps/server/prod/src/test/scala/mpbuilder/app/PlatformE2ESpec.scala`

---

### zio-schema Schema: an enum with constructor parameters round-trips wrongly

**Symptom:** A Scala 3 enum whose cases are all singletons but which takes constructor parameters (`enum OrderPriority(val rank: Int)`) encodes as an object (`{"Rush": {}}`) but fails to decode it (expects a string). Since the jsoniter rewrite this only affects the OpenAPI description (`JsonSchemaContractSpec` reports it).

**Cause:** zio-schema-json's derived codec treats such enums inconsistently between encoder and decoder.

**Solution:** Give them an explicit `SchemaSupport.enumByName("OrderPriority", OrderPriority.values)` schema and the matching `JsonSupport.enumByName` codec (plain case-name strings). Related: in recursive error ADTs carrying a `NonEmptyChunk[Self]`, declare the Schema's `NonEmptyChunk` given *before* the enum's own given, or derivation fails with a forward-reference error (the jsoniter side handles it with the by-name `nonEmptyChunkCodec`).

**Files:** `modules/json/src/main/scala-jvm/mpbuilder/json/schema/SchemaSupport.scala`, `modules/json/src/main/scala/mpbuilder/json/JsonSupport.scala`

---

### jsoniter: a nested enum is written as `{"White":{}}` instead of `"White"` (or the other way round)

**Symptom:** `JsonSchemaContractSpec` reports different JSON for an enum inside another type, or a client fails to decode it.

**Cause:** jsoniter derives a nested type that has no `given` inline, with the *enclosing* type's configuration. `JsonSupport.derived` picks the configuration per type (all-object enums → strings, other sums → wrapped), so the nested enum inherits the wrong one.

**Solution:** Give every enum / sealed trait its own `given JsonValueCodec[X] = derived` in its context's `*Codecs` (nested ones too, e.g. `FinishSnapshot.Side`, named explicitly to avoid export clashes).

**Files:** `modules/json/src/main/scala/mpbuilder/json/*Codecs.scala`

---

### jsoniter: `constructor NonEmptyChunk cannot be accessed` / a codec ignores a `given` in `JsonSupport`

**Symptom:** `JsonCodecMaker.make` fails on a `NonEmptyChunk` field, or derives its own codec for a type whose codec is a `given` in `JsonSupport`.

**Cause:** `import JsonSupport.*` does not import givens (Scala 3), so the macro never sees `nonEmptyChunkCodec`.

**Solution:** `import mpbuilder.json.JsonSupport.{*, given}` (or `DomainCodecs.given`, which exports them).

---

### An endpoint body silently uses zio-http's own JSON instead of jsoniter

**Symptom:** `EndpointCodecsSpec` lists an endpoint; nothing else fails (both codecs write the same JSON).

**Cause:** zio-http resolves a body codec from the `Schema` (`HttpContentCodec.fromSchema`, implicit scope) whenever the lexical `ApiServer.jsonContent` given can't be used — the route file lacks `import ApiServer.given`, or there is no `JsonValueCodec` for the body type (e.g. a new `List[X]` output).

**Solution:** Import `mpbuilder.api.server.ApiServer.given` in the route module and add the codec to `*ApiCodecs` (`given xList: JsonValueCodec[List[X]] = derived`).

**Files:** `modules/api-kernel/src/main/scala-jvm/mpbuilder/api/server/ApiServer.scala`, `apps/server/core/src/test/scala/mpbuilder/app/EndpointCodecsSpec.scala`

---

### Magnum: a regex in SQL matches the wrong thing (`'\s+'`)

**Symptom:** A PostgreSQL regex like `regexp_replace(col, '\s+', ' ')` written inside `sql"…"` behaves as if the backslash were missing.

**Cause:** Magnum's `sql` interpolator processes escape sequences like a standard `s""` string.

**Solution:** Double the backslash in Scala source (`'\\s+'`).

**Files:** `modules/*/02-o-db/…`

---

### Facade-generated IDs collide after a server restart

**Symptom:** With PostgreSQL storage, the first order after a restart fails with a unique violation or overwrites `ord-1`.

**Cause:** `StorefrontFacade` used to number orders, lines and artwork from an in-memory counter that restarted at 0.

**Solution:** Facades take an `IdSequence` port: in-memory sequence in the static demo, `PostgresIdSequence` (`platform.id_sequence`, starting at 10000) in persistent mode.

**Files:** `modules/shared/src/main/scala/mpbuilder/shared/BlobStorage.scala` (`IdSequence`), `platform/db/src/main/scala/mpbuilder/platform/db/PostgresIdSequence.scala`

---

### Artwork upload silently rejected / "This file type is not accepted"

**Symptom:** A file that used to upload is now rejected, or a renamed file is refused.

**Cause:** Uploads are validated by content (`FileFormat.sniff`) against `allowedFormats` in `ArtworkStoragePolicy.default`; the file name and declared MIME type are ignored. External `https:` links are refused.

**Solution:** Send the real bytes as a `data:` URL, add the format to `allowedFormats` if it should be accepted, or raise the tier's `maxFileBytes` (then rebuild). Tests should use realistic payloads (e.g. `%PDF-1.7…`).

**Files:** `modules/shared/src/main/scala/mpbuilder/shared/FileFormat.scala`, `modules/artwork/01-c-core/src/main/scala/mpbuilder/artwork/ArtworkApi.scala`
