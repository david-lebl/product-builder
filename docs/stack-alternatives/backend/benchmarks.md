# Backend Alternatives — Benchmarks

Measured 2026-12-10 and 2026-12-11 for the alternatives in [README.md](README.md). Every new alternative should be measured
the same way, in the same session as the one it is compared with, and get a column here.

| Label | Branch / commit | Backend stack |
|---|---|---|
| **Kyo** | `kyo-backend` = `develop` @ `6024fb4a` | Kyo 1.0.0-RC7: kyo-http, kyo-sql, kyo-schema |
| **ZIO** | PR #306 (`refactor/backend-to-zio` @ `6d6186c3`) | ZIO 2, zio-http, Magnum, zio-schema JSON |
| **ZIO + jsoniter** | `zio-backend` = PR #307 @ `dada046a` | as ZIO, JSON encoded by jsoniter-scala |
| **cats-effect** | `cats-backend` (based on `develop` @ `75d16fd9`) | cats-effect 3, http4s Ember + Tapir, Doobie, circe |

## Results

Three sessions on the same machine: **Kyo vs ZIO**, then **ZIO vs ZIO + jsoniter** (2026-12-10), then **Kyo vs
ZIO + jsoniter vs cats-effect** (2026-12-11, [below](#session-3-kyo-vs-zio--jsoniter-vs-cats-effect)). ZIO was
measured in the first two, Kyo and ZIO + jsoniter in the third; the spread between their runs shows the noise.

### Throughput and latency

In-memory dev server (`MemoryMain`), 32 connections, 8 s warm-up + 20 s measured, requests/s (p99 latency).
A second run (15 s) of catalog and quote agreed within a few percent.

| Endpoint | Kyo | ZIO (session 1) | ZIO (session 2) | ZIO + jsoniter |
|---|---|---|---|---|
| `GET /healthz` | 121.3 k (0.51 ms) | 111.7 k (0.62 ms) | 111.6 k (0.62 ms) | 113.1 k (0.61 ms) |
| `GET /api/v1/storefront/catalog` (63–66 KB JSON) | 32.1 k (2.15 ms) | 23.3 k (4.73 ms) | 27.0 k (4.01 ms) | **53.1 k (1.36 ms)** |
| `POST /api/v1/storefront/builder/preset-quote` | 78.5 k (0.92 ms) | 64.0 k (1.20 ms) | 66.6 k (1.18 ms) | 77.2 k (1.00 ms) |
| 16 MiB upload over HTTP, best of 5 | 0.182 s (88 MiB/s) | 0.077 s (208 MiB/s) | 0.078 s (205 MiB/s) | 0.078 s (205 MiB/s) |

### Startup and memory

| | Kyo | ZIO | ZIO + jsoniter |
|---|---|---|---|
| Dev server start → first `/healthz` 200 (3 runs) | 1.56–1.63 s | 2.24–2.70 s | 2.30–2.45 s |
| RSS idle after start | 770–940 MB | 650–690 MB | 655–700 MB |
| RSS after the load runs | 1 640 MB, 2 060 MB a few minutes later | 1 160–1 300 MB, 860 MB a few minutes later | 1 250 MB |

RSS is the JVM's heap sizing with default GC settings, not a leak test.

### Build, tests and artifacts

Cold `./mill` in a fresh checkout, one run each (±10 %).

| | Kyo | ZIO | ZIO + jsoniter |
|---|---|---|---|
| `./mill -k __.compile` (JVM + JS, tests included) | 109 s | 91–94 s | 93 s |
| `./mill -k __.test` (after compile) | 23 s | 29 s | 29 s |
| Test cases | 487 | 488 | 495 |
| `apps.server.prod.assembly` jar | 124.8 MB (127 jars) | 114.4 MB (143 jars) | 117.2 MB |
| `/openapi.json` | 32.8 MB (schemas inlined) | 0.42 MB (600 component schemas) | 0.42 MB (identical) |
| Documented operations | 137 | 133 (plain download routes + `/docs` not listed) | 133 |

### Browser bundles (`fullLinkJS`)

Raw / gzip -9, in MB. The UI is Kyo on every branch; the ZIO branches also link ZIO for the facades.

| Bundle | Kyo | ZIO | ZIO + jsoniter |
|---|---|---|---|
| demo (storefront + backoffice, in-memory) | 8.52 / 1.64 | 8.30 / 1.70 | 7.86 / **1.59** |
| demo-calculator | 3.67 / **0.84** | 3.81 / 0.89 | 3.81 / 0.89 |
| storefront (HTTP) | 8.19 / 1.36 | 6.44 / 1.30 | 5.70 / **1.19** |
| backoffice (HTTP) | 9.23 / 1.49 | 6.66 / 1.33 | 5.97 / **1.25** |
| calculator (HTTP) | 5.36 / 0.95 | 4.48 / 0.97 | 3.74 / **0.86** |
| studio | 5.25 / 1.01 | 4.85 / 1.09 | 4.37 / **1.00** |

### Session 3: Kyo vs ZIO + jsoniter vs cats-effect

2026-12-11. All three servers ran side by side; Kyo and ZIO + jsoniter were rebuilt from fresh checkouts in the same
session, so these columns compare directly. Kyo's and ZIO + jsoniter's numbers match their 2026-12-10 runs within
about 5 %.

| Endpoint (requests/s, p99) | Kyo | ZIO + jsoniter | cats-effect |
|---|---|---|---|
| `GET /healthz` | **121.1 k (0.50 ms)** | 112.0 k (0.62 ms) | 96.8 k (0.87 ms) |
| `GET /api/v1/storefront/catalog` | 26.1 k (2.78 ms), 66 KB | **52.6 k (1.39 ms)**, 64 KB | 14.7 k (5.55 ms), 71 KB |
| `POST /api/v1/storefront/builder/preset-quote` | 74.6 k (0.95 ms) | **75.0 k (0.99 ms)** | 52.7 k (1.90 ms) |
| 16 MiB upload over HTTP, best of 5 | 0.191 s (84 MiB/s) | 0.078 s (206 MiB/s) | **0.073 s (220 MiB/s)** |

| | Kyo | ZIO + jsoniter | cats-effect |
|---|---|---|---|
| Dev server start → first `/healthz` 200 (3 runs, alternating) | **1.63–1.87 s** | 2.27–2.34 s | 1.86–2.64 s (first run cold) |
| RSS 3 s after start | 975–1 040 MB | 345–375 MB | 365–375 MB |
| RSS right after the load runs | 1 850 MB | **1 250 MB** | 1 610 MB, 1 990 MB a few minutes later |
| `./mill -k __.compile`, cold, fresh checkout | 111 s | **99 s** | 104 s |
| `./mill -k __.test` (after compile) | **22 s** | 30 s | 30 s |
| Test cases | 487 | 495 | 487 |
| `apps.server.prod.assembly` jar | 124.9 MB (127 jars) | **117.2 MB** (145 jars) | 145.6 MB (177 jars) |
| `/openapi.json` | 32.8 MB | 0.42 MB | **0.28 MB** (957 component schemas, all 137 operations) |

Browser bundles (`fullLinkJS`, raw / gzip -9, MB; Kyo and ZIO + jsoniter from the table above):

| Bundle | Kyo | ZIO + jsoniter | cats-effect |
|---|---|---|---|
| demo | 8.52 / 1.64 | 7.86 / 1.59 | 7.68 / **1.56** |
| demo-calculator | 3.67 / **0.84** | 3.81 / 0.89 | 3.62 / 0.85 |
| storefront | 8.19 / 1.36 | 5.70 / 1.19 | 5.40 / **1.12** |
| backoffice | 9.23 / 1.49 | 5.97 / 1.25 | 5.70 / **1.18** |
| calculator | 5.36 / 0.95 | 3.74 / 0.86 | 3.50 / **0.80** |
| studio | 5.25 / 1.01 | 4.37 / 1.00 | 4.20 / **0.95** |

Where cats-effect's catalog time goes (JFR, 15 s of catalog load): about 70 % of CPU samples are in circe:
building the `Json` tree (`ConfiguredEncoder`, `JsonObject`) and printing it to a `String` (`Printer`), which
http4s then encodes again to UTF-8 (8 %). cats-effect, fs2 and http4s together are a few percent. The 71 KB body also
carries 259 `null`s for absent `Option`s that kyo-schema and jsoniter leave out
([typelevel findings #16](../../analysis/typelevel-ecosystem-findings.md)).

## Findings

- **cats-effect** has the fastest uploads (220 MiB/s, on par with ZIO, 2.6× Kyo), the smallest OpenAPI document and
  browser bundles, and idle memory as low as ZIO's. JSON-heavy responses are its weak spot: with circe the catalog
  runs at 56 % of Kyo's throughput and 28 % of ZIO + jsoniter's, quotes at 70 %. The framework path (`/healthz`, Tapir
  on Ember) is 14–20 % slower than the other two. Swapping circe's encoding for jsoniter-scala, as `zio-backend` did,
  is the obvious next step (see [cats-backend.md](cats-backend.md)).

- **Kyo** is fastest on the framework path (`/healthz` +8 %) and starts 0.7 s sooner, but it uses the most memory,
  uploads at less than half the speed, and its OpenAPI document is 80× larger.
- **ZIO with zio-schema JSON** loses 18 % on quotes and 28 % on the catalog: zio-schema-json encodes the
  catalog more slowly. Uploads are 2.4× faster than Kyo once binary parts are declared as
  `inStream[Chunk[Byte]]` (see [zio-ecosystem-findings.md](../../analysis/zio-ecosystem-findings.md) #1).
- **ZIO + jsoniter** closes that gap: catalog throughput doubles (+65 % over Kyo, p99 1.4 ms vs 2.2 ms) and quotes
  are within 2 % of Kyo. It also has the smallest browser bundles except demo-calculator.
- Build times are a wash. Tests take 6 s longer on ZIO (Testcontainers + ZIO Test start-up).

## Method

- **Machine:** 12-core Apple Silicon, 32 GB RAM, macOS. Servers on JDK 25.0.5.1 with default flags; Mill runs
  Temurin 25.0.1. The load generator ran on the same host. Another session's idle Mill daemon was running.
- **Checkouts:** each commit in its own fresh `git worktree`, built one after the other (never in parallel).
  In session 3 the cats-effect checkout was a copy of the branch's working tree without `out/` (not yet committed).
- **Server:** `./mill show apps.server.dev.launcher` → `scripts/backend-bench/start_server.py` with
  `COMPANY_REGISTRY=sample`. Both servers ran side by side during the load runs, on different ports, loaded one
  at a time, alternating per endpoint.
- **Load:** `scripts/backend-bench/Load.java`: closed loop, HTTP/1.1 keep-alive, 32 connections. `ab` can't be
  used, because it speaks HTTP/1.0 and kyo-http doesn't answer that.
- **Quote body:** `{"categoryId":"cat-tshirts","presetId":"preset-tshirt-dtg-cotton","currency":"CZK"}`, with
  `"currency":{"CZK":{}}` for Kyo and cats-effect (kyo-schema, and circe configured to match it, wrap every enum
  case). Likewise `upload.py` takes `'{"Original":{}}'` for both.
- **Upload:** `scripts/backend-bench/upload.py`: 16 MiB PDF-signed file, parts of 8 MiB, local file blob store.
- **Profile:** `jcmd <pid> JFR.start settings=profile` during a load run, then `jfr print --events jdk.ExecutionSample`.
- **Bundles:** `./mill apps.web.<bundle>.fullLinkJS`, then `wc -c` and `gzip -9c | wc -c` on `main.js`.

### Reproduce

```bash
# in each alternative's checkout
./mill apps.server.dev.launcher                       # path: ./mill show apps.server.dev.launcher
python3 scripts/backend-bench/start_server.py <launcher> 18091 /tmp/bench-a /tmp/bench-a.log   # → "<secs> <pid>"

# warm up, then measure (repeat per endpoint and server, alternating)
java scripts/backend-bench/Load.java http://127.0.0.1:18091/healthz 32 8
java scripts/backend-bench/Load.java http://127.0.0.1:18091/healthz 32 20
java scripts/backend-bench/Load.java http://127.0.0.1:18091/api/v1/storefront/catalog 32 20
java scripts/backend-bench/Load.java http://127.0.0.1:18091/api/v1/storefront/builder/preset-quote 32 20 quote.json
python3 scripts/backend-bench/upload.py 18091 '"Original"' 16777216 5
ps -o rss= -p <pid>                                   # KiB
```

The scripts live on `develop`; copy `scripts/backend-bench/` into an alternative's checkout if it predates them.
