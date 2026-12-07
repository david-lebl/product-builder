# Running the Platform (API Server, PostgreSQL & Frontend)

How to run the backend API server (dev entrypoints in `backend.app-dev`, production binary in `backend.app`) and how to point the Scala.js frontends at it.
For one-command local development scripts covering all combinations, see [HOW_TO_RUN.md](../HOW_TO_RUN.md).
For the architecture behind it, see [backend-persistence-and-http-api.md](backend-persistence-and-http-api.md).

## 1. API server without a database (quickest)

```bash
./mill backend.app-dev.run          # mpbuilder.app.dev.MemoryMain
```

This serves the in-memory sample data on port 8080. Data is lost when the server stops.

- `http://localhost:8080/docs` opens Swagger UI with all endpoints.
- `http://localhost:8080/healthz` is the health check (`/readyz` is the readiness check).
- Admin endpoints need a token. Call `POST /api/v1/admin/auth/login` with
  `{"email":"admin@printshop.cz","password":"staff1234"}`, then click **Authorize** in Swagger
  and paste the returned `session.token`.

### Demo logins

| Role | E-mail | Password |
|---|---|---|
| Admin (+ Manager, Operator) | `admin@printshop.cz` | `staff1234` |
| Operations Manager | `manager@printshop.cz` | `staff1234` |
| Prepress | `prepress@printshop.cz` | `staff1234` |
| Customer (B2B) | `jan@printshoppro.cz` | `demo1234` |

## 2. API server with PostgreSQL

Docker must be running.

```bash
docker compose up -d postgres
./mill backend.app-dev.runMain mpbuilder.app.dev.DevPostgresMain   # DATABASE_URL defaults to postgresql://localhost:5432/printcraft
```

- On first boot, the migration runner creates the tables (one schema per bounded context) and the
  seeder loads the sample catalog, pricing, customers, demo orders, demo artwork and the demo logins
  (`SEED_DEMO_DATA=false` seeds catalog & pricing only). Seeding never runs twice.
- The **production** binary (`./mill backend.app.assembly`, `mpbuilder.app.ProdMain`) requires `DATABASE_URL`, always
  uses PostgreSQL + ARES, and seeds only the catalog & pricing — never demo users, customers or orders.
- Databases created before the Kyo rewrite (Flyway history, jsoniter JSON) are not compatible:
  recreate them with `docker compose down -v`.
- Data survives restarts. Uploaded artwork files are stored in `./data/blobs` (git-ignored).
- To start from a clean database: `docker compose down -v`.
- Passwordless sign-in OTP codes are delivered directly through the configured `MAIL=log|file|smtp`
  transport (never persisted in the notification outbox).

## 3. Frontend talking to the server

The production HTTP bundles (`ui`, `ui-admin`, `ui-calculator`) always talk to the HTTP API using
`window.__API_BASE_URL__` (defaulting to `"/"` for same-origin reverse proxies). The static demo
bundles (`ui-demo`, `ui-admin-demo`, `ui-calculator-demo`) run fully in the browser on the bundled
in-memory sample runtime.

With the server from step 1 or 2 running, in a second terminal:

```bash
./mill ui.fastLinkJS
mkdir -p _dev_api
cp out/ui/fastLinkJS.dest/main.js _dev_api/
sed 's|<script[^>]*src="main\.js"[^>]*></script>|<script>window.__API_BASE_URL__ = "http://localhost:8080";</script>\n  &|' \
  modules/ui/src/main/resources/index.html > _dev_api/index.html
cd _dev_api && python3 -m http.server 3000
```

Open `http://localhost:3000` for the storefront.
Use a port other than 8080, because the API is on 8080. CORS allows any origin by default.

- **Standalone backoffice SPA:** same recipe with `./mill ui-admin.fastLinkJS`,
  `out/ui-admin/fastLinkJS.dest/main.js` and `modules/ui-admin/src/main/resources/index.html` (or use `./scripts/dev.scala frontend-api` to serve all apps together at `/`, `/admin/`, `/calculator/`, `/editor/`).
