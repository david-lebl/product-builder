# Local Development Guide

This guide covers the local development runner [`scripts/dev.scala`](scripts/dev.scala) (`scala-cli`) for building and running every supported combination of the PrintCraft Studio frontend, backend API, PostgreSQL database, and GitHub Pages site.

## Prerequisites

- **JDK 25** — provisioned automatically: `build.mill` pins `//| mill-jvm-version: temurin:25.0.1`, so `./mill` downloads and uses Temurin 25 regardless of the shell's `java` ([`.sdkmanrc`](.sdkmanrc) remains for IDEs/other tools)
- **Mill 1.1.3** (via the bundled [`./mill`](mill) wrapper)
- **Scala CLI** (`scala-cli`) — no `python3` or `curl` needed (uses the JDK's built-in HTTP server & client)
- **Docker** (or Podman with Compose) — only required for PostgreSQL/Mailpit modes (`fullstack`, `backend-db`, `db *`, `--mailpit`) and DB test suites

Make sure the script is executable (already set in git):

```bash
chmod +x scripts/dev.scala
```

## Available Combinations

| Command | Frontend | Backend API | PostgreSQL | Use Case |
|---|---|---|---|---|
| `./scripts/dev.scala frontend` | Yes (static) | No | No | Fastest UI work; runs on bundled in-memory `SampleShowcaseRuntime` |
| `./scripts/dev.scala frontend-api` | Yes (HTTP) | Yes (`memory`) | No | Test HTTP client/server integration without Docker |
| `./scripts/dev.scala fullstack` | Yes (HTTP) | Yes (`postgres`) | Yes | Full production-like local stack with persistent DB |
| `./scripts/dev.scala backend` | No | Yes (`memory`) | No | API / Swagger UI development without DB |
| `./scripts/dev.scala backend-db` | No | Yes (`postgres`) | Yes | API / Swagger UI development with persistent DB |
| `./scripts/dev.scala db up` | No | No | Yes | Start PostgreSQL container only (e.g. for running tests or IDE) |
| `./scripts/dev.scala db down` | No | No | Stopped | Stop PostgreSQL container (preserves volume) |
| `./scripts/dev.scala db reset` | No | No | Fresh | Wipe PostgreSQL volume and start a clean database |
| `./scripts/dev.scala site [dir]` | Yes (prod) | No | No | Build all 4 `fullLinkJS` bundles & assemble static site (default: `--mode=demo`, `out/site`; pass `--mode=api` for HTTP-only Docker web image) |
| `./scripts/dev.scala build` | Optional | Optional | No | Build frontend bundles and compile backend without starting servers |
| `./scripts/dev.scala test` | — | — | — | Run `./mill __.test` or a specific Mill test target |
| `./scripts/dev.scala format [--check]` | — | — | — | Run scalafmt (`reformatAll` / `checkFormatAll`) |

## Quick Start Examples

### 1. Frontend Alone (Static In-Memory Mode)

Builds all four static demo Scala.js apps (`ui-demo`, `ui-admin-demo`, `ui-calculator-demo`, `ui-editor`) with `fastLinkJS` and serves them directly (zero-copy) from `modules/<app>/src/main/resources/` and `out/<module>/fastLinkJS.dest/` on port `3000`:

```bash
./scripts/dev.scala frontend
```

Open:
- Storefront: `http://localhost:3000/`
- Standalone Staff Backoffice: `http://localhost:3000/admin/`
- Embeddable Price Calculator: `http://localhost:3000/calculator/`
- Design Studio (visual editor; the storefront's "Design online" opens it in an iframe): `http://localhost:3000/editor/`

To build and serve only a single app (faster incremental linking), optionally with `--watch` to automatically re-link on Scala source changes:

```bash
./scripts/dev.scala frontend --app ui --watch
./scripts/dev.scala frontend --app admin --port 3001
./scripts/dev.scala frontend --app calculator
```

To build/link without starting the HTTP server:

```bash
./scripts/dev.scala frontend --build-only
```

### 2. Frontend + Backend (In-Memory, No Database)

Starts the Kyo HTTP backend with `--storage=memory` on port `8080`, waits for `/healthz`, injects `window.__API_BASE_URL__ = "http://localhost:8080"` into `index.html` on the fly in memory, and serves the frontend on port `3000` (add `--watch` to auto-relink UI changes while developing):

```bash
./scripts/dev.scala frontend-api
./scripts/dev.scala frontend-api --watch
```

Press `Ctrl+C` to stop the frontend server, backend server, and (if enabled) Mill watcher cleanly.

### 3. Frontend + Backend + PostgreSQL (Full Stack)

Starts PostgreSQL via `docker compose up -d postgres`, waits for `pg_isready`, starts the backend with `--storage=postgres` (running schema migrations and sample-data seeding on first boot), and serves the frontend connected to the API:

```bash
./scripts/dev.scala fullstack
```

Press `Ctrl+C` to stop the frontend and backend servers (PostgreSQL keeps running in Docker; run `./scripts/dev.scala db down` to stop it or `./scripts/dev.scala db reset` to wipe the volume).

### 4. Backend Alone

```bash
# In-memory storage (Swagger UI at http://localhost:8080/docs)
./scripts/dev.scala backend

# PostgreSQL storage
./scripts/dev.scala backend-db
```

## Options Reference

| Flag | Environment Variable | Default | Description |
|---|---|---|---|
| `--app=<target>` | `APP` | `all` | Frontend target(s): `all`, `ui` (includes the editor it embeds), `admin`, `calculator`, `editor` |
| `--mode=<demo\|api>` | — | `demo` | Bundle flavor for `site` / `build`: `demo` (static in-memory, default) or `api` (HTTP-only; shorthand: `--api`) |
| `--port=<port>` | `FRONTEND_PORT` | `3000` | Port for the static frontend HTTP server |
| `--api-port=<port>` | `API_PORT` | `8080` | Port for the backend API server |
| `--prod`, `--full` | `LINK_MODE=full` | `fast` | Use Scala.js `fullLinkJS` instead of `fastLinkJS` |
| `--build-only` | — | `false` | Build/link targets without starting servers |
| `--watch` | — | `false` | Watch Scala UI sources via `./mill -w` and re-link automatically (`frontend`, `frontend-api`, `fullstack`) |
| `--no-seed` | — | `false` | Skip automatic sample-data seeding on backend boot |
| `--mailpit` | — | `false` | Start Mailpit via Docker Compose and route backend SMTP to `localhost:1025` (Web UI: `http://localhost:8025`) |
| `--db-url=<url>` | `DATABASE_URL` | `postgresql://localhost:5432/printcraft` | PostgreSQL connection URL |
| `-h`, `--help` | — | — | Print usage information |

## Demo Logins

| Role | Email | Password |
|---|---|---|
| Admin (+ Manager, Operator) | `admin@printshop.cz` | `staff1234` |
| Operations Manager | `manager@printshop.cz` | `staff1234` |
| Prepress | `prepress@printshop.cz` | `staff1234` |
| Customer (B2B) | `jan@printshoppro.cz` | `demo1234` |

## See Also

- [docs/running-the-platform.md](docs/running-the-platform.md) — Manual Mill commands, server flags, and test container details
- [docs/backend-persistence-and-http-api.md](docs/backend-persistence-and-http-api.md) — Persistence, migrations, and HTTP API architecture
- [docs/ui-guide.md](docs/ui-guide.md) — Frontend build and test details
