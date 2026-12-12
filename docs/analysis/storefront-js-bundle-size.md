# Storefront Scala.js Bundle Size — Analysis & Optimization Plan

Status as of 2026-12-07. Profiled from `out/ui/fullLinkJS.dest/main.js` and `out/ui/fullLinkJS.dest/main.js.map` on `develop` (`a6e97141`).


> **Note (2026-12-10):** these measurements predate the Laminar rewrite. `kyo-ui` / `kyo-i18n` are no longer linked; Laminar + Airstream and the kit's own Fluent parser replace them.
## 1. Measured Baseline

The storefront SPA (`modules/ui`, `./mill ui.fullLinkJS`) ships a single minified Scala.js bundle:

| Metric | Baseline (`develop` @ `a6e97141`) |
|---|---|
| Raw (`main.js`) | **22.72 MB** |
| Gzip (`gzip -9`) | **3.56 MB** |
| Zstd (`zstd -19`) | **2.11 MB** |

### Breakdown by Category

Measured by attributing minified `fullLinkJS` bytes via `main.js.map` and independently gzip-compressing each category:

| # | Category | Raw (`fullLinkJS`) | Share (raw) | Gzip (independent) | Share (gzip) | Key contributors |
|---|---|---:|---:|---:|---:|---|
| 1 | `scala-java-locales` (`locales-full-currencies-db_sjs1_3:1.5.4`) | 8.77 MB | 38.6% | 1,291 KB | 38.1% | `locales/cldr/data/data.scala` (7.32 MB), `currency.scala` (1.49 MB) — pulled transitively by every `kyo-*_sjs1_3:1.0.0-RC7` POM |
| 2 | `backend/json` + `http-api` codecs + `kyo-schema` | 4.11 MB | 18.1% | 483 KB | 14.2% | `CatalogCodecs` (972 KB), `PricingCodecs` (878 KB), `kyo-schema` (740 KB), `OrderingCodecs` (409 KB), `StorefrontApiCodecs` (338 KB), `CustomerCodecs` (276 KB), `BackofficeApiCodecs` (187 KB), `ArtworkCodecs` (134 KB), `ManufacturingCodecs` (98 KB) |
| 3 | Scala 3 stdlib + Scala.js runtime | 2.55 MB | 11.2% | 375 KB | 11.1% | Core collections, `BigDecimal`, JS interop runtime |
| 4 | `kyo-ui` + `kyo-i18n` + `kyo-core/data/prelude` | 1.91 MB | 8.4% | 288 KB | 8.5% | Includes 5,302 Kyo `Frame` source-snippet string literals (975 KB raw / 129 KB gzip) |
| 5 | Storefront UI (`ui-core` + `ui` + `ui-browser` + `ui-http-client`) | 1.77 MB | 7.8% | 316 KB | 9.3% | Storefront views, configurator, theme, i18n, browser glue |
| 6 | Backoffice (`ui-admin-core` + `backend/backoffice`) | 1.42 MB | 6.2% | 237 KB | 7.0% | `ui-admin-core` (1.29 MB) + `backend/backoffice` (0.12 MB); also keeps ~100 KB admin-only `ui-core` components (`DataTable`, `ConfirmDialog`, `ActionMenu`, `TabBar`) and ~1.2–1.5 MB admin-only codecs in `CatalogCodecs` / `PricingCodecs` / `ManufacturingCodecs` reachable |
| 7 | Backend domain cores (7 contexts) | 1.03 MB | 4.5% | 196 KB | 5.8% | `catalog`, `pricing`, `customers`, `identity`, `artwork`, `ordering`, `manufacturing` |
| 8 | `scala-java-time` (`scala-java-time-tzdb_sjs1_3:2.7.0`) | 0.64 MB | 2.8% | 104 KB | 3.1% | `tzdb_java.scala` (548 KB) — pulled transitively by Kyo POMs; codebase has zero `ZoneId`/`ZonedDateTime`/`OffsetDateTime`/`TimeZone` usage |
| 9 | In-memory backend & demo fixtures | 0.39 MB | 1.7% | 80 KB | 2.4% | `sample`, `catalog-seed`, `app-wiring`, `notifications`, `ares`, `manufacturing` |
| 10 | Other (`pprint`, `fansi`, etc.) | 0.14 MB | 0.6% | 24 KB | 0.7% | Transitive formatting / diagnostic utilities |

## 2. Primary Optimizations (3-PR Stack)

### PR 1 — Exclude CLDR Locales DB and TZDB from Scala.js Builds

