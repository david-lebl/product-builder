# Kyo on Scala Native Ecosystem Findings

Actionable upstream feedback collected while porting the full Kyo `develop` platform (9 bounded contexts,
`kyo-http`, `kyo-sql-postgres`, `kyo-schema-json`, `kyo-ui`, `kyo-i18n`, `kyo-test-runner`) from JVM 25 to
**Scala Native 0.5.14** + **Kyo 1.0.0-RC7** (`kyo-native` branch, PRs [#367](https://github.com/david-lebl/product-builder/pull/367) → [#368](https://github.com/david-lebl/product-builder/pull/368) → [#370](https://github.com/david-lebl/product-builder/pull/370)).
For Typelevel (`cats-effect` / `Skunk` / `fs2-io`) Scala Native findings, see
[scala-native-ecosystem-findings.md](scala-native-ecosystem-findings.md).

Each entry has a kind tag (**Bug**, **Footgun**, **Gap**, **Perf**, **DX**), observed impact, reproduction/workaround,
and an upstream suggestion.

---

### 1. [Bug] `kyo-net_native0.5_3:1.0.0-RC7` ships stubbed `KqueueBindingsImpl` on Maven Central (`kyo-net`)

- **Impact:** Any Scala Native application using `kyo-http` or `kyo-sql-postgres` crashes at startup on macOS with:
  `NetBackendUnavailableException: kqueue[20] probe failed (Required header(s) [sys/event.h] not available on this platform.)`.
- **Root cause:** `kyo-net_native0.5_3-1.0.0-RC7.jar` was built and published from a Linux CI runner. `kyo-ffi-codegen`
  probed for `<sys/event.h>` at publish time on Linux, did not find it, and emitted
  `throw new UnsupportedOperationException("Required header(s) [sys/event.h] not available on this platform.")` into
  `kyo.net.internal.posix.KqueueBindingsImpl` inside the published JAR. Every other binding (`EpollBindingsImpl`,
  `IoUringBindingsImpl`, `OpenSslBindingsImpl`, `SocketBindingsImpl`) had real implementations.
- **Workaround:** Added `platform/kyo-net-macos` implementing `kyo.net.internal.posix.KqueueBindingsImpl` (4 methods:
  `kqueue`, `keventNow`, `kevent`, `close` via `@extern` + `@blocking`) with `@EnableReflectiveInstantiation`, and
  prepended it ahead of `kyo-net_native0.5_3.jar` in `runClasspath`.
- **Upstream suggestion:** Generate POSIX `kqueue` `@extern` bindings unconditionally for Scala Native (guarding
  selection at runtime via OS check, not compile-time header probing on the publisher's OS).

### 2. [Bug] Scala Native `0.5.12` crashes with `libunwind: stepWithCompactEncoding` SIGABRT on macOS arm64 (`scala-native`)

- **Impact:** Every multithreaded Kyo binary (including `modules.shared.native.test`) immediately aborts with `SIGABRT`
  (exit 134): `libunwind: stepWithCompactEncoding - invalid compact unwind encoding` on macOS 27.2.1 / Apple Silicon
  (`arm64`, Apple clang 21).
- **Root cause:** Kyo `1.0.0-RC7` was compiled against Scala Native `0.5.12`, which hits an Apple Silicon compact-unwind
  regression under concurrent stack unwinding.
- **Workaround:** Bump `scalaNativeVersion` to **`0.5.14`** (binary-compatible `_native0.5_3`), which uses improved
  `aarch64` frame-pointer unwinding and fixes the crash completely.
- **Upstream suggestion:** Bump Kyo's default Scala Native version to `0.5.14+` in the next RC / 1.0 release.

### 3. [Perf] Multi-second Immix stop-the-world GC pauses under heavy `kyo-schema-json` allocation (`scala-native` GC + `kyo-schema`)

- **Impact:** Under 32-user Gatling load (`ReleaseFast`, `-O2`), `GET /api/v1/storefront/catalog` (~66 KB JSON) froze
  for **15.5 seconds** (throughput collapsed to **1,521 req/s**, 20× slower than JVM Kyo's 31.1 k/s) and
  `POST /api/v1/storefront/builder/preset-quote` froze for **9.4 seconds** (**10,294 req/s**, 8.5× slower than JVM
  Kyo's 87.9 k/s). Meanwhile, low-allocation `GET /healthz` hit **122,013 req/s** (2× faster than `cats-native`!).
- **Root cause:** `kyo-schema-json` allocates heavily per request when serializing a 66 KB object graph; Scala Native's
  stop-the-world Immix collector struggles with high allocation rates across 12 worker threads, producing multi-second
  STW pauses.
- **Upstream suggestion:** Reduce per-field temporary allocations in `kyo-schema-json` encoding, and profile Immix /
  Commix concurrent marking under high-rate short-lived allocations on multi-core `arm64`.

### 4. [Perf / Bug] `OutOfMemoryError: Scala Native heap space` in `LargeAllocator_Alloc` during 16 MiB uploads (`scala-native` + `kyo-http`)

- **Impact:** Running the 16 MiB upload benchmark (`2 × 8 MiB` parts) after catalog + quote load crashed worker threads
  with `java.lang.OutOfMemoryError: Scala Native heap space` at
  `LargeAllocator_Alloc → ByteArray$.alloc → kyo.net.internal.util.GrowableByteBuffer.ensureCapacity`. On a fresh
  server, 5×16 MiB uploads succeeded at **51 MiB/s** (`0.315 s` best) while RSS climbed to **2,135 MB**.
- **Root cause:** `kyo-http` buffers `Content-Length` bodies in `GrowableByteBuffer` (doubling `ByteArray` allocations
  up to 8+ MiB), which routes through Scala Native's `LargeAllocator` and fragments/exhausts the heap after heavy churn.
- **Upstream suggestion:** Pre-size or stream `Content-Length` bodies in `kyo-http` instead of doubling `ByteArray`
  copies, and improve `LargeAllocator` reclamation in Scala Native's Immix GC.

### 5. [Footgun] Missing `@blocking` on `@extern` calls deadlocks Immix GC safepoints (`scala-native`)

- **Impact:** Calling `kevent(...)` via `@extern` without `@blocking` hung `apps.server.dev.test` for 60 s and aborted
  with `[ScalaNative GC|Error] FATAL: Timeout after 60.0s waiting for 1 thread(s) — Native/extern call missing @blocking annotation`.
- **Workaround:** Annotate blocking POSIX syscalls (`kevent`) with `@scala.scalanative.unsafe.blocking`.
- **What worked well:** The GC error message immediately pointed to the exact cause (`missing @blocking annotation`).

### 6. [Bug / Perf] Coursier `MinimizedExclusions` blowup on `kyo-*_native0.5_3` diamond module graphs (`mill` + `coursier` + `kyo`)

- **Impact:** Every `kyo-*_native0.5_3` POM attaches 7 `org.scala-native` `<exclusions>` to every transitive dependency.
  When 15+ transitive Mill `ScalaNativeModule`s each declared `def mvnDeps = backendCoreDeps`, `resolvedMvnDeps` spun at
  100% CPU in `coursier.core.Dependency$.apply` / `HashSet.updated` for >10 minutes and OOMed a 6 GB Mill daemon heap.
- **Workaround:** Declare `backendCoreDeps` once on `modules.shared.native` (and `compileMvnDeps` on
  `platform.kyo-net-macos`) so downstream modules inherit Kyo transitively. Resolution dropped from **>600 s (OOM)** to
  **<0.1 s**.
- **Upstream suggestion:** Reduce redundant per-dependency `org.scala-native` exclusions in published Kyo `_native0.5_3`
  POMs, and fix Coursier's exponential exclusion-set growth on diamond graphs.

### 7. [Gap] Missing JDK 10+ `javalib` APIs: `URLEncoder.encode(String, Charset)` and `java.net.http.HttpClient` (`scala-native`)

- **Impact:** Scala Native `0.5.14` `javalib` compiles against JDK bytecode (so `scalac` succeeds), then fails at
  `nativeLink` with `Unknown static method java.net.URLEncoder.encode(String, Charset)`. `java.net.http.HttpClient` is
  also absent.
- **Workaround:** Replaced `URLEncoder.encode(s, StandardCharsets.UTF_8)` with `URLEncoder.encode(s, "UTF-8")` (2 call
  sites) and ported 3 route/E2E test suites (`UploadRoutesSpec`, `DesignProductionRoutesSpec`, `PlatformE2ESpec`) to
  `kyo.HttpClient`.
- **Upstream suggestion:** Add the JDK 10 `URLEncoder.encode(String, Charset)` and `URLDecoder.decode(String, Charset)`
  overloads to Scala Native `javalib`.

### 8. [Gap] RE2 regex engine rejects lookahead `(?=...)` at runtime (`scala-native`)

- **Impact:** Two existing regexes (`MaterialSearch.scala:29` and `DesignCodecsSpec.scala:90`) compiled cleanly but
  threw `PatternSyntaxException: Lookahead (?=X) is not supported in Scala Native` at runtime.
- **Workaround:** Rewrote both to use capturing groups (`\s*[-–]\s*(\d)` → `"-$1"`, `,?"opacity":1(\.0)?([,}])` → `"$2"`).

### 9. [Footgun] `java.text.Normalizer` implicitly requires system `libutf8proc` (`scala-native`)

- **Impact:** A single call to `java.text.Normalizer.normalize` in `ui/backoffice` (`CustomerDrafts.slug`) caused
  `ui.backoffice.native.test` and `ui.e2e.test` to fail at native link time with `ld: library 'utf8proc' not found` on
  macOS.
- **Workaround:** Replaced `Normalizer` with `ui/kit`'s existing pure-Scala `ComboBox.fold` diacritic folder.

### 10. [DX] Per-module native linking slows multi-module test iteration (`scala-native` + `mill`)

- **Impact:** Linking ~34 separate native test binaries in Debug mode took **~12m 53s** (`./mill -j 2 __.test`) vs
  **22 s** on JVM. Linking `apps.server.prod` in `ReleaseFast` (`-O2`) took **180 s** (125 s LLVM codegen).

---

## What worked well

- **All 10 Kyo `1.0.0-RC7` artifacts already publish `_native0.5_3`:** `kyo-core`, `kyo-combinators`,
  `kyo-schema-json`, `kyo-http`, `kyo-sql-postgres`, `kyo-system`, `kyo-test-runner`, `kyo-pod`, `kyo-ui`, and
  `kyo-i18n` all compiled and linked out of the box with zero domain-code changes.
- **`nativeEmbedResources = true` worked seamlessly:** all 9 PostgreSQL migration `.sql` files were embedded directly
  into the native binary and loaded via `getResourceAsStream` unchanged.
- **High low-allocation HTTP throughput (`122.0 k req/s` on `/healthz`):** 2× faster than `cats-native` (`59.3 k/s`)
  with `0.61 ms` p99 latency.
- **Kyo UI tests run natively:** all Kyo UI test suites (`kit`, `storefront`, `calculator`, `backoffice`, `studio`,
  `e2e`) compiled and ran via `kyo.test.runner.NativeFramework` with zero Node/jsdom dependency.
