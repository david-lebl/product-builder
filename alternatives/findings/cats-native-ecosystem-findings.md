# Scala Native 0.5 + Typelevel Ecosystem Findings

Actionable findings collected while porting the Cats Effect backend (`cats`) to **Scala Native 0.5.14** (Scala 3.9.0,
Mill 1.1.3, Cats Effect 3.7.1, fs2 3.15.0, http4s 0.23.39, Tapir 1.14.2, Skunk 2.0.0-RC3) in PRs
[#362](https://github.com/david-lebl/product-builder/pull/362) → [#365](https://github.com/david-lebl/product-builder/pull/365).

---

### 1. `[Bug]` Transitive `test-interface_native0.5_3` 0.5.8 breaks Mill 1.1.3 test RPC with `EOFException`
- **Impact:** Running `./mill <mod>.native.test` links cleanly, starts the native test binary, and immediately fails
  with `java.io.EOFException` in `RunnerArgs$RunnerArgsSerializer$.deserialize` because a transitive library pulls
  `test-interface_native0.5_3:0.5.8` while the Scala Native 0.5.14 test runner expects the 0.5.14 wire format.
- **Workaround:** Explicitly pin `mvn"org.scala-native::test-interface::${scalaNativeVersion}"` in `ScalaNativeTests.mvnDeps`.
- **Upstream suggestion:** Mill's `ScalaNativeTests` should force/align `test-interface` to `scalaNativeVersion()` automatically.

### 2. `[Footgun]` `scala-native-crypto` 0.4.0 compiles OpenSSL C glue even when `SecureRandom` is unreachable
- **Impact:** Adding `com.github.lolgab::scala-native-crypto::0.4.0` to a base module trait causes link failures
  (`Undefined symbols: _OPENSSL_sk_free`) in small test binaries that never reach `SecureRandom`, because the C glue
  files are compiled unconditionally while `@link("crypto")` is only triggered when the Scala binding is reachable.
- **Workaround:** Pass `"-lcrypto"` in `nativeLinkingOptions` (alongside Homebrew/system `-L` search paths).
- **Upstream suggestion:** Either guard the X509 C helper compilation or attach `@link("crypto")` unconditionally when those C sources are included.

### 3. `[Gap]` `tapir-openapi-docs` is JVM-only (`404` for `_native0.5_3`)
- **Impact:** While `tapir-core`, `tapir-json-circe`, `tapir-http4s-server`, and `tapir-sttp-client4` 1.14.2 all
  publish `_native0.5_3` artifacts, `tapir-openapi-docs` does not.
- **Workaround:** Generate `openapi.json` at build time on the JVM (`DumpOpenApiMain`) and embed it into the native
  binary via Mill `generatedSources`, chunked into 16 KB string literals (`Array(...).mkString`) to avoid the 64 KB
  JVM/Scala string constant limit on the 278 KB document.
- **Upstream suggestion:** Cross-build `tapir-openapi-docs` for Scala Native 0.5 (its `apispec` / `openapi-circe`
  dependencies already publish `_native0.5_3`).

### 4. `[Footgun]` Skunk 2.0 `s.execute(Command(...))` rejects multi-statement DDL migration scripts
- **Impact:** Skunk's simple-query protocol raises `Problem: Multi-statement queries and commands are not supported`
  when executing standard `V1__*.sql` migration files containing multiple `CREATE TABLE` / `CREATE INDEX` statements.
- **Workaround:** Added a lightweight PostgreSQL statement splitter in `Migrations.scala` (respecting `'...'`,
  `--`, `/* */`, and `$$...$$`) and embedded `.sql` files at compile time via Mill `generatedSources` (since Scala
  Native binaries have no classpath resources).
- **Upstream suggestion:** Document the single-statement limitation prominently in Skunk's migration/DDL docs or provide
  a `Session#executeScript` helper.

### 5. `[DX]` Native C library footprint for Typelevel networking + Skunk
- **Impact:** Linking `http4s-ember` + `fs2-io` TLS + `ip4s` + `skunk-core` + `scala-native-crypto` requires four
  external C libraries (`s2n-tls`, `openssl`/`libcrypto`, `libidn2`, `libutf8proc`). On macOS Homebrew, these live
  under `/opt/homebrew/opt/<pkg>/lib` and are not in the default `ld` search path without explicit `-L` flags.
- **Workaround:** Auto-detect existing Homebrew library directories in `build.mill` (`nativeExtraLinkingOptions`) and
  install `libs2n-dev libidn2-dev libutf8proc-dev libssl-dev` in CI / `Dockerfile.backend.native`.

### 6. `[DX]` `http4s` `Server#address` has different return types on JVM vs Scala Native
- **Impact:** `server.address.getPort` compiles on JVM (`java.net.InetSocketAddress`) but fails on Scala Native
  (`com.comcast.ip4s.SocketAddress`).
- **Workaround:** Use cross-platform `server.addressIp4s.port` everywhere.

### 7. `[Perf]` Allocation-heavy `IO` + `circe` workloads run at about half of HotSpot's throughput
- **Impact:** measured against JVM `cats` when both used circe, `cats-native` served 0.45×–0.55× the requests on `/healthz`,
  catalog and quotes, at 1.1×–1.9× the CPU time per request. `cats` has since moved to jsoniter-scala, which widened the
  catalog gap to a sixth. Streaming uploads run at the same speed ([benchmarks](../benchmarks.md)).
- **Root cause:** `circe` intermediate `Json` AST allocations + `cats-effect` / `http4s` fiber churn benefit heavily
  from HotSpot C2 escape analysis and generational young-gen allocation, which LLVM + Immix GC lack.

### 8. `[Bug / Perf]` Dependency resolution can hang for 30+ minutes (Mill + Coursier)
- **Impact:** `./mill apps.server.prod.native.nativeLink` with an empty `out/` spent 30 minutes in
  `modules.storefront.02-i-http.native.resolvedMvnDeps` before we stopped it. Building
  `apps.server.memory.nativeLink` first helped once, but on 2026-12-29 that build hung for 20 minutes too.
- **Workaround:** resolve on one thread first: `./mill -j 1 apps.server.memory.resolvedMvnDeps`, then link.
- **Likely cause:** the exponential exclusion sets described in
  [Kyo Native findings #6](kyo-native-ecosystem-findings.md); not profiled here.

---

## What worked remarkably well

- **Cats Effect 3.7.1 multithreaded native runtime:** `WorkStealingThreadPool` + native `kqueue`/`epoll` polling worked
  out of the box with zero `epollcat` boilerplate and handled 32 concurrent Gatling users with 0 KO across millions of
  requests.
- **Typelevel + Tapir `_native0.5_3` coverage:** `cats-core`, `cats-effect`, `fs2-core`, `fs2-io`, `circe`, `ciris`,
  `http4s-ember-server`, `http4s-ember-client`, `tapir-core`, `tapir-json-circe`, `tapir-http4s-server`, `munit`,
  `scala-java-time`, and `skunk-core`/`skunk-circe` `2.0.0-RC3` were all already published for Scala Native 0.5 and
  Scala 3.9.0 at the exact versions in `build.mill`.
- **Fast iteration and startup:** debug linking takes 6–17 s; the release server starts in under 0.1 s with 29 MiB of memory.
