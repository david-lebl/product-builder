# Scala Native Backend (`cats-native`)

| | |
|---|---|
| **Branch** | [`cats-native`](https://github.com/david-lebl/product-builder/tree/cats-native) (stacked PRs [#362](https://github.com/david-lebl/product-builder/pull/362) → [#363](https://github.com/david-lebl/product-builder/pull/363) → [#364](https://github.com/david-lebl/product-builder/pull/364) → [#365](https://github.com/david-lebl/product-builder/pull/365), based on `cats` @ `758f07f4`) |
| **Scope** | **Backend on Scala Native 0.5.14** (all 9 domain cores, BFFs, platform adapters, and `ProdMain`/`DevPostgresMain`/`MemoryMain` cross-compiled JVM + Scala Native; PDF pipeline stubbed on Native; unchanged Scala.js Laminar frontend) |
| **Status** | Alternative (backend): **complete (PDF stubbed via `StubPdfRenderer`), all 8 Skunk PostgreSQL repository contract suites + live HTTP server tests + SMTP/blob/config/ARES tests green on Scala Native 0.5.14** |
| **Library findings** | [findings/scala-native-ecosystem-findings.md](findings/scala-native-ecosystem-findings.md) |

## Stack

Reuses **100% of the cross-compiled Scala 3 domain cores, BFF facades, JSON codecs, and Tapir endpoints** from
[`cats`](cats.md) without duplicating domain code, swapping only the JVM-only infrastructure adapters (Doobie/JDBC,
Jakarta Mail, Google Cloud Java SDK, SLF4J, runtime `tapir-openapi-docs`) for pure Cats Effect / `fs2-io` / Skunk
implementations that cross-compile to both JVM and **Scala Native 0.5.14**.

| Concern | Library |
|---|---|
| Compiler & native toolchain | **Scala 3.9.0**, **Scala Native 0.5.14** (`multithreading = Some(true)`, Immix GC, `ReleaseFast`), Mill 1.1.3 |
| Effects & concurrency | **cats-effect 3.7.1** (native multithreaded `WorkStealingThreadPool` + `epoll`/`kqueue` polling — no `epollcat`), **fs2 3.15.0** (`fs2-core` + `fs2-io`) |
| HTTP server & endpoints | **http4s Ember 0.23.39** (`http4s-ember-server`, `http4s-ember-client`) + **Tapir 1.14.2** (`tapir-core`, `tapir-json-circe`, `tapir-http4s-server`); build-time `DumpOpenApiMain` embeds `/openapi.json` (278 KB) into the native binary |
| JSON & config | **circe 0.14.17**, **ciris 3.15.2** (`EnvReader`), `scala-java-time 2.7.0` + `locales-minimal-en_us-db 1.5.4`, `scala-native-crypto 0.4.0` (`SecureRandom`) |
| Persistence | **Skunk 2.0.0-RC3** (`skunk-core` + `skunk-circe`, `otel4s` noop providers), compile-time embedded `V*.sql` migrations via Mill `generatedSources` + multi-statement DDL splitter |
| Blob storage & mail | `LocalFileBlobStorage` on `fs2.io.file.Files[IO]`, `GcsBlobStorage` on GCS JSON v1 REST over `http4s-ember-client`, `SmtpClient` on `fs2.io.net.Network[IO]` + `TLSContext` (`Plain` / `StartTls` / `Tls` / `AUTH PLAIN`) |
| External integrations | Czech ARES company registry on `http4s-ember-client` |
| PDF pipeline | **Stubbed** on Native via cross-platform `StubPdfRenderer` (`PlatformPdfWiring`; JVM build keeps full Chromium/Ghostscript/PDFBox pipeline) |
| Native C dependencies | `s2n-tls` (`fs2-io` TLS), `openssl` (`libcrypto`), `libidn2` (`ip4s`), `libutf8proc` (Skunk `saslprep`) |
| Binary & container | Single native executable (`apps.server.prod.native.nativeLink`): **45.0 MB** `ReleaseFast` binary (**35.5 MB** in-memory server), JRE-free `deploy/Dockerfile.backend.native` (`debian:trixie-slim`) |

## What was achieved

- **Zero domain duplication:** all 9 bounded context cores, both BFFs, `modules/json`, `modules/storefront` /
  `modules/backoffice` Tapir endpoints, and `apps/runtime/*` compiled to Scala Native 0.5.14 with **one 1-line code
  change** (`server.addressIp4s.port` in `ApiHttpServer.scala`).
- **All persistence & platform adapters cross-compile JVM + Native:**
  - `platform/db` and all 8 `modules/*/02-o-db` repositories ported from Doobie/HikariCP/JDBC to **Skunk 2.0.0-RC3**;
    all 8 `*RepositoryContractSpec` suites pass on Scala Native against PostgreSQL 17.
  - `platform/blob` (`LocalFileBlobStorage` + GCS JSON REST) and `platform/mail` (`SmtpClient` + `FileDropMailClient` +
    `FilteredMailClient`) have zero JVM-only SDK dependencies.
  - `apps/server/core` live HTTP tests (`UploadLimitsSpec`, `UploadRoutesSpec`, `DesignProductionRoutesSpec`) pass on
    Scala Native.
- **Native footprint with Scala 3 ergonomics** (measured 2026-12-25 side-by-side against JVM `cats` in one Gatling 3.16
  session; full table in [benchmarks.md#8-scala-native-cats-native-measured-next-to-jvm-cats](benchmarks.md#8-scala-native-cats-native-measured-next-to-jvm-cats)):
  - **Startup → first `/healthz` 200:** **0.03 s** median (0.03–0.45 s) vs JVM `cats` **1.84 s** — **61× faster** (matching Rust's 0.03 s).
  - **Idle RSS (3 s after start):** **29 MB** vs JVM `cats` **348 MB** — **12× less idle memory**.
  - **Post-load RSS:** **394 MB** vs JVM `cats` **1,920 MB** — **4.9× less memory under load**.
  - **16 MiB HTTP upload:** **202 MiB/s** (`0.079 s` best) vs JVM `cats` **218 MiB/s** (`0.073 s`) — **93% of JVM throughput**.
  - **Worst-case tail latency (`max` / `p99.9`):** `/healthz` max **11.1–13.8 ms** (vs JVM **88.3–124.0 ms**); `preset-quote` max **10.4–12.1 ms** (vs JVM **61.2–80.9 ms**).
  - **Sustained peak throughput (`ReleaseFast`, no LTO):** `/healthz` **59.3 k req/s** (0.43× JVM), `catalog` **6.3 k req/s** (0.35× JVM), `preset-quote` **33.1 k req/s** (0.52× JVM).
  - **Release artifact & link time:** **45.0 MB** `ProdMain` native binary (no JRE) linked in **41.1 s** (vs 145.5 MB JVM fat jar + JRE).

## Benefits

- **Single language across backend, frontend, and in-browser demo:** unlike Rust or TypeScript, Scala Native shares the
  exact Scala 3 domain cores, JSON codecs, and Tapir endpoints with the Scala.js Laminar frontend and static demo.
- **Instant startup and tiny idle footprint:** 30 ms cold start and 29 MB idle RSS make scale-to-zero containers,
  preview environments, and CLI tools practical without a JVM.
- **Eliminates JVM-only infrastructure SDKs:** Skunk, `fs2-io`, and `http4s-ember-client` replace HikariCP/JDBC,
  Jakarta Mail, and the Google Cloud Java SDK with pure, cross-platform Cats Effect code.
- **Much tighter worst-case latency:** no JIT warm-up or long stop-the-world GC spikes (`max` 10–14 ms vs 61–124 ms on JVM).

## Costs and risks

- **Lower peak CPU throughput than HotSpot C2 (0.35×–0.52× JVM `cats`):** allocation-heavy `cats-effect` `IO` + `fs2` +
  `circe` AST pipelines miss HotSpot C2 escape analysis and generational young-gen allocation. Swapping `circe` for
  `jsoniter-scala` and enabling LTO (`releaseFull`) would help, though Immix GC overhead on high-allocation workloads
  remains higher than Rust or HotSpot C2.
- **Native C library toolchain:** requires `clang`, `s2n-tls`, `openssl` (`libcrypto`), `libidn2`, and `libutf8proc` at
  link/runtime, and cross-arch builds must run on matching Linux runners/containers.
- **Prepress PDF pipeline stays JVM-only:** `modules/design/02-o-pdf` (Apache PDFBox 3.x) is stubbed on Native.
- **`tapir-openapi-docs` is JVM-only:** worked around cleanly via build-time JVM generation (`DumpOpenApiMain`), but
  requires the JVM toolchain during build.
