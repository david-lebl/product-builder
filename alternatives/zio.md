# ZIO + Laminar Stack (`zio`)

| | |
|---|---|
| **Branch** | [`zio`](https://github.com/david-lebl/product-builder/tree/zio) @ `3de71058`, based on `develop` @ `6024fb4a` |
| **Status** | Alternative: **complete, zero Kyo, all tests green** |
| **Stacked PRs** | [#306](https://github.com/david-lebl/product-builder/pull/306) (backend Kyo → ZIO) → [#307](https://github.com/david-lebl/product-builder/pull/307) (JSON via jsoniter-scala) → [#322](https://github.com/david-lebl/product-builder/pull/322) (UI Kyo UI → Laminar + ZIO, removing Kyo completely) |
| **Changelogs** (on branch) | `docs/changelog/2026-12-10-backend-to-zio.md`, `2026-12-10-json-to-jsoniter.md`, `2026-12-12-ui-laminar-zio.md` |
| **Library findings** | [findings/zio-ecosystem-findings.md](findings/zio-ecosystem-findings.md) (21 entries) · [findings/laminar-ecosystem-findings.md](findings/laminar-ecosystem-findings.md) (9 entries) |

## Stack

The entire platform — all 9 bounded contexts, both BFFs, PostgreSQL adapters, HTTP server/clients, 6 web bundles and
Design Studio — runs on **ZIO 2 + Laminar 17**, with **zero Kyo dependencies or imports** anywhere in the repository.
Domain logic, BFF contracts (`01-c-api`), `./mill verifyDeps` rules, URLs, CSS look and EN/CS copy match `develop`.

| Concern | Kyo (`develop`) | `zio` (ZIO + Laminar) |
|---|---|---|
| Effects | `A < (Async & Abort[E])`, `AtomicRef` | ZIO 2.1.27 `IO[E, A]` / `UIO[A]`, `Ref`, `Promise`, `Scope`, `zio-streams` |
| Validation | own `Validation` / `NonEmptyChunk` | `zio.prelude.Validation`, `zio.NonEmptyChunk` |
| JSON | `kyo-schema` | **jsoniter-scala** 2.43.0 (wire, JSONB, browser); `zio-schema` 1.9.2 on JVM only for OpenAPI |
| Persistence | `kyo-sql` native driver | Magnum 2.0.0 (`magnumzio`, `magnumpg`) over JDBC + HikariCP |
| HTTP | `kyo-http` | `zio-http` 3.12.0 Endpoint API (Netty), `OpenAPIGen`, JVM `Client`; browser `fetch` + `XMLHttpRequest` (`ZIO.asyncInterrupt`) |
| UI rendering & state | `kyo-ui` (`SignalRef`, HTML morph) | **Laminar 17.2.1** (Airstream signals) + `ui/kit` (`VarRef`, `UiRuntime`, `Loaders` — 308 lines) |
| Styling & i18n | Typed `kyo.Style`, `kyo-i18n` | Plain CSS strings (identical output); pure-Scala Fluent parser (`AppI18n`) |
| UI module layout | Cross-compiled `ui.<lib>.jvm` / `.js` | Scala.js-only `UiJsModule` + cross-compiled `ui/files` for shared upload ports (`ui/browser` folded into `ui/shared`) |
| Tests | `kyo-test`, `kyo-pod`, JVM UI tests | **ZIO Test** (`modules/testkit` `ZSpec`, cross-compiled JVM + JS), Testcontainers, Scala.js UI tests on **Node 24 + jsdom 26** (`ui/testkit` `Dom`) |
| Mains | `KyoApp` | `ZIOAppDefault` (server) / `UiRuntime` (browser entrypoints) |

## What was achieved

- **Zero Kyo, all green:** `git grep -in kyo -- ':!*.md' ':!docs/**'` returns 0 matches; `./mill verifyDeps` (105 main
  modules), `scalafmt`, `./mill __.compile`, and `./mill __.test` (**495 tests, 0 failures**, including Testcontainers
  PostgreSQL suites, live HTTP E2E and 96 Scala.js jsdom UI tests) all pass. All six `fullLinkJS` bundles link and
  boot cleanly in jsdom (not yet manually clicked through in a real browser).
- **Strongest runtime & bundle numbers** (details in [benchmarks.md](benchmarks.md)):
  - **Catalog (64 KB JSON):** **52.6 k req/s** (p99 1.39 ms) — **2× Kyo** and **3.6× `cats`** (switching from
    `zio-schema-json` to `jsoniter-scala` in #307 doubled catalog throughput).
  - **Quotes:** **75.0 k req/s** (p99 0.99 ms), on par with Kyo.
  - **16 MiB uploads:** **206 MiB/s** (2.5× Kyo).
  - **Memory & jar:** **345–375 MB** idle / **1 250 MB** after load (~30 % below Kyo); **117.2 MB** assembly jar (smallest).
  - **OpenAPI:** **0.42 MB** with 600 component schemas (vs 32.8 MB inlined on Kyo).
  - **Browser bundles (`fullLinkJS`):** **14.60 MB raw / 3.65 MB gzip / 2.77 MB brotli** across all six bundles
    (**−64 % / −50 % / −44 % vs Kyo**; `storefront` 1.36 → **0.61 MB** gzip, −55 %). `fastLinkJS` `demo`: 50.4 → 20.8 MB raw.
  - **Build & link speed:** clean UI compile **43.7 s** (−81 % vs Kyo median 231 s); all six `fullLinkJS` links **60.4 s**
    (−60 % vs Kyo's 150.7 s); warm UI tests **8.9 s** (vs 8.3 s JVM).
- **Compile-time & contract guards new on this stack:**
  - Strict `UIO[Unit]` on Laminar `.run` / `.runWith` event handlers rejects accidentally nested `ZIO[…, ZIO[…]]` effects
    at compile time (plus a `-Vprint:typer` scan verified zero remaining nested effects).
  - `JsonSchemaContractSpec` verifies jsoniter codecs and zio-schema OpenAPI schemas agree on fixture JSON.
  - `EndpointCodecsSpec` verifies no endpoint silently falls back to zio-http's default Schema codec.
- **Bugs caught and fixed during the port:** nested effects in `StorefrontFacadeLive` and UI handlers, case-sensitive
  CORS preflight headers, per-byte `inStream[Byte]` uploads (37 s → 0.08 s), 500s on malformed download path segments,
  and offline `<iframe src>` handling in jsdom (`Dom.offlineFrames`).

## Benefits

- **Best all-around performance** across both backend (highest JSON throughput, low memory, fast uploads) and frontend
  (−50 % gzip bundles, fastest clean UI build).
- **Single effect system + mature UI**: ZIO 2 end to end with Laminar 17's precise DOM patching (no event-queue freezes,
  no `<select>` snap-back, real Scala.js jsdom testing, full CSS support).
- **Compact `ui/kit` bridge**: `VarRef`, `UiRuntime` and `Loaders` total just **308 lines**.
- **JDK 25 is optional**: without Kyo, the codebase no longer requires JVM class-file version 69.0.

## Costs and risks

- **Two JSON descriptions per wire type on the JVM** (jsoniter codec + `zio-schema` `Schema`), kept in sync by
  `JsonSchemaContractSpec` and `EndpointCodecsSpec`.
- **Hand-written frontend HTTP client**: `ui/http-client` still duplicates endpoint paths/methods compared to `cats`'s
  shared Tapir definitions (sharing `zio-http` `Endpoint`s on Scala.js was not done).
- **Node 24+ and Docker test prerequisites**: UI tests need Node + `npm ci` (jsdom 26), Postgres suites need Docker
  (Testcontainers), and cold UI tests take 51 s (vs 8.9 s warm; full `./mill __.test` 30 s vs 22 s on Kyo).
- **Untyped CSS strings**: typos in stylesheets aren't caught at compile time.
- **Minor server trade-offs vs Kyo**: `/healthz` −7 % (112 k vs 121 k), startup +0.6 s slower.

## Differences visible from outside

- **JSON wire format**: all-object enums serialize as strings (`"CZK"`, not `{"CZK":{}}`), `None` fields are omitted,
  empty collections are written. Recreate local Postgres DBs (`docker compose down -v`) when switching from Kyo.
- **Over-limit `Expect: 100-continue` uploads** return `413` (Kyo: `417`).
- **Malformed request bodies** return zio-http's `{"name","message"}` (or HTML without `Accept: application/json`).
- **OpenAPI** lists 133 operations (the 3 raw file-download routes and `/docs` are served but not listed).
- **Footer copy**: demo footer references Laminar + ZIO instead of Kyo UI (EN & CS).

## Keeping this stack alive

`zio` is a snapshot based on `develop` @ `6024fb4a`. To refresh it, merge `develop` into `zio` and port new commits
following the branch's `CLAUDE.md` (*ZIO effects*, *JSON*, *Laminar UI*). Re-run [benchmarks.md](benchmarks.md) after
changes touching hot paths or UI dependencies.
