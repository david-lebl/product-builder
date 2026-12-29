# Benchmarks

One session on 2026-12-26 covering all eight stacks; `cats-native` was measured again on 2026-12-27. These numbers replace
all earlier ones. For what they mean, see the
[overview](README.md).

**Machine:** Apple M6 (12 cores), 32 GB RAM, macOS; the load generator runs on the same host.
**Toolchains:** Temurin 25.0.1 (the version pinned in `build.mill`), Node 24.24, Rust stable, Scala Native
`release-fast` (0.5.13 on `cats-native`, 0.5.14 on `kyo-native`), Mill 1.1.3.

| Branch | Commit measured | Branch | Commit measured |
|---|---|---|---|
| `develop` | `c9c6ece1` | `typescript` | `9f7171dd` |
| `zio` | `d39aca87` | `rust` | `44e670fa` |
| `cats` | `79386c53` ([#380](https://github.com/david-lebl/product-builder/pull/380)) | `cats-native` | [#412](https://github.com/david-lebl/product-builder/pull/412) |
| `ox` | `4bb202e2` | `kyo-native` | `1d164e4b` |

## Throughput and latency

In-memory server with demo data. 32 concurrent users on keep-alive connections, 8 s warm-up, then 20 s measured. Each
stack ran three rounds on a freshly started server, one server at a time, in rotating order (`kyo-native` always last).
Median of the three rounds; no request failed.

| Stack | `/healthz` req/s | p99 | Catalog (65 KB) req/s | p99 | Price quote (5 KB) req/s | p99 |
|---|---:|---:|---:|---:|---:|---:|
| Kyo | 156.7 k | 0.37 ms | 34.0 k | 2.48 ms | 89.0 k | 0.85 ms |
| ZIO | 163.9 k | 0.48 ms | 74.4 k | 1.57 ms | 83.8 k | 1.22 ms |
| cats-effect | 135.9 k | 1.20 ms | 39.9 k | 2.15 ms | 79.9 k | 1.43 ms |
| Ox | 156.4 k | 0.89 ms | 42.7 k | 2.29 ms | 89.1 k | 1.12 ms |
| TypeScript | 168.7 k | 0.37 ms | 5.8 k | 10.70 ms | 22.6 k | 2.71 ms |
| Rust | **188.6 k** | **0.28 ms** | **87.3 k** | **1.04 ms** | **126.1 k** | **0.62 ms** |
| cats-native | 54.0 k | 2.34 ms | 14.9 k | 5.31 ms | 35.2 k | 2.95 ms |
| kyo-native | 140.2 k | 0.38 ms | 2.1 k | 48.07 ms | 21.5 k | 7.03 ms |

- `/healthz` says little about the fast servers: Rust used only about 3 of 12 cores there, so the load generator is
  probably the limit. The CPU table below separates them better.
- Rounds agree within about 5 %, except `kyo-native` (catalog 1.2–3.0 k, quotes 20.4–23.8 k).
- `kyo-native` stops for garbage collection: the slowest catalog request took 3.0–5.5 s, the slowest quote 1.8–3.0 s.
  Everywhere else the slowest request stayed below 0.14 s.
- `cats` was re-measured on the same day and machine after migrating JSON from circe to jsoniter-scala
  ([#380](https://github.com/david-lebl/product-builder/pull/380)), which raised catalog throughput **3.4×** (11.7 k →
  39.9 k req/s, p99 6.77 → 2.15 ms, payload 71 → 59 KB) and quotes **+34 %** (59.7 k → 79.9 k req/s; see
  [Typelevel #15](findings/typelevel-ecosystem-findings.md)).
- `cats-native` was measured again on 2026-12-27, same machine and method, after the same migration ([#412](https://github.com/david-lebl/product-builder/pull/412)).
  The previous build was repeated in that session and gave the numbers of 26 December within 4 %, so the row stays
  comparable. The migration needs Scala Native 0.5.13 instead of 0.5.14
  ([cats-native #9](findings/cats-native-ecosystem-findings.md)), so the control below separates the two changes:

  | `cats-native`, 2026-12-27 | `/healthz` req/s | Catalog req/s | p99 | Price quote req/s | p99 |
  |---|---:|---:|---:|---:|---:|
  | circe, Scala Native 0.5.14 (before) | **59.1 k** | 6.25 k | 11.85 ms | 32.5 k | 3.00 ms |
  | circe, Scala Native 0.5.13 (control) | 54.6 k | 5.82 k | 13.52 ms | 28.5 k | 3.44 ms |
  | jsoniter-scala, Scala Native 0.5.13 (now) | 54.0 k | **14.87 k** | **5.31 ms** | **35.2 k** | **2.95 ms** |

### CPU time per request

Approximate: server CPU time divided by requests, assuming the warm-up ran at the measured rate.

| Stack | `/healthz` | Catalog | Price quote |
|---|---:|---:|---:|
| Kyo | 13 µs | 286 µs | 68 µs |
| ZIO | 32 µs | 116 µs | 87 µs |
| cats-effect | 55 µs | 253 µs | 113 µs |
| Ox | 41 µs | 239 µs | 94 µs |
| TypeScript | **6 µs** | 172 µs | **47 µs** |
| Rust | 16 µs | **100 µs** | 59 µs |
| cats-native | 84 µs | 671 µs | 242 µs |
| kyo-native | 24 µs | 1 472 µs | 240 µs |

TypeScript is efficient per request but runs on one core, which is why its catalog and quote throughput is low. Several
processes behind a load balancer would raise it; that was not built or measured.

### Uploads

A 16 MiB file in two 8 MiB parts over HTTP into the **in-memory** blob store, on a fresh server. Best of 5 uploads,
median of three rounds.

| Kyo | ZIO | cats-effect | Ox | TypeScript | Rust | cats-native | kyo-native |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 80 MiB/s | 197 | 191 | 200 | **827** | 326 | 197 | 66 |

`kyo-native` hung (no answer within 60 s) in one of three fresh rounds and in all three rounds after the load test. The
other stacks upload equally fast after load.

### Sensitivity to the JDK build

One additional run per JVM stack on Temurin 25.0.5.1 instead of the pinned 25.0.1:

| Stack | Catalog 25.0.1 → 25.0.5.1 | Price quote 25.0.1 → 25.0.5.1 |
|---|---:|---:|
| Kyo | 34.0 k → 33.0 k | 89.0 k → 90.9 k |
| ZIO | 74.4 k → 73.4 k | 83.8 k → **107.5 k** (+28 %) |
| cats-effect | 11.7 k → **15.9 k** (+36 %) | 59.7 k → 52.0 k |
| Ox | 42.7 k → 39.9 k | 89.1 k → 86.7 k |

With one run each this is a warning, not a ranking: treat JVM differences below roughly 30 % as undecided.

## Startup, memory and artifacts

| Stack | Start until `/healthz` answers (6 starts) | Memory idle | Memory after load | Server artifact | `/openapi.json` |
|---|---:|---:|---:|---:|---:|
| Kyo | 1.63–1.97 s | 947 MiB | 2 311 MiB | 124.8 MB jar | 32.8 MB |
| ZIO | 2.38–2.62 s | 358 MiB | 1 552 MiB | 117.2 MB jar | 0.42 MB |
| cats-effect | 1.77–2.55 s | 357 MiB | 1 704 MiB | 147.1 MB jar | **0.28 MB** |
| Ox | 2.47–3.58 s | 558 MiB | 1 715 MiB | 151.3 MB jar | 0.29 MB |
| TypeScript | 0.26–0.46 s | 179 MiB | 277 MiB | **4.7 MB** JS file | **0.28 MB** |
| Rust | **0.02–0.06 s** | **16 MiB** | **23 MiB** | 34.3 MB binary | 0.42 MB |
| cats-native | 0.03–0.06 s | 28 MiB | 213 MiB | 47.9 MB binary | **0.28 MB** |
| kyo-native | 0.83–0.90 s | 1 121 MiB | 13 841 MiB | 96.1 MB binary | 32.8 MB |

- Memory is resident memory 3 s after start and right after the three load runs, before uploads. The JVM ran with default
  settings (maximum heap 8 GB), so "after load" shows how far the heap grew, not a need or a leak.
- Jars need a Java runtime and the TypeScript file needs Node; binaries need neither.
- Only the four JVM servers contain a PDF engine.
- Kyo's OpenAPI document repeats every schema inline, which also explains part of its idle memory
  ([Kyo #6](findings/kyo-ecosystem-findings.md)).

## Browser bundles

Production bundles (`fullLinkJS`; Vite for TypeScript) in MB, **gzip -9**. Backend-only stacks have none of their own.

| Bundle | Kyo | ZIO | cats-effect | Ox | TypeScript |
|---|---:|---:|---:|---:|---:|
| `demo` (in-memory) | 1.68 | 0.86 | 0.82 | 0.72 | **0.38** |
| `demo-calculator` | 0.84 | 0.51 | 0.48 | 0.41 | **0.23** |
| `storefront` | 1.39 | 0.62 | 0.70 | 0.62 | **0.21** |
| `backoffice` | 1.49 | 0.70 | 0.74 | 0.66 | **0.20** |
| `calculator` | 0.95 | 0.46 | 0.58 | 0.53 | **0.15** |
| `studio` | 1.01 | 0.54 | 0.65 | 0.58 | **0.17** |
| **All six, gzip** | 7.36 | 3.68 | 3.95 | 3.51 | **1.33** |
| All six, raw | 40.59 | 14.73 | 15.94 | 14.09 | **4.85** |
| All six, brotli -q 11 | 4.98 | 2.79 | 2.98 | 2.65 | **1.08** |

- `ox` lacks the AI assistant, so its `demo` and `storefront` are slightly smaller than they would be at feature parity.
- `cats` and `ox` include the shared Tapir client, which costs about 70 KB per HTTP bundle.

## Build and test times

| Step | Kyo | ZIO | cats-effect | Ox | TypeScript | Rust | cats-native | kyo-native |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Clean production server build | 45 s | 33 s | 55 s | 61 s | **0.4 s** | 41 s | 135 s \* | 162 s |
| Recompile all UI code, warm compiler | 48 s | 5.6 s | 6.1 s | 4.6 s | **0.9 s** \*\* | — | — | — |
| Link all six browser bundles | 142 s | 56 s | 56 s | 53 s | **1.9 s** | — | — | — |
| Whole test suite, already compiled | 21 s | 27 s | 27 s | hangs | **18 s** | **18 s** | not run | not run |
| Test cases passed | 500 | 508 | 510 | 444 \*\*\* | 3 224 | 593 | not run | not run |

\* Includes the in-memory server. Building the production server first hung in dependency resolution for 30 minutes
([cats-native #8](findings/cats-native-ecosystem-findings.md)).
\*\* Type-checks the whole repository, not only the UI.
\*\*\* The other two UI suites (`ui.storefront`, `ui.e2e`) hang.

- Clean builds start from an empty output folder with dependencies already downloaded. One run each.
- The UI recompile covers `ui/` and `apps/web/` including tests, best of two. Kyo compiles its UI twice, for the JVM and
  for JavaScript.
- Test counts are not comparable across languages: many TypeScript cases are generated from golden files, and the Rust
  suite covers only the backend.

## Code size

Lines in `src`, including blanks and comments. "Backend" is `modules/`, `platform/`, `apps/server` and `apps/runtime`.

| | Kyo | ZIO | cats-effect | Ox | TypeScript | Rust | cats-native | kyo-native |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Backend, main | 36.7 k | 38.0 k | 38.7 k | 38.8 k | **30.3 k** | 56.4 k \* | 40.0 k | 34.8 k |
| Backend, tests | 13.6 k | 13.9 k | 14.1 k | 13.4 k | 14.7 k | 29.4 k \* | 14.3 k | 13.0 k |
| UI, main | 36.7 k | 37.6 k | 37.1 k | 38.6 k | 37.7 k | — | — | — |
| UI, tests | 4.9 k | 4.9 k | 5.3 k | 4.3 k | 7.9 k | — | — | — |

\* Split by folder, so Rust's inline test modules count as main code. The Scala JVM stacks include about 1.8 k lines for
PDF rendering that the others do not have.

## Reproduce

The runner is [`scripts/backend-bench`](../scripts/backend-bench) (Gatling). Use one checkout per branch and never run
two things at once.

```bash
bench() { scala-cli run scripts/backend-bench -- "$@"; }     # from a develop checkout; no arguments: usage

# Launcher per stack
./mill show apps.server.dev.launcher                                          # develop, zio, cats, ox
cargo build --release --locked -p mp-server                                   # rust: `mp-server dev-memory`
node apps/server/dev/src/memory-main.ts                                       # typescript
SCALANATIVE_MODE=release-fast ./mill apps.server.memory.nativeLink            # cats-native
NATIVE_RELEASE_MODE=release-fast ./mill -j 2 apps.server.dev.nativeLink       # kyo-native

export JAVA_HOME=$(cs java-home --jvm temurin:25.0.1)
bench start <launcher script> 18091 /tmp/bench /tmp/bench.log                 # prints start seconds and pid
bench load http://127.0.0.1:18091/healthz --warmup 8 --seconds 20
bench load http://127.0.0.1:18091/api/v1/storefront/catalog --warmup 8 --seconds 20
bench load http://127.0.0.1:18091/api/v1/storefront/builder/preset-quote --warmup 8 --seconds 20 --body quote.json
bench upload 18091 '"Original"' --runs 5
ps -o rss=,time= -p <pid>
```

- **Quote body:** `{"categoryId":"cat-tshirts","presetId":"preset-tshirt-dtg-cotton","currency":"CZK"}`. Kyo and
  cats-effect stacks (JVM and Native) wrap enums: `"currency":{"CZK":{}}` and upload purpose `'{"Original":{}}'`.
- **`ox`:** set `JAVA_OPTS=-Dlogback.configurationFile=<repo>/scripts/backend-bench/resources/logback.xml`, otherwise it
  logs every request at DEBUG ([Ox #7](findings/ox-ecosystem-findings.md)).
- **`kyo-native` on macOS** looks for Homebrew's `openssl@3`. With another version, set `LIBRARY_PATH` and `CPATH` to its
  `lib` and `include` folders.
- **Bundles:** `./mill apps.web.<bundle>.fullLinkJS`, one per call, then `gzip -9 -c out/apps/web/<bundle>/fullLinkJS.dest/main.js | wc -c`.
