# Local Development & Running Guide

This guide covers both the one-command local runner [`scripts/dev.scala`](scripts/dev.scala) (`scala-cli`) and manual `./mill` commands for running every combination of the PrintCraft Studio frontend, backend API, PostgreSQL database, and static sites.

## Prerequisites

- **JDK 25** — provisioned automatically: `build.mill` pins `//| mill-jvm-version: temurin:25.0.1`, so `./mill` downloads and uses Temurin 25 regardless of the shell's `java` ([`.sdkmanrc`](.sdkmanrc) remains for IDEs/other tools)
- **Mill 1.1.3** (via the bundled [`./mill`](mill) wrapper)
- **Scala CLI** (`scala-cli`) — for `scripts/dev.scala` (no `python3` or `curl` needed)
- **Node.js + `npm ci`** — required to run the Scala.js Laminar UI test suites (`jsdom` from root `package.json`)
- **Docker** (or Podman with Compose) — required for PostgreSQL/Mailpit modes (`fullstack`, `backend-db`, `db *`, `--mailpit`) and DB test suites

## Quick Start (`scripts/dev.scala`)

| Command | Frontend | Backend API | PostgreSQL | Use Case |
|---|---|---|---|---|
| `./scripts/dev.scala frontend` | Yes (demo bundles) | No | No | Fastest UI work; GitHub Pages bundles on in-memory `SampleShowcaseRuntime` |
| `./scripts/dev.scala frontend-api` | Yes (production bundles) | Yes (`memory`) | No | Test HTTP client/server integration without Docker |
| `./scripts/dev.scala fullstack` | Yes (production bundles) | Yes (`postgres`) | Yes | Full production-like local stack with persistent DB |
| `./scripts/dev.scala backend` | No | Yes (`memory`) | No | API / Swagger UI development without DB |
| `./scripts/dev.scala backend-db` | No | Yes (`postgres`) | Yes | API / Swagger UI development with persistent DB |
| `./scripts/dev.scala db up` | No | No | Yes | Start PostgreSQL container only (for tests or IDE) |
| `./scripts/dev.scala db down` | No | No | Stopped | Stop PostgreSQL container (preserves volume) |
| `./scripts/dev.scala db reset` | No | No | Fresh | Wipe PostgreSQL volume and start a clean database |
| `./scripts/dev.scala site [dir]` | Yes (demo, `fullLinkJS`) | No | No | Assemble GitHub Pages site (default: `out/site`) |
| `./scripts/dev.scala site-prod [dir]` | Yes (production, `fullLinkJS`) | No | No | Assemble Docker image site (default: `out/site-prod`); add `--fast` for `fastLinkJS` |
| `./scripts/dev.scala build` | Optional | Optional | No | Build frontend bundles and compile backend without starting servers |
| `./scripts/dev.scala test` | — | — | — | Run `./mill __.test` or a specific Mill test target |
| `./scripts/dev.scala format [--check]` | — | — | — | Run scalafmt (`reformatAll` / `checkFormatAll`) |

### Web Bundles per Mode

Every web app has one Scala.js bundle per mode (no runtime switch): **demo** bundles run on the in-memory showcase (GitHub Pages), **production** bundles talk to the API over HTTP (Docker image, defaulting to the page origin or `window.__API_BASE_URL__`).

| App | Demo module (`frontend`, `site`) | Production module (`frontend-api`, `fullstack`, `site-prod`) | Path |
|---|---|---|---|
| Storefront | `apps.web.demo` (+ backoffice at `#/admin`) | `apps.web.storefront` | `/` |
| Staff backoffice | — (`/admin/` redirects to `/#/admin`) | `apps.web.backoffice` | `/admin/` |
| Price calculator | `apps.web.demo-calculator` | `apps.web.calculator` | `/calculator/` |
| Design Studio | `apps.web.studio` | `apps.web.studio` | `/editor/` |
| UI kit catalog | `apps.web.kit-catalog` | — (not in the Docker image) | `/kit/` |

