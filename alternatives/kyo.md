# Kyo Stack (`develop`)

| | |
|---|---|
| **Branch** | [`develop`](https://github.com/david-lebl/product-builder/tree/develop) (historical snapshots: `kyo-backend` @ `6024fb4a`, `kyo-ui` @ `964c4376`) |
| **Status** | **Current stack on `develop`** — the baseline every alternative is measured against |
| **History** | Backend rewritten from ZIO/Tapir/Magnum/jsoniter in [#159](https://github.com/david-lebl/product-builder/pull/159); UI rewritten from Laminar in [#157](https://github.com/david-lebl/product-builder/pull/157) & [#168](https://github.com/david-lebl/product-builder/pull/168) |
| **Library findings** | [findings/kyo-ecosystem-findings.md](findings/kyo-ecosystem-findings.md) (30 entries) |

## Stack

Everything runs on **Kyo 1.0.0-RC7**, backend and frontend alike:

| Concern | Library |
|---|---|
| Effects | `kyo-core`, `kyo-combinators`: `A < (Async & Abort[E])`, `AtomicRef`, `Clock`, `Scope` |
| Validation | own `mpbuilder.shared.Validation` / `NonEmptyChunk` |
| JSON | `kyo-schema` (+ `kyo-schema-json`) |
| Persistence | `kyo-sql-postgres`: native PostgreSQL wire driver + pool, own `Migrations` runner |
| HTTP | `kyo-http`: typed routes, server, generated OpenAPI, JVM client; hand-written `fetch` in the browser |
| UI rendering & state | `kyo-ui` (`kyo.UI` element AST morphed into DOM, `SignalRef` / `Signal`), `Loaders` over Kyo `Scope`s |
| Styling & i18n | Typed `kyo.Style` / `Stylesheet`; `kyo-i18n` Fluent bundles (`I18n.let`) |
| Modules | Every `ui/*` library cross-compiles (`ui.<lib>.jvm` / `ui.<lib>.js`) |
| Tests | `kyo-test`, `kyo-pod` throwaway PostgreSQL containers; UI tests render views to HTML strings on the **JVM** (no Node) |
| Mains | `KyoApp` |

## Strengths

- **One effect system from UI to database**: views, state, facades, HTTP and persistence share `A < S` with zero interop
  or bridge code.
- **Fastest framework path and startup**: `/healthz` at 121.1 k req/s (0.50 ms p99), server answers in 1.6–1.9 s
  ([benchmarks.md](benchmarks.md)).
- **Fastest test run with zero Node dependency**: 487 tests in 22 s (warm UI suites in 8.3 s) running purely on the JVM;
  `kyo-pod` handles Postgres containers natively.
- **Typed CSS**: `kyo.Style` checks CSS properties and values at compile time.

## Weaknesses

- **Browser bundles are 2× larger**: all six `fullLinkJS` bundles total **7.29 MB gzip** (4.94 MB brotli) vs
  3.65 MB on `zio` and 3.44–3.73 MB on `cats`; `fullLinkJS` takes 151 s vs 57–60 s.
- **Slower clean UI builds**: compiling every UI library twice (JVM + JS) takes 104–278 s (median 231 s) vs 43.7 s on
  `zio`.
- **Single UI event queue per page** ([Kyo #23](findings/kyo-ecosystem-findings.md)): any handler awaiting I/O freezes
  every subsequent click/input on the page; HTML morphing also causes `<select>` snap-back (#24).
- **JVM UI tests miss Scala.js-only bugs** (#28): an ES2015 regex limitation froze a production form while all JVM UI
  tests stayed green.
- **Server memory, uploads and OpenAPI**: ~1.0 GB RSS idle / 1.85 GB after load (vs ~0.36 / 1.25 GB on `zio`), 84 MiB/s
  uploads (vs 206–220 MiB/s), and a 32.8 MB `/openapi.json` with every schema inlined.
- **Pre-1.0 ecosystem**: JDK 25 class-file requirement (version 69.0), silent effect-discard footgun (#2), wrapped enum
  wire format (`{"CZK":{}}`), and small community compared to ZIO/Typelevel/Laminar.

## Keeping this stack alive

`develop` itself is the maintained Kyo stack. If `develop` switches to `zio` or `cats`, snapshot the last Kyo commit
onto a `kyo` branch before merging so all features built on Kyo stay preserved.
