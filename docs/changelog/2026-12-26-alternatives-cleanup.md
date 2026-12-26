# 2026-12-26 — Stack Alternatives: One Benchmark Session, Simpler Docs

The pages under `alternatives/` had grown from about five benchmark sessions and contradicted each other. All eight stacks
were measured again in one session and the pages were rewritten around those numbers.

- **[benchmarks.md](../../alternatives/benchmarks.md)**: one set of tables for all stacks, with commits, method and commands.
- **[alternatives/README.md](../../alternatives/README.md)**, stack pages and the root [README](../../README.md): rewritten. Stack
  pages no longer repeat numbers from the benchmark tables.
- **Renamed** to match the branches: `scala-native-cats.md` → `cats-native.md`, `scala-native-kyo.md` → `kyo-native.md`,
  `findings/scala-native-ecosystem-findings.md` → `findings/cats-native-ecosystem-findings.md`.
- **Removed**: `archive/laminar-on-kyo.md` (branch `laminar-ui`; its one lasting result is in the Kyo findings), references to
  the snapshot branches, and one obsolete Typelevel finding, so later entries there moved up by one.

## Corrections to earlier numbers

- `ox` does not compile the UI 3.3 times faster than `zio`. The old comparison mixed cold and warm compilers; both take
  about 5 s.
- `ox` serves 156 k `/healthz` requests/s, not 93 k. The old run logged every request.
- `zio` quote throughput (102–110 k before, 84 k now) depends on the JDK patch release.
- The upload test always used the in-memory blob store, not local files.
- Rust's `/openapi.json` is 0.42 MB, not 0.88 MB.

## Follow-ups

- [ ] `ox`: fix the hanging `ui.storefront` and `ui.e2e` tests, add a server `logback.xml`, port the AI assistant demo.
- [ ] `cats`: encode HTTP responses with jsoniter-scala.
- [ ] `cats-native`: find out why resolving dependencies hangs on a clean production build.
- [ ] Consider moving the pinned JDK from 25.0.1 to a newer patch release.
