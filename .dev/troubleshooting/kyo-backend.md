# Troubleshooting: Kyo Backend, SQL & HTTP

Back to [Troubleshooting Index](README.md).

---

### Kyo effect silently never runs (`Unit < Async` method body discards an effect)

**Symptom:** State "disappears": a cart/order saved through an in-memory repository is not found afterwards (`CartNotFound`), an OTP code is never delivered, while everything compiles.

**Cause:** A Kyo computation is a *value*. `def save(c: Cart): Unit < Async = ref.updateAndGet(_ + …)` type-checks through Scala's value discarding: the `Map < Sync` computation is lifted as a pure value and thrown away, so the update never executes.

**Solution:** Use the unit-returning `ref.update(f)` (`mpbuilder.shared.Effects`) or append `.unit`. The build enables `-Wvalue-discard`, which reports these sites — treat that warning as an error in backend code.

**Files:** `build.mill`, `modules/shared/src/main/scala/mpbuilder/shared/Effects.scala`, `modules/*/02-o-memory/…/InMemory*.scala`

---

### `This method requires a ConcreteTag, but the type … has type parameters` (kyo-http `.error`)

**Symptom:** Registering a generic error envelope on a kyo-http route (`route.error[NotFound[E]](HttpStatus.NotFound)`) fails to compile.

**Cause:** kyo-http dispatches typed errors by `ConcreteTag`, which only supports non-generic types.

**Solution:** Declare concrete envelope case classes per BFF (`StorefrontRoutes.NotFound(message, error: StorefrontError)` …) and register one per status via the module's `apiErrors` extension.

**Files:** `modules/{storefront,backoffice}/02-i-http/…/*Routes.scala`

---

### `Method too large: …BackofficeRoutes.<init>` when compiling kyo-http routes

**Symptom:** The backoffice route module type-checks but fails while emitting bytecode.

**Cause:** `bodyJson[T]` / `.error[…]` are inline; 69 routes in one `Seq(...)` expand into a single constructor larger than the JVM's 64 KB method limit.

**Solution:** Build routes in several methods (one per area) and concatenate them (`authRoutes ++ ordersRoutes ++ …`).

**Files:** `modules/backoffice/02-i-http/src/main/scala/mpbuilder/backoffice/http/BackofficeRoutes.scala`

---

### Kyo `for` comprehension: `value flatMap is not a member of A | Nothing < Abort[E]`

**Symptom:** A generator like `x <- if cond then pure else Abort.fail(e)` (or a `match`) does not compile.

**Cause:** Without an expected type the branches infer a union of a pure value and a pending effect, which has no `map`/`flatMap`.

**Solution:** Ascribe the expression: `(if cond then pure else Abort.fail(e)): A < Abort[E]`, or bind it to a typed `val` first.

**Files:** any Kyo code (e.g. `apps/server/prod/src/main/scala/mpbuilder/app/AppConfig.scala`)

---

### Frontend on another origin can't load data from the API (CORS preflight 405)

**Symptom:** The SPA served from e.g. `http://localhost:3000` with `window.__API_BASE_URL__ = "http://localhost:8080"` renders the catalog, but quotes, cart, login and all admin calls fail. Chrome reports *"Response to preflight request doesn't pass access control check: It does not have HTTP ok status"*, and `OPTIONS` requests return **405**.

**Cause:** Browsers send an `OPTIONS` preflight before every cross-origin JSON `POST`/`PUT`/`DELETE` and every request with an `Authorization` header. Plain `GET`s (catalog, showcases) skip the preflight, and JVM E2E clients do not send preflights either, so missing preflight handling only surfaces in the browser.

**Solution:** CORS is handled by kyo-http's server-wide CORS policy (`ApiHttpServer.serverConfig`), which answers preflights for every endpoint with 204. `PlatformE2ESpec` asserts a 2xx preflight for storefront and admin endpoints. If you change CORS handling, verify with:

```bash
curl -i -X OPTIONS localhost:8080/api/v1/storefront/builder/quote \
  -H "Origin: http://localhost:3000" -H "Access-Control-Request-Method: POST" \
  -H "Access-Control-Request-Headers: content-type,authorization"
```

**Files:** `apps/server/prod/src/main/scala/mpbuilder/app/http/HttpServer.scala`, `apps/server/prod/src/test/scala/mpbuilder/app/PlatformE2ESpec.scala`

---

### Facade-generated IDs collide after a server restart

**Symptom:** With PostgreSQL storage, the first order after a restart fails with a unique violation or overwrites `ord-1`.

**Cause:** `StorefrontFacade` used to number orders, lines and artwork from an in-memory counter that restarted at 0.

**Solution:** Facades take an `IdSequence` port: in-memory sequence in the static demo, `PostgresIdSequence` (`platform.id_sequence`, starting at 10000) in persistent mode.

**Files:** `modules/shared/src/main/scala/mpbuilder/shared/BlobStorage.scala` (`IdSequence`), `platform/db/src/main/scala/mpbuilder/platform/db/PostgresIdSequence.scala`

---

### Artwork upload silently rejected / "This file type is not accepted"

**Symptom:** A file that used to upload is now rejected, or a renamed file is refused.

**Cause:** Uploads are validated by content (`FileFormat.sniff`) against `allowedFormats` in `ArtworkStoragePolicy.default`; the file name and declared MIME type are ignored. External `https:` links are refused. The facade reports `ArtworkFailure(ArtworkError.FileRejected(<BlobError>))`.

**Solution:** Send the real bytes as a `data:` URL, add the format to `allowedFormats` if it should be accepted, or raise the tier's `maxFileBytes` (then rebuild). Tests should use realistic payloads (e.g. `%PDF-1.7…`).

**Files:** `modules/shared/src/main/scala/mpbuilder/shared/FileFormat.scala`, `modules/artwork/01-c-core/src/main/scala/mpbuilder/artwork/ArtworkApi.scala` (`ArtworkStoragePolicy.default`)
