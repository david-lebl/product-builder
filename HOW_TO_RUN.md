# Local Development & Running Guide

How to run every combination of the PrintCraft Studio frontend, API server, PostgreSQL database and static sites.

## Prerequisites

- **Node.js 24** — runs the TypeScript sources directly, there is no compile step for development
- **pnpm** — the version pinned as `packageManager` in `package.json` (`corepack enable` picks it up)
- **Docker** (or Podman with Compose) — for PostgreSQL, Mailpit and the database test suites

```bash
pnpm install
```

## Quick Start

| Command(s) | Frontend | API | PostgreSQL | Use case |
|---|---|---|---|---|
| `pnpm dev:web --mode demo` | demo apps | — | — | Fastest UI work; the in-memory showcase runs in the browser |
| `pnpm dev:server` + `pnpm dev:web` | production apps | in-memory | — | Client/server integration without Docker |
| `docker compose up -d postgres`, `node --watch apps/server/dev/src/postgres-main.ts` + `pnpm dev:web` | production apps | PostgreSQL | yes | Full local stack with a persistent database |
| `pnpm dev:server` | — | in-memory | — | API / Swagger UI only |

The web server listens on `http://localhost:3000` (`FRONTEND_PORT`) and reloads on change. It proxies `/api`,
`/healthz`, `/readyz`, `/docs` and `/openapi.json` to `http://localhost:8080` (`API_PORT`), so the apps see one origin.
The API serves Swagger UI at `http://localhost:8080/docs`. When you move the API, set `PORT` for the server and
`API_PORT` for the web server.

### Web apps per mode

Every web app has one bundle per mode (no runtime switch): **demo** bundles run on the in-memory showcase (GitHub
Pages), **production** bundles talk to the API over HTTP (page origin by default, or `window.__API_BASE_URL__`).

| App | Demo (`--mode demo`, `build:web demo`) | Production (`dev:web`, `build:web prod`) | Path |
|---|---|---|---|
| Storefront | `apps/web/demo` (+ backoffice at `#/admin`) | `apps/web/storefront` | `/` |
| Staff backoffice | — (`/admin/` redirects to `/#/admin`) | `apps/web/backoffice` | `/admin/` |
| Price calculator | `apps/web/demo-calculator` | `apps/web/calculator` | `/calculator/` |
| Design Studio | `apps/web/studio` | `apps/web/studio` | `/editor/` |

## Demo Logins

| Role | Email | Password |
|---|---|---|
| Admin (+ Manager, Operator) | `admin@printshop.cz` | `staff1234` |
| Operations Manager | `manager@printshop.cz` | `staff1234` |
| Prepress | `prepress@printshop.cz` | `staff1234` |
| Customer (B2B) | `jan@printshoppro.cz` | `demo1234` |

To call admin endpoints in Swagger UI (`http://localhost:8080/docs`), call `POST /api/v1/admin/auth/login` with `{"email":"admin@printshop.cz","password":"staff1234"}`, then click **Authorize** and paste `session.token`.

## Builds

| Command | Result |
|---|---|
| `pnpm build:web demo` | GitHub Pages site → `out/site` |
| `pnpm build:web prod` | Docker image site → `out/site-prod` |
| `pnpm build:web` | both sites |
| `pnpm build:server` | production server in one file → `out/server/main.js` (dependencies and SQL migrations included) |
| `./scripts/build-docker.sh` | local `backend` + `web` Docker images (see [staging guide](deploy/staging/staging-deployment.md)) |

Run the production server (requires `DATABASE_URL`; always PostgreSQL and ARES; bootstraps only catalog & pricing):

```bash
pnpm build:server
DATABASE_URL=postgresql://localhost:5432/printcraft node --enable-source-maps out/server/main.js
```

## Database

On first boot every bounded context migrates its own schema and data is seeded once (`SEED_DEMO_DATA=false` limits the
dev server to catalog & pricing). Uploaded files live in `./data/blobs`.

```bash
docker compose up -d postgres   # start
docker compose stop postgres    # stop, data kept
docker compose down -v          # wipe
```

## E-mail inbox

- **File drop (no Docker):** `MAIL=file pnpm dev:server` writes `.html` / `.eml` files to `./data/mail`.
- **Mailpit** (SMTP catcher with a web UI at `http://localhost:8025`):
  ```bash
  docker compose up -d mailpit
  MAIL=smtp SMTP_HOST=localhost SMTP_PORT=1025 SMTP_SECURITY=plain pnpm dev:server
  ```

## Calculator widget embedding

Pass `apiBaseUrl` as a mount option or set `window.__API_BASE_URL__` (defaults to the page origin):

```js
MPCalculator.mount("#calculator-root", { lang: "cs", apiBaseUrl: "http://localhost:8080" })
```

## Server Environment Variables

Configuration comes from **environment variables only** (`ConfigReaders` in `apps/server/prod/src/config-readers.ts`). Every invalid variable is reported together at startup.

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
| SMTP server (`MAIL=smtp`) | `SMTP_HOST` (required), `SMTP_PORT`, `SMTP_SECURITY` (`starttls`/`tls` = `smtps`/`plain`), `SMTP_USER`, `SMTP_PASSWORD` | port by security: `587` / `465` / `25` | all |
| Manufacturing PDF engine | `PDF_RENDERER` (`auto`/`stub`) | `auto`; both mean the stub renderer, any other value fails at startup | all |

`prod` = `apps/server/prod`, `dev-postgres` = `apps/server/dev/src/postgres-main.ts`, `dev` = both dev entrypoints.

## Checks and tests

```bash
pnpm verify-deps                          # layering rules + undeclared imports (no compilation)
pnpm typecheck                            # browser/isomorphic code, then Node code and tests
pnpm lint                                 # Biome; `pnpm format` fixes
pnpm test                                 # everything (database suites need Docker/Podman)
pnpm vitest run --project ui              # jsdom UI suites; --project node for the rest
pnpm vitest run apps/runtime/showcase     # one folder: whole-platform facade specs in memory
pnpm vitest run modules/ordering/02-o-db  # in-memory vs PostgreSQL contract
pnpm vitest run apps/server               # live HTTP end-to-end, configuration, PostgreSQL runtime
pnpm vitest modules/pricing               # watch mode
```

Database suites (`modules/*/02-o-db`, `platform/db`, `apps/server/*`) share a throwaway PostgreSQL 17 container through
Testcontainers. To use an existing server instead, set
`TEST_DATABASE_URL=postgresql://postgres:secret@127.0.0.1:5432/postgres` (the role needs `CREATEDB`).

## See also

- [docs/architecture/persistence-and-http-api.md](docs/architecture/persistence-and-http-api.md) — persistence, migrations and HTTP API design
- [deploy/staging/staging-deployment.md](deploy/staging/staging-deployment.md) — staging deployment (Docker Compose + Cloudflare Tunnel)
- [docs/guides/troubleshooting.md](docs/guides/troubleshooting.md) — known issues and solutions