- **Root cause:** Every `kyo-*_sjs1_3:1.0.0-RC7` artifact declares transitive dependencies on `io.github.cquiroz:locales-full-currencies-db_sjs1_3:1.5.4` (full CLDR locale + currency tables for every language/country in the world) and `io.github.cquiroz:scala-java-time-tzdb_sjs1_3:2.7.0` (full IANA timezone database). Because `java.util.Locale` initialization registers the CLDR provider and `java.time` zone lookups reference the TZDB provider, Scala.js cannot dead-code-eliminate either database.
- **Actual usage:** UI copy and number/currency formatting use `kyo-i18n` Fluent bundles (`Translations` / `AdminTranslations`) and domain `Money` formatting rather than full CLDR tables. Only `Locale.ROOT` / `en_US` needs to resolve without error. The codebase has zero usage of `ZoneId`, `ZonedDateTime`, `OffsetDateTime`, or `TimeZone`.
- **Fix:** Exclude `io.github.cquiroz:locales-full-currencies-db_sjs1_3` and `io.github.cquiroz:scala-java-time-tzdb_sjs1_3` across all Scala.js modules (`BackendJsModule` and `UiJsModule`) in `build.mill`, and include `io.github.cquiroz::locales-minimal-en_us-db::1.5.4` so `Locale.ROOT` / `en_US` continues to work cleanly.
- **Expected savings:** ~9.4 MB raw (~41% of baseline) / ~1.4 MB gzip.

### PR 2 — Split Backoffice Out of `modules/ui`

- **Root cause:** `modules/ui` currently hosts both the Storefront SPA and the `#/admin` Backoffice SPA in a single bundle (`ui-admin-core` + `backend.backoffice` + `HttpBackofficeFacade`). Even for regular shoppers who never open `#/admin`, the bundle carries:
  - `ui-admin-core` (1.29 MB raw) and `backend/backoffice` (0.12 MB raw)
  - ~100 KB of admin-only `ui-core` components (`DataTable`, `ConfirmDialog`, `ActionMenu`, `TabBar`)
  - ~1.2–1.5 MB of admin-only JSON codecs (`BackofficeApiCodecs`, plus admin write/config schemas in `CatalogCodecs`, `PricingCodecs`, `ManufacturingCodecs`)
- **Fix:** Remove `ui-admin-core` and `BackofficeFacade` from the storefront bundle (`modules/ui`); serve the standalone Backoffice SPA (`modules/ui-admin`, already deployed at `/admin/`) as its own bundle.
- **Expected savings:** ~2.7–3.0 MB raw / ~400–500 KB gzip from the storefront bundle.

### PR 3 — Split Production HTTP Entrypoints from Static In-Memory Demo Entrypoints

- **Root cause:** Today `modules/ui` (and `modules/ui-admin`, `modules/ui-calculator`) dynamically switches at runtime between `HttpStorefrontFacade` (when `window.__API_BASE_URL__` is set) and the in-memory `SampleShowcaseRuntime` (when running as a static GitHub Pages demo). Because both branches are reachable from `Main`, Scala.js retains **both**:
  - Production HTTP deployments pay for `backend.sample`, `catalog-seed`, `app-wiring`, `notifications`, and all 7 domain `*ServiceLive` engines (~1.4 MB raw + their domain logic).
  - Static in-memory demo deployments pay for `ui-http-client`, `kyo-schema`, and all HTTP wire codecs (~4.1 MB raw).
- **Fix:** Separate production HTTP entrypoints (linking only `ui-http-client` + storefront wire DTOs/codecs, zero `backend.sample` / `*ServiceLive`) from static demo entrypoints (linking only `backend.sample` in-memory wiring, zero `ui-http-client` / `kyo-schema` / HTTP codecs).
- **Expected savings:**
  - Production storefront bundle drops all in-memory backend engines and demo fixtures.
  - Static GitHub Pages demo bundle drops `ui-http-client`, `kyo-schema`, and HTTP codecs (~4.1 MB raw).

## 3. Why Splitting `ui-core` Shared Components Does Not Help

Splitting `modules/ui-core` into finer-grained Mill modules (e.g. separating calculator, storefront, and admin UI primitives) would **not** shrink `ui/main.js`. Scala.js performs whole-program reachability analysis and dead-code elimination (DCE) at link time across all `.sjsir` files regardless of module boundaries:

- `CalculatorView.scala` lives in `ui-core` and already contributes **0 KB** to `ui/main.js`.
- `DesignCodecs` and `NotificationCodecs` live in `backend/json` and already contribute **0 KB** to `ui/main.js`.
- Monolithic shared files that *are* reachable are already small: `AppTheme.scala` is **37.5 KB** raw and `Translations.scala` is **63.4 KB** raw.

