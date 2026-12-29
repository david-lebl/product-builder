# JSON codecs on jsoniter-scala (cats-native)

Ports the circe → jsoniter-scala migration of `cats` (#380) to the Scala Native branch. circe is left only in the
JVM-only OpenAPI generator (`openapi-circe`).

## What changed

- `modules/json`, both `01-i-http-api` codecs, `api-kernel`, ARES mapping, HTTP client: same code as on `cats`.
- `platform/db`: `SqlColumns.json` is a Skunk `Codec.simple` over jsoniter; `skunk-circe` is gone.
- `platform/blob`: `GcsBlobStorage` reads and writes the GCS JSON through small private case classes, covered by the new
  `GcsBlobStorageSpec` (the adapter had no tests for its JSON).
- **Scala Native pinned to 0.5.13** (was 0.5.14), see below.
- `DesignCodecsSpec`: a regex lookahead, unsupported on Scala Native, made one test fail there before this change too.

**Wire format:** `None` and fields equal to their default are now omitted. All other values are unchanged.

## Why Scala Native 0.5.13

0.5.14 introduced compact object headers: in multithreaded programs array data starts 8 bytes earlier. jsoniter-scala (all
versions up to 2.45.0) hard-codes the old offset in `ByteArrayAccess`, so its 2-, 4- and 8-byte writes land in the wrong
place and the JSON is corrupt. JVM and Scala.js are not affected. No dependency needs more than 0.5.12. jsoniter-scala
has fixed it on `master`; the release is planned as 2.46.0 for early January 2027 ([#1530](https://github.com/plokhotnyuk/jsoniter-scala/issues/1530)). The pin itself costs
7–12 % throughput.

## Benchmark

2026-12-27, Apple M6, same method as `alternatives/benchmarks.md` on `develop`: in-memory server, `release-fast`,
32 users, 8 s warm-up + 20 s, median of three rotating rounds, no failed requests. Rounds agree within about 1.5 %.

| | circe, SN 0.5.14 (before) | circe, SN 0.5.13 | jsoniter, SN 0.5.13 (after) | Before → after |
|---|---:|---:|---:|---:|
| Catalog req/s | 6.25 k | 5.82 k | **14.87 k** | **2.4×** |
| Catalog p99 | 11.85 ms | 13.52 ms | **5.31 ms** | −55 % |
| Catalog CPU per request | 1 441 µs | 1 559 µs | **671 µs** | −53 % |
| Catalog payload | 70.9 KB | 70.9 KB | **58.6 KB** | −17 % |
| Price quote req/s | 32.5 k | 28.5 k | **35.2 k** | +8 % |
| Price quote p99 | 3.00 ms | 3.44 ms | 2.95 ms | −2 % |
| Price quote CPU per request | 274 µs | 320 µs | **242 µs** | −12 % |
| `/healthz` req/s | **59.1 k** | 54.6 k | 54.0 k | −9 % |
| Upload 16 MiB | 200 MiB/s | 192 MiB/s | 197 MiB/s | −2 % |
| Memory idle / after load | 28 / 215 MiB | 31 / 297 MiB | 28 / 213 MiB | same |

## Follow-ups

- When jsoniter-scala 2.46.0 is out: raise it, return to the current Scala Native and measure again.
