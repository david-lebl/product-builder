# 2026-12-29 — Go backend

## Summary

Added `go/`, a wire-compatible rewrite of the whole JVM backend in Go 1.27. It serves the unchanged Scala.js frontend; the
Scala sources stay the specification. Manufacturing PDFs are the only stub.

## Highlights

- One package per bounded context, both BFFs, seeds, demo data and one binary (`mp-server prod | dev-memory | dev-postgres`).
  A test enforces the layering rules that `verifyDeps` enforces for Scala.
- The SQL migrations are reused unchanged. Storage tests run against memory and PostgreSQL 17.
- Parity is held by JSON fixtures, 391 recorded HTTP exchanges and the Scala `PlatformE2ESpec` (`GO_SERVER_BIN`).
- CI job "Go backend"; image `deploy/Dockerfile.backend-go`.

## Decisions

- Standard library first (`net/http`, `encoding/json/v2`, `log/slog`), plus `pgx` and `apd`.
- Garbage collector percentage 400 unless `GOGC` is set: more throughput for about 80 MiB more memory.
- 30 s deadline on every database statement, 3 s for `/readyz`; requests are aborted 15 s after SIGTERM.

## Known differences and follow-ups

- Stricter than Scala: an explicit `null` for a field with a default, duplicate JSON names and decimals above 60 digits
  are refused with 400.
- Shared with Scala, not fixed here: parallel checkouts of one cart create several orders, and a single-use promo code can
  be redeemed more than once that way.
