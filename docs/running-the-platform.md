# Running the Platform (API Server, PostgreSQL & Frontend)

How to run the backend API server (dev entrypoints in `apps.server.dev`, production binary in `apps.server.prod`) and how to point the Scala.js frontends at it.
For one-command local development scripts covering all combinations, see [HOW_TO_RUN.md](../HOW_TO_RUN.md).
For the architecture behind it, see [backend-persistence-and-http-api.md](backend-persistence-and-http-api.md).

## 1. API server without a database (quickest)

```bash
./mill apps.server.dev.run          # mpbuilder.app.dev.MemoryMain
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
./mill apps.server.dev.runMain mpbuilder.app.dev.DevPostgresMain   # DATABASE_URL defaults to postgresql://localhost:5432/printcraft
```

- On first boot, the migration runner creates the tables (one schema per bounded context) and the
  seeder loads the sample catalog, pricing, customers, demo orders, demo artwork and the demo logins
  (`SEED_DEMO_DATA=false` seeds catalog & pricing only). Seeding never runs twice.
- The **production** binary (`./mill apps.server.prod.assembly`, `mpbuilder.app.ProdMain`) requires `DATABASE_URL`, always
  uses PostgreSQL + ARES, and seeds only the catalog & pricing — never demo users, customers or orders.
- Databases created before the ZIO rewrite (kyo-schema JSONB documents) may not decode:
  recreate them with `docker compose down -v`.
- Data survives restarts. Uploaded artwork files are stored in `./data/blobs` (git-ignored).
- To start from a clean database: `docker compose down -v`.
- Passwordless sign-in OTP codes are delivered directly through the configured `MAIL=log|file|smtp`
  transport (never persisted in the notification outbox).

## 3. Frontend talking to the server

Each web app has a separate **production** bundle that only talks HTTP: `apps.web.storefront` (`/`),
`apps.web.backoffice` (`/admin/`) and `apps.web.calculator` (`/calculator/`); `apps.web.studio` (`/editor/`) is shared
with the demo. The demo bundles (`apps.web.demo`, `apps.web.demo-calculator`) always run on the in-memory showcase and
never call an API. The production bundles call the API on the **page's origin** (what the Docker image's Caddy
serves), or on `window.__API_BASE_URL__` when the page sets it (an API on another origin).

The easiest way is `./scripts/dev.scala frontend-api` (in-memory API) or `fullstack` (PostgreSQL): they serve the
production bundles on port 3000 and inject `__API_BASE_URL__ = "http://localhost:8080"`. By hand, with the server from
step 1 or 2 running:

```bash
./mill apps.web.storefront.fastLinkJS
mkdir -p _dev_api
cp out/apps/web/storefront/fastLinkJS.dest/main.js _dev_api/
sed 's|<script src="main.js"|<script>window.__API_BASE_URL__ = "http://localhost:8080";</script>\n  &|' \
  apps/web/storefront/src/main/resources/index.html > _dev_api/index.html
cd _dev_api && python3 -m http.server 3000
```

Open `http://localhost:3000` for the storefront. Use a port other than 8080, because the API is on 8080. CORS allows
any origin by default.

- **Backoffice SPA:** same recipe with `./mill apps.web.backoffice.fastLinkJS`,
  `out/apps/web/backoffice/fastLinkJS.dest/main.js` and `apps/web/backoffice/src/main/resources/index.html`
  (the storefront's "Admin" link expects it at `admin/`).
- **First paint:** every SPA `index.html` carries a static, theme-aware EN/CS boot splash inside `#app-root`
  (Laminar's mount replaces it). If boot fails, `BrowserGlue.guardBoot` calls `window.__mpBootFailed()` and the
  splash shows a "could not be loaded — Reload" message; after 15 s it shows a slow-connection hint. Boot
  round-trips run concurrently (catalog ∥ listings ∥ session → cart; storefront ∥ backoffice state), and the
  unified demo SPA defers staff data until the first switch into `#/admin`. `./scripts/dev.scala frontend-api`
  also injects `<link rel="preconnect">` to a cross-origin API.
- **Calculator widget** (`apps.web.calculator`): pass the API URL as a mount option, or set `window.__API_BASE_URL__`
  on the page (default: the page origin):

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
| Blob storage backend | `BLOB_STORAGE` (`file`/`gcs`), `BLOB_DIR` (when `file`) | `file`, `./data/blobs` | prod, dev-postgres (memory: in-process) |
| Google Cloud Storage (when `BLOB_STORAGE=gcs`) | `GCS_BUCKET` (required), `GCS_PROJECT_ID`, `GCS_KEY_PREFIX`, `GCS_CREDENTIALS_FILE`, `GCS_CREDENTIALS_JSON`, `GCS_ENDPOINT` | ADC auth, no prefix | prod, dev-postgres |
| Demo-data seeding | `SEED_DEMO_DATA` (`true`/`false`) | `true` | dev-postgres |
| Company registry (IČO autofill) | `COMPANY_REGISTRY` (`ares`/`sample`) | `ares` | dev (prod is always ARES) |
| Customer e-mail delivery | `MAIL` | `log` | prod: `log`/`smtp`; dev: also `file` |
| File-drop mail folder | `MAIL_DIR` | `./data/mail` | dev |
| Sender & reply-to | `MAIL_FROM`, `MAIL_FROM_NAME`, `MAIL_REPLY_TO` | `orders@printcraft.demo` | all |
| Recipient allow-list (staging) | `MAIL_ALLOW_SUFFIXES` (comma-separated, e.g. `@company.cz,tester@gmail.com`) | none (deliver to all) | all |
| Storefront URL (order links in e-mails: `#/account`, guest `#/order/<key>`) | `STOREFRONT_URL` | prod: none (no links); dev: `http://localhost:3000/` (`scripts/dev.scala` passes its `--port`) | all |
| SMTP server (when `MAIL=smtp`) | `SMTP_HOST` (required), `SMTP_PORT`, `SMTP_SECURITY` (`starttls`/`tls`/`plain`), `SMTP_USER`, `SMTP_PASSWORD` | port by security: 587 / 465 / 25 | all |

### Local e-mail inbox (Mailpit or file drop)

- **File drop (no Docker):** `MAIL=file ./mill apps.server.dev.run` writes `<timestamp>-<id>.html` and `.eml` files to `./data/mail`.
- **Mailpit (local SMTP catcher + web UI):**
  ```bash
  docker compose up -d mailpit
  MAIL=smtp SMTP_HOST=localhost SMTP_PORT=1025 SMTP_SECURITY=plain ./mill apps.server.dev.run
  # open http://localhost:8025
  ```

## 5. Tests

```bash
./mill apps.server.dev.test              # live HTTP end-to-end test, memory and PostgreSQL (needs Docker)
./mill apps.server.prod.test                  # config parsing + production runtime on PostgreSQL (needs Docker)
./mill 'modules.ordering.02-o-db.test'   # in-memory vs PostgreSQL behaviour checks for one context
./mill __.test                           # everything
```

The `02-o-db`, `platform`, `apps.server.prod` and `apps.server.dev` test suites start one throwaway PostgreSQL 17 container per test JVM
via Testcontainers (Docker or Podman must be running; with colima the build passes the active Docker context's
socket to the test JVM) and give every test its own fresh database. To use an
existing server instead (CI, or a local Docker VM that cannot forward published ports), point
`TEST_DATABASE_URL` at it, e.g. `TEST_DATABASE_URL=postgresql://postgres:secret@127.0.0.1:5432/postgres ./mill __.test`
(the role needs `CREATEDB`).
