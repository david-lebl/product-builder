# Benchmarks

One session on 2026-12-29 covering the servers of all nine stacks. Values marked **2026-12-26** were not measured again. Only
`zio` and `cats` changed since: both got a new UI component kit, so their bundles and code size were measured again, but
not their UI build and test times. For what the numbers mean, see the
[overview](README.md).

**Machine:** Apple M6 (12 cores), 32 GB RAM, macOS; the load generator runs on the same host.
**Toolchains:** Temurin 25.0.1 (the version pinned in `build.mill`), Node 24.22.1, Rust stable, Go 1.27.5, Scala Native 0.5.14
`release-fast`, Mill 1.1.3.

| Branch | Commit measured | Branch | Commit measured |
|---|---|---|---|
| `develop` | `cfa875ca` | `typescript` | `9f7171dd` |
| `zio` | `53aea73e` | `rust` | `44e670fa` |
| `cats` | `2315c764` | `cats-native` | `352f5d6d` |
| `ox` | `4bb202e2` | `kyo-native` | `1d164e4b` |
| `go` | `8039a3e9` ([#414](https://github.com/david-lebl/product-builder/pull/414)) | | |

## Throughput and latency

In-memory server with demo data. 32 concurrent users on keep-alive connections, 8 s warm-up, then 20 s measured. Each
stack ran three rounds on a freshly started server, one server at a time, in rotating order (`kyo-native` always last).
Median of the three rounds; no request failed.

The second half of round 1 (`ox`, `typescript`, `kyo`, `cats`, `cats-native`, `kyo-native`) was disturbed by other use of the
machine: some of these stacks ran at half speed. That whole block was repeated right after the session and the repetition
is used here. Control runs of `go`, `zio` and `rust` in the same repetition matched their session results within about 2 %.

| Stack | `/healthz` req/s | p99 | Catalog (65 KB) req/s | p99 | Price quote (5 KB) req/s | p99 |
|---|---:|---:|---:|---:|---:|---:|
| Kyo | 155.5 k | 0.38 ms | 36.5 k | 2.33 ms | 87.8 k | 0.84 ms |
| ZIO | 163.6 k | 0.48 ms | 74.0 k | 1.58 ms | 83.2 k | 1.24 ms |
| cats-effect | 136.3 k | 1.13 ms | 39.9 k | 2.11 ms | 65.5 k | 1.42 ms |
| Ox | 157.6 k | 1.15 ms | 42.2 k | 2.28 ms | 88.4 k | 1.16 ms |
| TypeScript | 143.0 k | 0.46 ms | 5.9 k | 10.56 ms | 22.3 k | 2.75 ms |
| Rust | **188.7 k** | **0.29 ms** | **87.6 k** | **1.04 ms** | **125.8 k** | **0.63 ms** |
| Go | 175.6 k | 0.34 ms | 45.7 k | 2.57 ms | 117.1 k | 0.83 ms |
| cats-native | 60.5 k | 1.98 ms | 6.3 k | 11.80 ms | 32.9 k | 2.97 ms |
| kyo-native | 139.0 k | 0.39 ms | 3.1 k | 25.76 ms | 10.3 k | 14.76 ms |

- `/healthz` says little about the fast servers: Rust used only about 3 of 12 cores there, so the load generator is
  probably the limit. The CPU table below separates them better.
- Most rounds agree within about 10 %. Exceptions: `cats` (catalog 39.5–46.1 k, quotes 56.8–71.6 k), `ox` (catalog
  38.6–47.6 k), `kyo` (catalog 34.7–39.1 k) and `kyo-native` (catalog 1.6–3.3 k, quotes 8.1–14.4 k). On 2026-12-26 `cats`
  reached 79.9 k quotes with the same server code, so its quote result is uncertain.
- `kyo-native` stops for garbage collection: the slowest catalog request took 2.1–7.2 s, the slowest quote 1.6–5.1 s.
  Everywhere else the slowest request stayed below 0.16 s.

### Go and its garbage collector setting

The Go server raises the garbage collector percentage from Go's default 100 to 400. Three rounds of the same binary with each
setting:

| `GOGC` | `/healthz` req/s | Catalog req/s | p99 | Price quote req/s | p99 | Memory after load |
|---|---:|---:|---:|---:|---:|---:|
| 400 (used above) | 175.6 k | 45.7 k | 2.57 ms | 117.1 k | 0.83 ms | 128 MiB |
| 100 (Go's default) | 171.6 k | 39.3 k | 3.02 ms | 84.0 k | 1.44 ms | 48 MiB |

Four more rounds, alternating the two settings, gave the same picture: 400 was ahead in every one. The JVM stacks and
`kyo-native` ran with their default collector settings, so part of Go's lead on quotes is tuning.

### CPU time per request

Approximate: server CPU time divided by requests, assuming the warm-up ran at the measured rate.

| Stack | `/healthz` | Catalog | Price quote |
|---|---:|---:|---:|
| Kyo | 13 µs | 245 µs | 73 µs |
| ZIO | 32 µs | 115 µs | 88 µs |
| cats-effect | 55 µs | 253 µs | 146 µs |
| Ox | 41 µs | 240 µs | 93 µs |
| TypeScript | **7 µs** | 169 µs | **48 µs** |
| Rust | 16 µs | **101 µs** | 58 µs |
| Go | 23 µs | 216 µs | 62 µs |
| cats-native | 65 µs | 1 416 µs | 270 µs |
| kyo-native | 25 µs | 1 386 µs | 272 µs |

TypeScript is efficient per request but runs on one core, which is why its catalog and quote throughput is low. Several
processes behind a load balancer would raise it; that was not built or measured.

### Uploads

A 16 MiB file in two 8 MiB parts over HTTP into the **in-memory** blob store, on a fresh server. Best of 5 uploads,
median of three rounds.

| Kyo | ZIO | cats-effect | Ox | TypeScript | Rust | Go | cats-native | kyo-native |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 78 MiB/s | 196 | 197 | 199 | **886** | 323 | 865 | 204 | 63 |

`kyo-native` answered in one of three rounds; in the other two an upload to a fresh server got no answer within 60 s. Go's
rounds ranged from 827 to 963 MiB/s, so it and TypeScript are level.

### Sensitivity to the JDK build

**2026-12-26**, with `cats` before its change to jsoniter-scala. One additional run per JVM stack on Temurin 25.0.5.1 instead of the pinned 25.0.1:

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
| Kyo | 1.62–1.97 s | 956 MiB | 2 786 MiB | 124.8 MB jar | 32.8 MB |
| ZIO | 2.33–2.63 s | 369 MiB | 1 548 MiB | 117.2 MB jar | 0.42 MB |
| cats-effect | 1.92–2.92 s | 374 MiB | 1 681 MiB | 147.3 MB jar | **0.28 MB** |
| Ox | 2.47–3.71 s | 561 MiB | 1 751 MiB | 151.3 MB jar | 0.29 MB |
| TypeScript | 0.27–0.48 s | 180 MiB | 277 MiB | **4.7 MB** JS file | **0.28 MB** |
| Rust | **0.02–0.06 s** | **16 MiB** | **23 MiB** | 34.3 MB binary | 0.42 MB |
| Go | **0.02–0.05 s** | 23 MiB | 128 MiB | 17.9 MB binary | 0.42 MB |
| cats-native | 0.03–0.07 s | 28 MiB | 215 MiB | 45.0 MB binary | **0.28 MB** |
| kyo-native | 0.82–0.91 s | 1 122 MiB | 9 685 MiB | 90.0 MB binary | 32.8 MB |

- The sizes of `/openapi.json` are from 2026-12-26, except Go's.
- Memory is resident memory 3 s after start and right after the three load runs, before uploads. The JVM ran with default
  settings (maximum heap 8 GB), so "after load" shows how far the heap grew, not a need or a leak.
- Jars need a Java runtime and the TypeScript file needs Node; binaries need neither.
- Only the four JVM servers contain a PDF engine.
- Kyo's OpenAPI document repeats every schema inline, which also explains part of its idle memory
  ([Kyo #6](findings/kyo-ecosystem-findings.md)).

## Browser bundles

**2026-12-26**, except ZIO and cats-effect. Production bundles (`fullLinkJS`; Vite for TypeScript) in MB, **gzip -9**. Backend-only stacks have none of their own.

| Bundle | Kyo | ZIO | cats-effect | Ox | TypeScript |
|---|---:|---:|---:|---:|---:|
| `demo` (in-memory) | 1.68 | 0.98 | 0.94 | 0.72 | **0.38** |
| `demo-calculator` | 0.84 | 0.56 | 0.53 | 0.41 | **0.23** |
| `storefront` | 1.39 | 0.71 | 0.78 | 0.62 | **0.21** |
| `backoffice` | 1.49 | 0.78 | 0.81 | 0.66 | **0.20** |
| `calculator` | 0.95 | 0.51 | 0.63 | 0.53 | **0.15** |
| `studio` | 1.01 | 0.59 | 0.70 | 0.58 | **0.17** |
| **All six, gzip** | 7.36 | 4.12 | 4.38 | 3.51 | **1.33** |
| All six, raw | 40.59 | 16.36 | 17.53 | 14.09 | **4.85** |
| All six, brotli -q 11 | 4.98 | 3.10 | 3.29 | 2.65 | **1.08** |

- `ox` lacks the AI assistant, so its `demo` and `storefront` are slightly smaller than they would be at feature parity.
- The new UI component kit made the `zio` and `cats` bundles about 11 % larger. `ox` does not have it.
- `cats` and `ox` include the shared Tapir client, which costs about 70 KB per HTTP bundle.

## Build and test times

| Step | Kyo | ZIO | cats-effect | Ox | TypeScript | Rust | Go | cats-native | kyo-native |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Clean production server build | 50 s | 26 s | 45 s | 56 s | **0.6 s** | 39 s | 4.4 s | 104 s \* | 129 s \*\* |
| Recompile all UI code, warm compiler † | 48 s | 5.6 s | 6.1 s | 4.6 s | **0.9 s** ‡ | — | — | — | — |
| Link all six browser bundles † | 142 s | 56 s | 56 s | 53 s | **1.9 s** | — | — | — | — |
| Whole test suite, already compiled † | 21 s | 27 s | 27 s | hangs | 18 s | 18 s | **3 s** | not run | not run |
| Test cases passed † | 500 | 508 | 510 | 444 § | 3 224 | 593 | 1 371 | not run | not run |

\* After resolving dependencies one at a time. The normal build hung for 20 minutes
([cats-native #8](findings/cats-native-ecosystem-findings.md)).
\*\* The development server.
† From 2026-12-26, except Go; for ZIO and cats-effect before their new UI kit.
‡ Type-checks the whole repository, not only the UI.
§ The other two UI suites (`ui.storefront`, `ui.e2e`) hang.

- Clean builds start from an empty output folder with dependencies already downloaded. One run each. Go's includes compiling
  the standard library; a build without changes takes 0.1 s.
- The UI recompile covers `ui/` and `apps/web/` including tests, best of two. Kyo compiles its UI twice, for the JVM and
  for JavaScript.
- Test counts are not comparable across languages: many TypeScript cases are generated from golden files, Go's
  include subtests, and the Rust and Go suites cover only the backend.

## Code size

**2026-12-26**, except Go and the UI of ZIO and cats-effect (without the component catalog app). Lines in `src`, including blanks and comments. "Backend" is `modules/`, `platform/`, `apps/server` and `apps/runtime`.

| | Kyo | ZIO | cats-effect | Ox | TypeScript | Rust | Go | cats-native | kyo-native |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Backend, main | 36.7 k | 38.0 k | 38.7 k | 38.8 k | **30.3 k** | 56.4 k \* | 36.4 k | 39.9 k | 34.8 k |
| Backend, tests | 13.6 k | 13.9 k | 14.1 k | 13.4 k | 14.7 k | 29.4 k \* | 18.4 k | 14.2 k | 13.0 k |
| UI, main | 36.7 k | 39.5 k | 39.0 k | 38.6 k | 37.7 k | — | — | — | — |
| UI, tests | 4.9 k | 8.7 k | 9.0 k | 4.3 k | 7.9 k | — | — | — | — |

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
go build ./cmd/mp-server                                                      # go, in go/: `mp-server dev-memory`
node apps/server/dev/src/memory-main.ts                                       # typescript
./mill -j 1 apps.server.memory.resolvedMvnDeps                                # cats-native: resolve first, or it hangs
SCALANATIVE_MODE=release-fast ./mill -j 4 apps.server.memory.nativeLink       # cats-native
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
- **Watch the machine:** screen sharing or a busy browser halved some results. Compare a control stack at the start and end.
- **`ox`:** set `JAVA_OPTS=-Dlogback.configurationFile=<repo>/scripts/backend-bench/resources/logback.xml`, otherwise it
  logs every request at DEBUG ([Ox #7](findings/ox-ecosystem-findings.md)).
- **`kyo-native` on macOS** looks for Homebrew's `openssl@3`. With another version, set `LIBRARY_PATH` and `CPATH` to its
  `lib` and `include` folders.
- **Bundles:** `./mill apps.web.<bundle>.fullLinkJS`, one per call, then `gzip -9 -c out/apps/web/<bundle>/fullLinkJS.dest/main.js | wc -c`.
