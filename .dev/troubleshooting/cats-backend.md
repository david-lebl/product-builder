# Troubleshooting: Backend, SQL & HTTP

Back to [Troubleshooting Index](README.md).

---

### Frontend on another origin can't load data from the API (CORS preflight 405)

**Symptom:** The SPA served from e.g. `http://localhost:3000` with `window.__API_BASE_URL__ = "http://localhost:8080"` renders the catalog, but quotes, cart, login and all admin calls fail. Chrome reports *"Response to preflight request doesn't pass access control check: It does not have HTTP ok status"*, and `OPTIONS` requests return **405**.

**Cause:** Browsers send an `OPTIONS` preflight before every cross-origin JSON `POST`/`PUT`/`DELETE` and every request with an `Authorization` header. Plain `GET`s skip the preflight, and JVM E2E clients do not send preflights either, so missing preflight handling only surfaces in the browser.

**Solution:** Verify CORS policy handling in the HTTP server with:

```bash
curl -i -X OPTIONS localhost:8080/api/v1/storefront/builder/quote \
  -H "Origin: http://localhost:3000" -H "Access-Control-Request-Method: POST" \
  -H "Access-Control-Request-Headers: content-type,authorization"
```

**Files:** `apps/server/core/src/main/scala/mpbuilder/app/http/ApiHttpServer.scala`, `apps/server/prod/src/test/scala/mpbuilder/app/PlatformE2ESpec.scala`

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