- **First paint:** every SPA `index.html` carries a static, theme-aware EN/CS boot splash inside `#app-root`
  (Kyo UI's mount replaces it). If boot fails, `BrowserGlue.guardBoot` calls `window.__mpBootFailed()` and the
  splash shows a "could not be loaded — Reload" message; after 15 s it shows a slow-connection hint. Boot
  round-trips run concurrently (catalog ∥ listings ∥ session → cart). `./scripts/dev.scala frontend-api`
  also injects `<link rel="preconnect">` to a cross-origin API.
- **Calculator widget:** pass the API URL as a mount option, or set `window.__API_BASE_URL__` on the page:

  ```js
  MPCalculator.mount("#calculator-root", { lang: "cs", apiBaseUrl: "http://localhost:8080" })
  ```

## 4. Server options

Configuration comes from **environment variables only** (read by `mpbuilder.app.ConfigReaders`). Every invalid
variable is reported together at startup.

| Setting | Environment variable | Default | Entrypoints |
|---|---|---|---|
| Bind address / port | `HOST`, `PORT` | `0.0.0.0`, `8080` | all |
| Allowed CORS origin (`*` or exactly one origin) | `CORS_ORIGINS` | `*` | all |
| Database | `DATABASE_URL` (`postgresql://host:port/db`), `DATABASE_USER`, `DATABASE_PASSWORD`, `DATABASE_POOL_SIZE` | prod: URL **required**; dev: `postgresql://localhost:5432/printcraft`; user and password `printcraft`, pool 10 | prod, dev-postgres |
| Blob storage backend | `BLOB_STORAGE` (`file`/`gcs`), `BLOB_DIR` (when `file`), `BLOB_PUBLIC_BASE_URL` | `file`, `./data/blobs`, `/api/v1/blobs` | prod, dev-postgres (memory: prefix only) |
| Google Cloud Storage (when `BLOB_STORAGE=gcs`) | `GCS_BUCKET` (required), `GCS_PROJECT_ID`, `GCS_KEY_PREFIX`, `GCS_CREDENTIALS_FILE`, `GCS_CREDENTIALS_JSON`, `GCS_ENDPOINT` | ADC auth, no prefix | prod, dev-postgres |
| Demo-data seeding | `SEED_DEMO_DATA` (`true`/`false`) | `true` | dev-postgres |
| Company registry (IČO autofill) | `COMPANY_REGISTRY` (`ares`/`sample`) | `ares` | dev (prod is always ARES) |
| Customer e-mail delivery | `MAIL` | `log` | prod: `log`/`smtp`; dev: also `file` |
| File-drop mail folder | `MAIL_DIR` | `./data/mail` | dev |
| Sender & reply-to | `MAIL_FROM`, `MAIL_FROM_NAME`, `MAIL_REPLY_TO` | `orders@printcraft.demo` | all |
| Recipient allow-list (staging) | `MAIL_ALLOW_SUFFIXES` (comma-separated, e.g. `@company.cz,tester@gmail.com`) | none (deliver to all) | all |
| Storefront URL (for account links) | `STOREFRONT_URL` | none | all |
| SMTP server (when `MAIL=smtp`) | `SMTP_HOST` (required), `SMTP_PORT`, `SMTP_SECURITY` (`starttls`/`tls`/`plain`), `SMTP_USER`, `SMTP_PASSWORD` | port by security: 587 / 465 / 25 | all |

### Local e-mail inbox (Mailpit or file drop)

- **File drop (no Docker):** `MAIL=file ./mill backend.app-dev.run` writes `<timestamp>-<id>.html` and `.eml` files to `./data/mail`.
- **Mailpit (local SMTP catcher + web UI):**
  ```bash
  docker compose up -d mailpit
  MAIL=smtp SMTP_HOST=localhost SMTP_PORT=1025 SMTP_SECURITY=plain ./mill backend.app-dev.run
  # open http://localhost:8025
  ```

## 5. Tests

```bash
./mill backend.app-dev.test              # live HTTP end-to-end test, memory and PostgreSQL (needs Docker)
./mill backend.app.test                  # config parsing + production runtime on PostgreSQL (needs Docker)
./mill 'backend.ordering.02-o-db.test'   # in-memory vs PostgreSQL behaviour checks for one context
./mill __.test                           # everything
```

The `02-o-db`, `platform`, `app` and `app-dev` test suites start one throwaway PostgreSQL 17 container per test JVM
via kyo-pod (Docker or Podman must be running) and give every test its own fresh database. To use an
existing server instead (CI, or a local Docker VM that cannot forward published ports), point
`TEST_DATABASE_URL` at it, e.g. `TEST_DATABASE_URL=postgresql://postgres:secret@127.0.0.1:5432/postgres ./mill __.test`
(the role needs `CREATEDB`).
