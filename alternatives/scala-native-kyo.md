# Scala Native — Kyo (`kyo-native`)

| | |
|---|---|
| **Branch** | [`kyo-native`](https://github.com/david-lebl/product-builder/tree/kyo-native) (stacked PRs [#367](https://github.com/david-lebl/product-builder/pull/367) → [#368](https://github.com/david-lebl/product-builder/pull/368) → [#370](https://github.com/david-lebl/product-builder/pull/370), based on `develop` @ `c957ae2e`) |
| **Status** | Alternative: **complete, all non-Docker Native suites + `apps.server.prod`/`dev` `ReleaseFast` binaries + all 6 `fastLinkJS` bundles green** (PDF, GCS, SMTP stubbed) |
| **Library findings** | [findings/kyo-native-ecosystem-findings.md](findings/kyo-native-ecosystem-findings.md) · [findings/scala-native-ecosystem-findings.md](findings/scala-native-ecosystem-findings.md) · [findings/kyo-ecosystem-findings.md](findings/kyo-ecosystem-findings.md) |

## Stack

The entire `develop` Kyo platform — all 9 bounded contexts, both BFFs, PostgreSQL `02-o-db` adapters, `kyo-http`
server/client, and Kyo UI test suites — is compiled ahead-of-time to **native machine code with Scala Native 0.5.14**
(Immix GC, multithreading enabled, embedded SQL migration resources) using the exact same **Kyo 1.0.0-RC7**
(`_native0.5_3`) libraries as `develop`, while keeping all 6 browser bundles on **Scala.js 1.22.0**.

| Concern | Library / Implementation |
|---|---|
| Compiler & runtime | **Scala 3.9.0**, **Scala Native 0.5.14** (multithreading enabled, Immix GC), **Mill 1.1.3** |
| Effects & concurrency | **Kyo 1.0.0-RC7** (`kyo-core`, `kyo-combinators`, `kyo-system` `_native0.5_3`) |
| JSON | **kyo-schema-json** `1.0.0-RC7` (`_native0.5_3` / `_sjs1_3`) |
| Persistence | **kyo-sql-postgres** `1.0.0-RC7` (`_native0.5_3`, native wire driver, no JDBC); all 9 SQL migrations embedded in the binary via `nativeEmbedResources = true` |
| HTTP API, Server & Client | **kyo-http** `1.0.0-RC7` (`_native0.5_3`) over `kyo-net` (`kqueue` on macOS via `platform/kyo-net-macos` workaround; `io_uring`/`epoll` on Linux; OpenSSL 3 for TLS) |
| Local blob & mail | `LocalFileBlobStorage` (Java NIO `FileChannel`), `FileDropMailClient`, `FilteredMailClient`, `MAIL=log` — all native |
| Stubbed JVM-only adapters | `platform/pdf` + `modules/design/02-o-pdf` (`StubPdfRenderer`), `GcsBlobStorage` (`BLOB_STORAGE=file`), `SmtpClient` (`MAIL=log`/`file`) |
| Frontend (unchanged) | **Kyo UI** (`kyo-ui`, `kyo-i18n` `1.0.0-RC7`), all 6 Scala.js bundles unchanged; UI tests run as native binaries via `kyo.test.runner.NativeFramework` |
| Tests | **kyo-test-runner** `1.0.0-RC7` (`kyo.test.runner.NativeFramework`), `kyo-pod` (Docker/Podman), `kyo.HttpClient` replacing JDK `java.net.http.HttpClient` in route/E2E specs |

## What was achieved

- **Minimal codebase diff (`37 files changed, +726 / -3,202 LOC` across PRs [#367](https://github.com/david-lebl/product-builder/pull/367) → [#368](https://github.com/david-lebl/product-builder/pull/368) → [#370](https://github.com/david-lebl/product-builder/pull/370)):**
  zero changes to any bounded-context business logic, BFF contracts, HTTP routes, or PostgreSQL repositories. Every
  Kyo `1.0.0-RC7` artifact used on `develop` is already published for `_native0.5_3`.
- **Clean verification:** `./mill verifyDeps` (113 main modules), `./mill __.compile` (8,489/8,489 targets), all 6
  Scala.js web bundles (`apps.web._.fastLinkJS`), and both `ReleaseFast` (`-O2`) server binaries
  (`apps.server.dev.nativeLink` = **86 MB**, `apps.server.prod.nativeLink` = **92 MB**) build and run natively.
- **Fast `/healthz` and sub-second warm startup, but Immix GC + 32.8 MB OpenAPI hurt real workloads** (details in
  [benchmarks.md](benchmarks.md#9-scala-native-kyo-native-measured-vs-jvm-kyo)):
  - **Server start → first `/healthz` 200:** **0.89–0.91 s warm** (**1.49 s cold**) — **~2× faster than Kyo JVM**
    (1.79 s), though 30× slower than `cats-native` (0.03 s) because `kyo-http` generates the 32.8 MB inlined OpenAPI
    spec on startup.
  - **`GET /healthz`:** **122.0 k req/s** (p50 `0.23 ms`, p99 `0.61 ms`, 0 KO) — **2× faster than `cats-native`**
    (`59.3 k/s`) and ~80 % of JVM Kyo (`153.2 k/s`).
  - **`GET /api/v1/storefront/catalog` (~66 KB JSON):** **1.52 k req/s** (p50 `3.06 ms`, p99 `37.95 ms`, max **15.5 s**
    stop-the-world Immix GC pause) — **20× slower than JVM Kyo** (`31.1 k/s`) and **4.1× slower than `cats-native`**
    (`6.3 k/s`).
  - **`POST /api/v1/storefront/builder/preset-quote`:** **10.3 k req/s** (p50 `0.77 ms`, p99 `9.47 ms`, max **9.4 s**
    GC pause) — **8.5× slower than JVM Kyo** (`87.9 k/s`) and **3.2× slower than `cats-native`** (`33.1 k/s`).
  - **16 MiB HTTP upload:** **51 MiB/s** (`0.315 s` best, `0.372 s` median) on a fresh server (`2,135 MB` RSS after
    5 runs); after sustained catalog+quote load, Immix's `LargeAllocator` threw `OutOfMemoryError: Scala Native heap space`.
  - **Server binary:** **92 MB** standalone native executable (`ReleaseFast`, 180 s link, no JRE required) vs 124.9 MB
    fat jar + JRE on JVM (and 45.0 MB on `cats-native`).

## Benefits

- **Near-zero rewrite cost:** all 9 bounded contexts, `02-o-db` PostgreSQL repositories, `02-i-http` routes, and Kyo UI
  tests compile to native code with only build-file changes, 2 `URLEncoder` calls, 2 RE2 regexes, 1 `Normalizer` call,
  and 3 test HTTP clients adjusted.
- **Single self-contained native binary (no JRE):** all 9 SQL migrations are embedded via `nativeEmbedResources = true`.
- **Strong low-allocation HTTP path:** **122.0 k req/s** on `/healthz` proves `kyo-http` + `kyo-net` has very low
  per-request overhead on Scala Native when allocations stay small.

## Costs and risks

- **Severe Immix GC pauses under allocation-heavy workloads:** `kyo-schema-json` serialization on `catalog` and
  `preset-quote` triggers **9–15 s** stop-the-world Immix pauses, collapsing throughput 8–20× below JVM Kyo and causing
  `LargeAllocator` OOMs on 16 MiB uploads after load.
- **High idle RSS (`1,120 MB`):** Kyo's 32.8 MB inlined OpenAPI string and startup allocations expand the Immix heap
  immediately — **38× higher** than `cats-native`'s 29 MB idle RSS.
- **Kyo `1.0.0-RC7` macOS packaging bug:** `kyo-net_native0.5_3` was published from Linux with stubbed
  `KqueueBindingsImpl` (`UnsupportedOperationException`); requires our `platform/kyo-net-macos` classpath workaround on
  macOS until fixed upstream.
- **JVM-only adapters stubbed:** PDFBox/Chromium/Ghostscript, GCS, and SMTP are stubbed.
- **Slow link times:** `./mill -j 2 __.test` takes **~12–13 min** (linking ~34 native test binaries vs 22 s on JVM);
  `ReleaseFast` linking of `apps.server.prod` takes **~3 min**.

## Keeping this stack alive

`kyo-native` is based on `develop` @ `c957ae2e`. To refresh it, merge `develop` into `kyo-native` and keep `build.mill`
on `ScalaNativeModule` (`0.5.14`), avoiding regex lookarounds, `java.text.Normalizer`, and JDK-only
`java.net.http.HttpClient` / `URLEncoder.encode(String, Charset)`.
