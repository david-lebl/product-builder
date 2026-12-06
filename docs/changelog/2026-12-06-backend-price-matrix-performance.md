# 2026-12-06 — Price Matrix Performance (Postgres)

**PR:** perf/backend-price-matrix
**Author:** agent (Claude)
**Type:** refactoring

## Summary

With `--storage=postgres`, `quotePriceMatrix` (and every per-preset quote) re-read and re-decoded the catalog,
ruleset and pricelist JSONB documents and drew a DB sequence value for every cell, sequentially. Configuration
documents are now cached in memory (invalidated by the service's own writes) and matrix rows are priced in
parallel with one quote-ID draw per matrix.

| Flyers preset, CZK, guest (local Postgres 17 container) | Before | After |
|---|---|---|
| 12-quantity matrix, warm | 96 DB round trips, ~173 ms | 1 round trip, ~7 ms |
| 12-quantity matrix, first call | 96 round trips, ~268 ms | 3 round trips, ~45–98 ms |
| Default 5 tiers (what the UI sends) | 40 round trips, ~74 ms | 1 round trip, ~4 ms |
| `pricePreset` | 8 round trips, ~28 ms | 2 round trips, ~5 ms |

## Changes Made

- `backend/shared/…/CachedValue.scala` (new) — thin read-through, invalidatable, single-flight cache over Kyo's `AtomicRef` + `Promise`.
- `backend/catalog/01-c-core/…/CatalogRepository.scala` — `CatalogRepository.cached` decorator; `CatalogDb.service` uses it.
- `backend/pricing/01-c-core/…/CachedPricingRepositories.scala` (new) — caching decorators for pricelists,
  customer agreements and cost sheets (whole set loaded via `listAll`, lookups in memory); `PricingDb.service` uses them.
  Promo codes stay uncached (usage counters).
- `StorefrontFacade.quotePriceMatrix` — rows evaluated with `Async.foreach(…, concurrency = 8)` (order preserved,
  savings computation unchanged); one `IdSequence` draw per matrix, cell quote IDs `q-<n>-<row>.<speed>`.
- `backend/platform/…/Database.scala` — `blockCount` diagnostic (number of `run`/`tx`/`attempt` blocks ≈ round trips).
- Tests: `CachedValueSpec`; cached-Postgres variants + "read once, re-read after write" tests in the catalog and
  pricing contract specs; `backend/app-dev` `PriceMatrixPerformanceSpec` (query budget & timing, matrix equals the
  per-cell `configureAndQuote` reference, admin pricelist/category edits visible on the next request).
- `docs/backend-persistence-and-http-api.md` — caching & single-instance assumption.

## Decisions & Rationale

- Caching as repository decorators in the context cores keeps ports and services unchanged and works for any
  adapter; the in-memory sample adapters don't need it.
- Invalidate-on-write (not write-through) — simplest correct semantics; a racing load is never cached.
- No batch `configure` API: with the cache, `configure` reads from memory, so a snapshot-passing API added no benefit.
- `StorefrontFacade` signatures untouched (UI owned by another agent).

## Issues Encountered

- `kyo.Cache.memo` handles single-flight deduplication but does not expose key removal (and `Cache` uses bounded CLOCK eviction, which is unnecessary overhead for a single slot); `CachedValue` stores the in-flight `Promise` in Kyo's safe `AtomicRef[Maybe[Promise[A, Any]]]` with atomic `updateAndGet` for race-free failure cleanup.

## Follow-up Items

- [ ] Version-checked or `LISTEN/NOTIFY` invalidation before running multiple API instances.
- [ ] Optional batch preset-quote endpoint for the product detail page (out of scope here).
