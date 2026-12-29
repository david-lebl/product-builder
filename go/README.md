# PrintCraft backend in Go

The whole JVM backend (`modules/`, `platform/`, `apps/runtime/`, `apps/server/`) rewritten in Go. The Scala.js frontend
is unchanged and cannot tell the difference: URLs, JSON, status codes and messages are the same, and so is the database
schema, so either server can run on a database the other one created.

[CONVENTIONS.md](CONVENTIONS.md) has the package layout and the rules for the code.

## Run

Go 1.27.

```bash
go run ./cmd/mp-server dev-memory                      # everything in memory, with demo data
docker compose up -d postgres                          # from the repository root
go run ./cmd/mp-server dev-postgres                    # the same demo on PostgreSQL
DATABASE_URL=… go run ./cmd/mp-server prod             # PostgreSQL, seeds only catalog and prices

go run ./cmd/mp-server --help                          # host, port and rate limit flags
```

The server prints `Listening on http://…` on stdout and logs to stderr. SIGTERM and Ctrl-C finish the requests in
progress first. Port 8080 is where `./scripts/dev.scala frontend-api --watch` expects the API.
[`deploy/Dockerfile.backend-go`](../deploy/Dockerfile.backend-go) replaces `Dockerfile.backend` one to one.

## Configuration

Names, defaults and error messages are those of the Scala server; every invalid variable is reported at once.

| Variables | Meaning |
|---|---|
| `HOST`, `PORT`, `CORS_ORIGINS` | listen address (`0.0.0.0:8080`); `*` or one browser origin |
| `DATABASE_URL`, `_USER`, `_PASSWORD`, `_POOL_SIZE` | PostgreSQL; the URL is required by `prod` |
| `BLOB_STORAGE` = `file` \| `gcs`, `BLOB_DIR`, `GCS_*` | store of uploaded files (`./data/blobs`) |
| `MAIL` = `log` \| `smtp` \| `file` (development), `MAIL_DIR`, `SMTP_*`, `MAIL_FROM`, `MAIL_FROM_NAME`, `MAIL_REPLY_TO`, `MAIL_ALLOW_SUFFIXES` | customer e-mails |
| `STOREFRONT_URL` | links in e-mails |
| `COMPANY_REGISTRY` = `ares` \| `sample`, `SEED_DEMO_DATA` | development only |
| `LOG_LEVEL` | `debug`, `info` (default), `warn`, `error` |

## How parity is checked

1. **Fixtures** ([fixtures/README.md](fixtures/README.md)), exported from the Scala codecs and the running Scala server:
   every value must survive decoding and encoding unchanged, and every error must have the recorded message and status.
2. **Recorded HTTP exchanges**: all 391 are replayed against the Go handlers and compared by status, headers and body.
3. **Ported specs**: the scenarios of the Scala tests. Storage tests run in memory and on PostgreSQL.
4. **`PlatformE2ESpec`**: the Scala end-to-end spec drives the Go binary through the HTTP clients of the frontend.

```bash
go vet ./... && go test -race ./...        # needs Docker, or TEST_DATABASE_URL with CREATEDB

# from the repository root
(cd go && go build -o ../out/mp-server ./cmd/mp-server)
GO_SERVER_BIN=$PWD/out/mp-server ./mill apps.server.dev.test.testOnly mpbuilder.app.dev.PlatformE2ESpec
```

Restart the Mill daemon (`./mill shutdown`) after changing the variable.

## Differences from the Scala server

- Manufacturing PDFs come from a stub renderer; `PDF_*` variables have no effect.
- `/openapi.json` serves the document exported from Scala instead of generating one.
- Changes of carts, orders and designs are atomic, where Scala reads and writes in two steps.
- Statements have a 30-second deadline, `/readyz` answers within 3 seconds, and a shutdown aborts what still runs after
  15 seconds.
- A few unusual requests get another answer: an explicit `null` for a field with a default value is a 400 (Scala takes
  the default), duplicate JSON names are refused, decimals are limited to 60 digits, and the byte offsets in messages about
  malformed bodies can differ.