### Common Examples

```bash
# Static in-memory demo on http://localhost:3000/ (+ /#/admin, /calculator/, /editor/)
./scripts/dev.scala frontend
./scripts/dev.scala frontend --app storefront --watch   # incremental auto-relink

# Production bundles on :3000 talking to in-memory API on :8080
./scripts/dev.scala frontend-api --watch

# Full stack with PostgreSQL (Docker) + Mailpit SMTP catcher (http://localhost:8025)
./scripts/dev.scala fullstack --mailpit

# Backend API only (Swagger UI at http://localhost:8080/docs, /healthz, /readyz)
./scripts/dev.scala backend
./scripts/dev.scala backend-db
```

### Runner Options

| Flag | Environment Variable | Default | Description |
|---|---|---|---|
| `--app=<target>` | `APP` | `all` | Frontend target(s): `all`, `storefront`, `admin`, `calculator`, `editor`, `kit` (`frontend` only) |
| `--port=<port>` | `FRONTEND_PORT` | `3000` | Port for the static frontend HTTP server |
| `--api-port=<port>` | `API_PORT` | `8080` | Port for the backend API server |
| `--prod`, `--full` | `LINK_MODE=full` | `fast` | Use Scala.js `fullLinkJS` instead of `fastLinkJS` |
| `--fast` | — | `false` | `site` / `site-prod` only: link with `fastLinkJS` instead of `fullLinkJS` |
| `--build-only` | — | `false` | Build/link targets without starting servers |
| `--watch` | — | `false` | Watch Scala UI sources via `./mill -w` and re-link automatically |
| `--no-seed` | — | `false` | Skip automatic sample-data seeding on backend boot |
| `--mailpit` | — | `false` | Start Mailpit via Docker Compose and route backend SMTP to `localhost:1025` |
| `--db-url=<url>` | `DATABASE_URL` | `postgresql://localhost:5432/printcraft` | PostgreSQL connection URL |

## Demo Logins

| Role | Email | Password |
|---|---|---|
| Admin (+ Manager, Operator) | `admin@printshop.cz` | `staff1234` |
| Operations Manager | `manager@printshop.cz` | `staff1234` |
| Prepress | `prepress@printshop.cz` | `staff1234` |
| Customer (B2B) | `jan@printshoppro.cz` | `demo1234` |

To call admin endpoints in Swagger UI (`http://localhost:8080/docs`), call `POST /api/v1/admin/auth/login` with `{"email":"admin@printshop.cz","password":"staff1234"}`, then click **Authorize** and paste `session.token`.

## Manual `./mill` Commands

### API Server Entrypoints

```bash
# In-memory sample runtime (no DB, data lost on restart)
./mill apps.server.dev.run

# Local PostgreSQL + demo seeds (Docker must be running)
docker compose up -d postgres
./mill apps.server.dev.runMain mpbuilder.app.dev.DevPostgresMain

# Production binary (requires DATABASE_URL; always Postgres + ARES; catalog/pricing bootstrap only)
DATABASE_URL=postgresql://localhost:5432/printcraft ./mill apps.server.prod.run
```

On first boot, the migration runner creates one schema per bounded context and seeds data once (`SEED_DEMO_DATA=false` skips demo users/orders in dev). Uploaded blobs live in `./data/blobs`. Wipe local DB with `docker compose down -v`.

### Local E-mail Inbox (File Drop or Mailpit)

- **File drop (no Docker):** `MAIL=file ./mill apps.server.dev.run` writes `.html` / `.eml` files to `./data/mail`.
- **Mailpit (local SMTP catcher + web UI at `http://localhost:8025`):**
  ```bash
  docker compose up -d mailpit
  MAIL=smtp SMTP_HOST=localhost SMTP_PORT=1025 SMTP_SECURITY=plain ./mill apps.server.dev.run
  ```

### Calculator Widget Embedding

Pass `apiBaseUrl` as a mount option or set `window.__API_BASE_URL__` (defaults to page origin):