Bundle size is governed by **reachability from the entrypoint**, not by Mill module granularity.

## 4. Secondary Optimizations (Follow-up Backlog)

Once the 3 primary PRs land, the remaining largest levers are:

1. **Kyo `Frame` source-snippet string literals (975 KB raw / 129 KB gzip):** Kyo embeds 5,302 compile-time `Frame` literals containing source file paths and code snippets for effect stack traces. Stripping or compacting `Frame` metadata in production JS builds (via Kyo compiler/macro configuration or upstream option) removes ~1 MB raw.
2. **Scala.js `esFeatures` & `semantics`:** Targeting `ESVersion.ES2021` (all modern browsers) produces tighter JS output (`let`/`const`, native classes/arrows/exponentiation). Reviewing `semantics` (e.g. `asInstanceOfs = CheckedBehavior.Unchecked` if acceptable after testing) can further trim runtime checks.
3. **HTTP delivery (Caddy precompression & content-hashed caching):** Precompressing `main.js` at image build time (`zstd -19` and `gzip -9` sidecars served by Caddy `file_server { precompressed zstd br gzip }`) avoids on-the-fly CPU overhead and achieves ~40% smaller wire payloads with zstd vs. gzip. Pairing that with content-hashed filenames (`main.<hash>.js`) and `Cache-Control: public, max-age=31536000, immutable` eliminates repeat downloads across sessions.

## 5. Measured Results

| Stage | Raw (`main.js`) | Gzip (`-9`) | Zstd (`-19`) | Delta vs. Baseline (raw / gzip / zstd) |
|---|---:|---:|---:|---|
| **Baseline** (`develop` @ `a6e97141`) | 22.72 MB | 3.56 MB | 2.11 MB | — |
| **PR 1** — Exclude CLDR locales DB & TZDB | 11.83 MB | 1.91 MB | 1.32 MB | -47.9% / -46.3% / -37.4% |
| **PR 2 + PR 3** — production storefront (`apps.web.storefront`: HTTP only, no backoffice) | 8.19 MB | 1.36 MB | 0.95 MB | -64.0% / -61.7% / -54.8% (vs. PR 1: -30.8% / -28.6% / -27.7%) |
| **PR 2 + PR 3** — GitHub Pages demo (`apps.web.demo`: in-memory, storefront + `#/admin`) | 8.51 MB | 1.64 MB | 1.22 MB | -62.5% / -54.0% / -42.4% (vs. PR 1: -28.1% / -14.2% / -7.9%) |

PR 2 and PR 3 landed together as the restructure's "one web bundle per app × mode" PR
([changelog](../changelog/2026-12-10-web-bundles-per-mode.md)); the PR 1 row's numbers had grown to 13.73 MB / 2224 KB
gzip by then (more features), which is the baseline of the table below. All six bundles (`fullLinkJS`, 2026-12-10):

| Bundle (site) | Before (runtime switch) | After | Δ raw / gzip / zstd |
|---|---|---|---|
| `apps.web.storefront` (Docker `/`) | 13.73 MB · gz 2224 KB · zst 1521 KB (unified `ui`) | **8.19 MB** · gz 1363 KB · zst 954 KB | −40 % / −39 % / −37 % |
| `apps.web.demo` (Pages `/` + `#/admin`) | 13.73 MB · gz 2224 KB · zst 1521 KB | **8.51 MB** · gz 1638 KB · zst 1216 KB | −38 % / −26 % / −20 % |
| `apps.web.backoffice` (Docker `/admin/`) | 10.53 MB · gz 1754 KB · zst 1224 KB | **9.23 MB** · gz 1492 KB · zst 1036 KB | −12 % / −15 % / −15 % |
| `apps.web.calculator` (Docker `/calculator/`) | 6.14 MB · gz 1120 KB · zst 824 KB | **5.36 MB** · gz 946 KB · zst 689 KB | −13 % / −15 % / −16 % |
| `apps.web.demo-calculator` (Pages `/calculator/`) | 6.14 MB · gz 1120 KB · zst 824 KB | **3.67 MB** · gz 839 KB · zst 662 KB | −40 % / −25 % / −20 % |
| `apps.web.studio` (both `/editor/`) | 5.31 MB · gz 1028 KB · zst 783 KB | 5.25 MB · gz 1011 KB · zst 768 KB | −1 % / −2 % / −2 % (unchanged code) |

The layout behind it is in [module-layout-restructure.md](module-layout-restructure.md).