```js
MPCalculator.mount("#calculator-root", { lang: "cs", apiBaseUrl: "http://localhost:8080" })
```

## Server Environment Variables

Configuration comes from **environment variables only** (`mpbuilder.app.ConfigReaders`). Every invalid variable is reported together at startup.

| Setting | Environment variable | Default | Entrypoints |
|---|---|---|---|
| Bind address / port | `HOST`, `PORT` | `0.0.0.0`, `8080` | all |
| Allowed CORS origin (`*` or one origin) | `CORS_ORIGINS` | `*` | all |
| Database | `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `DATABASE_POOL_SIZE` | prod: URL **required**; dev: `postgresql://localhost:5432/printcraft`, user/pass `printcraft`, pool `10` | prod, dev-postgres |
| Blob storage backend | `BLOB_STORAGE` (`file`/`gcs`), `BLOB_DIR` | `file`, `./data/blobs` | prod, dev-postgres |
| Google Cloud Storage (`BLOB_STORAGE=gcs`) | `GCS_BUCKET` (required), `GCS_PROJECT_ID`, `GCS_KEY_PREFIX`, `GCS_CREDENTIALS_FILE`, `GCS_CREDENTIALS_JSON`, `GCS_ENDPOINT` | ADC auth, no prefix | prod, dev-postgres |
| Demo-data seeding | `SEED_DEMO_DATA` (`true`/`false`) | `true` | dev-postgres |
| Company registry (IČO autofill) | `COMPANY_REGISTRY` (`ares`/`sample`) | `ares` | dev (prod is always ARES) |
| Customer e-mail delivery | `MAIL` | `log` | prod: `log`/`smtp`; dev: also `file` |
| File-drop mail folder | `MAIL_DIR` | `./data/mail` | dev |
| Sender & reply-to | `MAIL_FROM`, `MAIL_FROM_NAME`, `MAIL_REPLY_TO` | `orders@printcraft.demo` | all |
| Recipient allow-list (staging) | `MAIL_ALLOW_SUFFIXES` (comma-separated) | none (deliver to all) | all |
| Storefront URL (order links in e-mails) | `STOREFRONT_URL` | prod: none; dev: `http://localhost:3000/` | all |
| SMTP server (`MAIL=smtp`) | `SMTP_HOST` (required), `SMTP_PORT`, `SMTP_SECURITY` (`starttls`/`tls`/`plain`), `SMTP_USER`, `SMTP_PASSWORD` | port by security: `587` / `465` / `25` | all |

## Running Tests

```bash
./mill verifyDeps                        # module-graph layering rules (no compilation)
./mill __.test                           # everything (DB suites need Docker/Podman)
./mill apps.runtime.showcase.jvm.test    # full-graph facade specs
./mill ui.e2e.test                       # storefront → backoffice E2E + EN/CS i18n parity
./mill 'modules.ordering.02-o-db.test'   # in-memory vs PostgreSQL contract test
./mill apps.server.dev.test              # live HTTP E2E (memory & PostgreSQL)
./mill apps.server.prod.test             # config parsing + prod runtime on PostgreSQL
```

Database test suites (`02-o-db`, `platform.db`, `apps.server.*`) start a throwaway PostgreSQL 17 container per test JVM via Testcontainers (with colima the build passes the active Docker context's socket to the test JVM). To use an existing PostgreSQL instance instead (e.g. CI), set `TEST_DATABASE_URL=postgresql://postgres:secret@127.0.0.1:5432/postgres` (role needs `CREATEDB`).

## See Also

- [docs/architecture/persistence-and-http-api.md](docs/architecture/persistence-and-http-api.md) — Persistence, migrations, and HTTP API design
- [deploy/staging/staging-deployment.md](deploy/staging/staging-deployment.md) — Staging deployment (Docker Compose + Cloudflare Tunnel)
- [docs/guides/troubleshooting.md](docs/guides/troubleshooting.md) — Known issues and solutions
