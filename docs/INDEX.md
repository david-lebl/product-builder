# Documentation Index

> Master table of contents for all project documentation. This is the entry point for finding analysis, specifications, guides, and knowledge base articles.

## 📋 Specifications

Core feature specifications — stable documents describing *what* the system does.

| Document | Description |
|----------|-------------|
| [features.md](features.md) | Comprehensive feature overview of the entire system |
| [pricing.md](pricing.md) | Pricing engine specification with 24 rule types and worked examples |
| [b2b-agreements.md](b2b-agreements.md) | B2B customer price agreements — rules, precedence, and the backoffice Form/JSON editor |
| [visual-product-types.md](visual-product-types.md) | Legacy (pre-Kyo PoC) visual editor product types — superseded by the Design Studio architecture doc |
| [manufacturing-speed-pipeline.md](manufacturing-speed-pipeline.md) | Order completion time estimation — 8-stage pipeline specification |
| [new-product-specification.md](new-product-specification.md) | Specification for adding new product types to the system |
| [help-information.md](help-information.md) | Contextual help system specification (field-level `?` and `i` buttons) |
| [email-order-option.md](email-order-option.md) | Email order option — pre-filled modal popup for requesting orders via email |
| [standalone-calculator.md](standalone-calculator.md) | Embeddable price calculator widget — scope, e-mail ordering, indicative (non-promised) lead times, and the two embedding modes |
| [order-line-product-configuration.md](order-line-product-configuration.md) | What a cart/order line stores about the product (finish sides & settings, orientation, bleed, binding, delivery format) and how it drives the backoffice view and artwork preflight |
| [cart-line-editing.md](cart-line-editing.md) | Editing cart lines in place, copying a line as an alternative (artwork copied), adding missing artwork from the cart/checkout — rules, BFF operations and UX |
| [company-registry-autofill.md](company-registry-autofill.md) | Czech IČO / DIČ validation and ARES company autofill — rules, `CompanyRegistry` port, endpoints, per-runtime wiring, form UX and the backend-vs-frontend decision |
| [backoffice-customer-management.md](backoffice-customer-management.md) | Backoffice customer list, registration form, and customer detail (header actions, KPI tiles, Profile / Pricing & Terms / Orders / Artworks / Activity tabs) |
| [ui-loading-indicators.md](ui-loading-indicators.md) | Global network progress bar (in-flight request counter, 150 ms delay, a11y, reduced motion) and skeleton placeholders for quotes / price matrices; per-preset rendering on product detail |
| [guest-order-link.md](guest-order-link.md) | Guest order link — private per-order `#/order/<key>` page from order e-mails (view, pay, upload / revise artwork), why not grouping by e-mail, `OrderAccess` API and `X-Order-Key` routes |

## 🔬 Analysis & Research

Research documents, gap analyses, and architecture decisions — context for *why* things are the way they are.

| Document | Description |
|----------|-------------|
| [analysis/module-layout-restructure.md](analysis/module-layout-restructure.md) | `platform/ · modules/ · ui/ · apps/` layout (PRs 1–6 done, deviations in §10.1): one web entrypoint per app × mode (measured −40 % storefront / −38 % demo raw), `ui-core` split, per-context `02-o-memory`, single `AppAssembly`, dependency rules enforced by `./mill verifyDeps` & 7-PR migration plan |
| [analysis/storefront-js-bundle-size.md](analysis/storefront-js-bundle-size.md) | Storefront Scala.js bundle size profile (22.72 MB raw / 3.56 MB gzip / 2.11 MB zstd baseline) and 3-PR optimization plan: exclude CLDR/TZDB, split Backoffice, split prod HTTP vs. static demo entrypoints |
| [analysis/saas-multitenancy-and-call-context.md](analysis/saas-multitenancy-and-call-context.md) | SaaS & multi-tenancy architecture: single-tenant vs. shared multi-tenant models, `Env[CallContext(tenantId, actor)]` for RBAC & DB audit, `kyo.Local` ambient transactions, PostgreSQL RLS, and phased rollout timeline |
| [analysis/artwork-storage-limits.md](analysis/artwork-storage-limits.md) | Artwork storage abuse prevention (phase 0 implemented): upload/download flow, security defects (public blobs, XSS via MIME, draft IDORs), size/type limits, quotas, retention per order state, blob ledger, sweeper & phased rollout |
| [analysis/artwork-upload-streaming.md](analysis/artwork-upload-streaming.md) | Streaming artwork uploads (analysis): replace base64 JSON with staged raw-body uploads, XHR progress, streaming Local/GCS blob storage, direct-to-GCS signed URLs, download streaming & authorization |
| [analysis/order-line-production-notes.md](analysis/order-line-production-notes.md) | Customer production instructions per order line vs. a customer ↔ backoffice conversation: decision (dedicated field now, one order-level thread later) and resulting model |
| [analysis/visual-editor-architecture.md](analysis/visual-editor-architecture.md) | Design Studio (visual editor): document model in mm/pt, shared SVG renderer, local-first IndexedDB storage, server sync & asset upload design, print-PDF pipeline, iframe embedding & bundle-size measurements |
| [analysis/sticker-die-cut-and-pdf.md](analysis/sticker-die-cut-and-pdf.md) | Design Studio die-cut & kiss-cut stickers: parametric shapes, pure-Scala auto-contour tracing from transparent images, material & 3D preview, frontend vs. backend split, and 3-stage CMYK + spot-color PDF/X-4 pipeline |
| [analysis/ci-optimization-plan.md](analysis/ci-optimization-plan.md) | GitHub Actions / Mill CI review: fixed issues (CI skipped `develop` PRs, broken preview cleanup, custom Mill wrapper) and backlog (scalafmt enforcement, scalafix, staged jobs, `out/` caching, Scala Steward) |
| [analysis/kyo-ecosystem-findings.md](analysis/kyo-ecosystem-findings.md) | Kyo 1.0.0-RC7 bugs, gaps & footguns found during the backend rewrite (with reproductions) — input for upstream issues |
| [analysis/zio-ecosystem-findings.md](analysis/zio-ecosystem-findings.md) | ZIO / zio-http / zio-schema / jsoniter-scala / Magnum bugs, gaps & footguns found building the `zio-backend` alternative — input for upstream issues |
| [analysis/typelevel-ecosystem-findings.md](analysis/typelevel-ecosystem-findings.md) | cats-effect / fs2 / circe / Doobie / http4s Ember / Tapir / munit bugs, gaps & footguns found building the `cats-backend` alternative — input for upstream issues |
| [analysis/laminar-ecosystem-findings.md](analysis/laminar-ecosystem-findings.md) | Laminar / Airstream / scalajs-env-jsdom-nodejs / jsdom bugs, gaps & footguns found building the `laminar-ui` alternative (pure-Laminar reproductions) — input for upstream issues |
| [stack-alternatives/README.md](stack-alternatives/README.md) | Stack alternatives (`<stack>-<layer>` branches: `kyo-backend`, `zio-backend`, `cats-backend`, `kyo-ui`, `laminar-ui`, …): all alternatives, findings documents, rules, how to add one or move `develop` to one |
| [stack-alternatives/backend/README.md](stack-alternatives/backend/README.md) · [benchmarks.md](stack-alternatives/backend/benchmarks.md) | Backend alternatives: scope, summary, history; Kyo vs ZIO vs ZIO + jsoniter vs cats-effect throughput, latency, start-up, memory, build, bundle sizes (+ method, `scripts/backend-bench/`) |
| [stack-alternatives/backend/kyo-backend.md](stack-alternatives/backend/kyo-backend.md) / [zio-backend.md](stack-alternatives/backend/zio-backend.md) / [cats-backend.md](stack-alternatives/backend/cats-backend.md) | Per-alternative backend stack, achievements, outside-visible differences, costs, how to refresh |
| [stack-alternatives/ui/README.md](stack-alternatives/ui/README.md) · [comparison.md](stack-alternatives/ui/comparison.md) | UI alternatives: scope, summary, history, candidates (Tyrian, Calico, …); Kyo UI vs Laminar bundle sizes, link / compile / test times, code size (+ method) |
| [stack-alternatives/ui/kyo-ui.md](stack-alternatives/ui/kyo-ui.md) / [laminar-ui.md](stack-alternatives/ui/laminar-ui.md) | Per-alternative UI stack, achievements, benefits, costs, how to refresh |
| [analysis/printing-domain-analysis.md](analysis/printing-domain-analysis.md) | Comprehensive printing industry domain analysis (50+ product categories, materials, methods) |
| [analysis/domain-model-gap-analysis.md](analysis/domain-model-gap-analysis.md) | Comparison of domain model vs real-world printing requirements (8 priority gaps) |
| [analysis/sheet-based-pricing.md](analysis/sheet-based-pricing.md) | Technical design for sheet-based material pricing with nesting algorithm |
| [analysis/manufacturing-workflow-analysis.md](analysis/manufacturing-workflow-analysis.md) | Manufacturing workflow design and state management analysis |
| [analysis/express-manufacturing-analysis.md](analysis/express-manufacturing-analysis.md) | Express/fast manufacturing workflows and timeline analysis |
| [analysis/catalog-editor-architecture.md](analysis/catalog-editor-architecture.md) | Architecture decisions for Phase 9 catalog configuration UI |
| [analysis/ui-kit-review.md](analysis/ui-kit-review.md) | Review of ui-framework components and styling gap analysis |
| [analysis/roll-up.md](analysis/roll-up.md) | Roll-up/retractable banner product specification (2 components, area-based pricing) |
| [analysis/claude-skills-vs-claudemd.md](analysis/claude-skills-vs-claudemd.md) | Analysis of Claude Code skills vs CLAUDE.md — when to use each, decision matrix |
| [analysis/ink-configuration-pricing.md](analysis/ink-configuration-pricing.md) | Analysis of the old `InkConfigurationFactor` model, its structural problems, and the implemented additive `InkConfigurationSheetPrice` + `InkConfigurationAreaPrice` rules |

## 📐 Plans & Roadmaps

Implementation plans and future feature designs.

| Document | Description |
|----------|-------------|
| [../PLAN.md](../PLAN.md) | Goals, guiding decisions, and phase status overview (details in the platform roadmap) |
| [manufacturing-implementation-plan.md](manufacturing-implementation-plan.md) | Manufacturing system phases 1–8 implementation plan |
| [customer-portal-plan.md](customer-portal-plan.md) | Customer-facing order tracking portal (5 use cases, 12 future features) |
| [customer-management-plan.md](customer-management-plan.md) | Customer account management feature plan |
| [../docs_roadmap/platform_roadmap.md](../docs_roadmap/platform_roadmap.md) | Platform roadmap — Phases 1–6 (backoffice, persistence, HTTP API, artwork & editor) with implementation status |

## 🛠 Developer Guides

How-to guides for developers working with the codebase.

| Document | Description |
|----------|-------------|
| [ui-guide.md](ui-guide.md) | Build, run, and test instructions (Mill), Laminar UI architecture (Ref, render, Loaders, CSS strings, jsdom tests) |
| [../HOW_TO_RUN.md](../HOW_TO_RUN.md) | Local development script (`scripts/dev.scala`) for frontend, backend, and PostgreSQL combinations |
| [ui-design-system.md](ui-design-system.md) | UI design system — theme tokens, light/dark/system mode, icons, shared controls, responsive rules |
| [running-the-platform.md](running-the-platform.md) | How to run the API server (dev `MemoryMain` / `DevPostgresMain`, prod `ProdMain`), env-var configuration, demo logins, pointing the SPAs/calculator at it, server options, and tests |
| [staging-deployment.md](../deploy/staging/staging-deployment.md) | Staging deployment guide — Dockerfiles, Caddy reverse proxy, GHCR CI/CD (`develop` → staging, `main` → prod), and Docker Compose behind Cloudflare Tunnel & Access (GCP VM + On-Prem) |
| [backend-persistence-and-http-api.md](backend-persistence-and-http-api.md) | PostgreSQL persistence (kyo-sql, schema per context, migration runner), kyo-http API (OpenAPI & Swagger), prod/dev entrypoints, HTTP client wiring (`window.__API_BASE_URL__`), artwork `BlobStorage`, and Kyo coding conventions |
| [backend-persistence-and-http-api.md](backend-persistence-and-http-api.md) | PostgreSQL persistence (kyo-sql, schema per context, migration runner, in-memory configuration caches), kyo-http API (OpenAPI & Swagger), `--storage=memory\|postgres`, HTTP client wiring (`window.__API_BASE_URL__`), artwork `BlobStorage`, and Kyo coding conventions |
| [adding-new-product-guide.md](adding-new-product-guide.md) | Step-by-step guide for adding new products to the catalog |
| [../CLAUDE.md](../CLAUDE.md) | AI assistant guidance — architecture, build commands, coding conventions |

## 🏗 Refactoring

Technical debt and improvement plans.

| Document | Description |
|----------|-------------|
| [refactoring/css-architecture.md](refactoring/css-architecture.md) | CSS modularization plan — split monolithic 4,875-line CSS into 12 modules |

## 🔧 Troubleshooting

| Document | Description |
|----------|-------------|
| [troubleshooting.md](troubleshooting.md) | Known issues, agent session problems, and solutions |

## 📝 Work Changelog

Session-by-session work logs documenting what was done, decisions made, and issues encountered.

| Document | Description |
|----------|-------------|
| [changelog/2026-12-12-shared-tapir-api.md](changelog/2026-12-12-shared-tapir-api.md) | Refactoring — cross-compiled Tapir endpoint definitions (`StorefrontEndpoints`, `BackofficeEndpoints`) shared between http4s server routes, OpenAPI docs, and `ui/http-client` (`tapir-sttp-client4`); platform-split `ApiSchemas` |
| [changelog/2026-12-12-laminar-ui-on-cats-effect.md](changelog/2026-12-12-laminar-ui-on-cats-effect.md) | Refactoring — `laminar-ui` merged into `cats-backend` and its state workflows ported from Kyo to cats-effect `IO`: no Kyo left in the project, kit bridge on `IO` / `Resource`, UI tests on `CESpec` (Node + jsdom) |
| [changelog/2026-12-10-stack-alternatives.md](changelog/2026-12-10-stack-alternatives.md) | Docs — `docs/backend-alternatives/` generalised into `docs/stack-alternatives/` (layers backend & UI); `kyo-ui` / `laminar-ui` alternatives with a comparison, Laminar ecosystem findings, Kyo UI findings #23–#28 |
| [changelog/2026-12-10-backend-alternatives.md](changelog/2026-12-10-backend-alternatives.md) | Docs — backend alternatives (`kyo-backend`, `zio-backend`) documented with benchmarks, ZIO ecosystem findings, benchmark scripts |
| [changelog/2026-12-10-frontend-to-laminar.md](changelog/2026-12-10-frontend-to-laminar.md) | Refactoring — frontend rewritten from Kyo UI to Laminar 17 (Airstream state, Kyo-effect bridge, CSS strings per library), Scala.js-only `ui.*` modules + new `ui/ports`, UI tests on Node + jsdom |
| [changelog/2026-12-10-bff-api-split-dep-guard.md](changelog/2026-12-10-bff-api-split-dep-guard.md) | Refactoring — BFF contracts split into `01-c-api` (facade trait + models) and `01-c-core` (`*FacadeLive`), consumers see only the contract; `./mill verifyDeps` module-graph guard in CI |
| [changelog/2026-12-09-memory-adapters-app-assembly.md](changelog/2026-12-09-memory-adapters-app-assembly.md) | Refactoring — per-context `02-o-memory` adapters, `apps/runtime/demo-data`, one `AppAssembly` over `ContextAdapters` (memory & Postgres), merged capacity bridge |
| [changelog/2026-12-08-guest-order-link.md](changelog/2026-12-08-guest-order-link.md) | Feature — guest orders followed through a private per-order link: `OrderAccessKey`, `OrderAccess` facade API, `/order-link` routes, e-mail links, `#/order/<key>` page |
| [changelog/2026-12-06-env-config-split-mains.md](changelog/2026-12-06-env-config-split-mains.md) | Refactoring — separate prod (`apps.server.prod`, no `sample`) and dev (`apps.server.dev`) entrypoints, env-only typed config via `EnvReader` + `ConfigReaders` |
| [changelog/2026-12-06-storefront-nonblocking-navigation.md](changelog/2026-12-06-storefront-nonblocking-navigation.md) | Bugfix — storefront event handlers no longer await network I/O (Kyo UI single event drain); loads observe state via `Loaders` (`Signal.observe` + scoped `Fiber.init`), concurrent per-preset quotes & matrices |
| [changelog/2026-12-06-backend-price-matrix-performance.md](changelog/2026-12-06-backend-price-matrix-performance.md) | Refactoring — in-memory caching of catalog/pricing configuration documents (invalidated on write), parallel price-matrix rows; matrix 96 → 1 DB round trip |
| [changelog/2026-12-06-fast-first-paint.md](changelog/2026-12-06-fast-first-paint.md) | Feature — static EN/CS boot splash in every SPA, non-blocking web font, concurrent boot round-trips, staff data deferred until #/admin |
| [changelog/2026-12-06-ui-loading-indicators.md](changelog/2026-12-06-ui-loading-indicators.md) | Feature — global network progress bar (in-flight counter in the HTTP client) and skeleton placeholders for quotes / price matrices; per-preset rendering on product detail |
| [changelog/2026-12-07-streaming-artwork-uploads.md](changelog/2026-12-07-streaming-artwork-uploads.md) | Feature — staged artwork uploads: streaming `BlobStorage` + `ContentIngest` verification, part-based raw PUTs with XHR progress, keys instead of URLs, direct-to-store ready |
| [changelog/2026-12-02-cart-line-edit-ui.md](changelog/2026-12-02-cart-line-edit-ui.md) | Feature — cart drawer Edit / Copy as alternative / Add artwork, configurator edit & copy modes, add missing artwork from checkout |
| [changelog/2026-12-02-cart-line-edit-backend.md](changelog/2026-12-02-cart-line-edit-backend.md) | Feature — cart lines re-open as their exact configuration, update in place, copy as an alternative with copied artwork; structured `InkSnapshot` |
| [changelog/2026-12-02-ares-company-autofill-ui.md](changelog/2026-12-02-ares-company-autofill-ui.md) | Feature — IČO-first company forms with ARES autofill (checkout *Buying as* switch, backoffice create/profile), browser ARES in the static demo |
| [changelog/2026-12-02-ares-company-autofill-backend.md](changelog/2026-12-02-ares-company-autofill-backend.md) | Feature — IČO / DIČ validation on writes, `CompanyRegistry` port, ARES adapter (JVM + browser), storefront/backoffice lookup routes |
| [changelog/2026-12-02-shopper-sessions.md](changelog/2026-12-02-shopper-sessions.md) | Refactoring — one server-issued session per storefront client (guest or customer), drafts and the cart owned by the session's `Shopper`, sign-in carries them over, `CartId` removed, session purge & throttling |
| [changelog/2026-12-02-ui-http-cleanups.md](changelog/2026-12-02-ui-http-cleanups.md) | Refactoring — one bearer-header declaration for all routes, `StorefrontClient` port removed (UI uses `StorefrontFacade`), shared `ui-browser` glue |
| [changelog/2026-12-02-artwork-upload-limits.md](changelog/2026-12-02-artwork-upload-limits.md) | Feature — artwork upload limits: content-sniffed formats, tiered size/revision limits enforced by the artwork service, safe blob serving, upload rate limit, limits as Scala settings |
| [changelog/2026-12-01-relational-db-columns.md](changelog/2026-12-01-relational-db-columns.md) | Refactoring — identity, customers, ordering, artwork & promo codes persisted in relational tables instead of JSONB aggregates (catalog/pricing configuration stays JSONB) |
| [changelog/2026-11-27-product-detail-custom-first.md](changelog/2026-11-27-product-detail-custom-first.md) | Feature — product detail leads with "Configure your own" / "Design it online"; presets become a secondary quick start |
| [changelog/2026-11-26-backoffice-customer-detail-ux.md](changelog/2026-11-26-backoffice-customer-detail-ux.md) | Feature — customer detail redesign (per-section editing, terms editor, tier preview, KPI tiles), validated registration, duplicate-ID guard |
| [changelog/2026-11-26-backoffice-margin-simulator-fix.md](changelog/2026-11-26-backoffice-margin-simulator-fix.md) | Bugfix — Backoffice Margin Simulator selects no longer reset (option `selected`), digit-filtered quantity, inputs applied on run |
| [changelog/2026-11-26-mill-pinned-jdk25.md](changelog/2026-11-26-mill-pinned-jdk25.md) | Session log for pinning JDK 25 in `build.mill` (`mill-jvm-version`) so no manual JDK switching is needed |
| [changelog/2026-11-25-ci-workflow-review.md](changelog/2026-11-25-ci-workflow-review.md) | Session log for the CI workflow fixes, official Mill launcher, caching and report-only scalafmt check |
| [changelog/2026-11-25-scalajs-link-oom.md](changelog/2026-11-25-scalajs-link-oom.md) | Session log for the Scala.js link OutOfMemoryError fix (Mill daemon `-Xmx6g`) |
| [changelog/2026-11-25-fulllinkjs-oom-deploy.md](changelog/2026-11-25-fulllinkjs-oom-deploy.md) | Session log for the deploy `fullLinkJS` OutOfMemoryError fix (link bundles one at a time) |
| [changelog/README.md](changelog/README.md) | Changelog format, template, and log entries index |
| [changelog/2026-11-27-order-line-full-product-configuration.md](changelog/2026-11-27-order-line-full-product-configuration.md) | Feature — cart and order lines keep the full product configuration (finish sides/settings, orientation, bleed, binding, delivery format) |
| [changelog/2026-11-26-order-line-production-notes.md](changelog/2026-11-26-order-line-production-notes.md) | Feature — optional customer production instructions per cart/order line (configurator, cart, My orders, backoffice, manufacturing) |
| [changelog/2026-11-26-backoffice-b2b-agreement-editor.md](changelog/2026-11-26-backoffice-b2b-agreement-editor.md) | Feature — full B2B agreement editor in the backoffice (category/material/finish discounts, fixed rates, JSON mode) |
| [changelog/2026-11-25-mobile-configurator-sticky-dock.md](changelog/2026-11-25-mobile-configurator-sticky-dock.md) | Feature — sticky bottom price dock on mobile/tablet with expandable price-detail sheet, add-to-cart feedback and bottom-sheet cart |
| [changelog/2026-11-25-configurator-material-combobox.md](changelog/2026-11-25-configurator-material-combobox.md) | Feature — searchable rich material combo box (name/surface/gsm ranges, EN+CS) with weight-variant pills in the configurator |
| [changelog/2026-11-24-ui-visual-ux-modernization.md](changelog/2026-11-24-ui-visual-ux-modernization.md) | UI modernization — CSS-variable theme with dark mode, icon set, shared controls, storefront & backoffice redesign, layout bug fixes |
| [changelog/2026-11-24-kyo-backend-rewrite.md](changelog/2026-11-24-kyo-backend-rewrite.md) | Refactoring — whole backend on Kyo: effects, kyo-schema JSON, kyo-sql persistence, kyo-http API/server/client, kyo-test & kyo-pod |
| [changelog/2026-11-23-quick-order-server-pricing.md](changelog/2026-11-23-quick-order-server-pricing.md) | Bugfix — quick-order checkout sends a configuration (`QuickOrderItem`) and is re-priced server-side instead of trusting a client price |
| [changelog/2026-11-23-phase4-http-api.md](changelog/2026-11-23-phase4-http-api.md) | Roadmap Phase 4 — per-BFF Tapir HTTP API, ZIO HTTP server (`--storage=memory\|postgres`), HTTP clients & frontend mode switch |
| [changelog/2026-11-23-phase3-postgres-persistence.md](changelog/2026-11-23-phase3-postgres-persistence.md) | Roadmap Phase 3 + 5.1 storage — PostgreSQL persistence (Magnum + Flyway), DB seeder, contract tests, artwork BlobStorage |
| [changelog/2026-05-03-printing-method-setup-fee.md](changelog/2026-05-03-printing-method-setup-fee.md) | Add PrintingMethodSetupFee pricing rule; update all three sample pricelists and affected tests |
| [changelog/2026-05-03-dtg-sublimation-uv-mug-pricing-fix.md](changelog/2026-05-03-dtg-sublimation-uv-mug-pricing-fix.md) | Fix missing ink config prices for DTG, sublimation, and UV flatbed on mugs in pricelistCzkSheet |
| [changelog/2026-05-03-ink-config-single-sided-constraint.md](changelog/2026-05-03-ink-config-single-sided-constraint.md) | IsSingleSided predicate, large-format inkjet single-sided constraint, pricelistCzkSheet solvent/Epson pricing fix, UI ink config selector filtering |
| [changelog/2026-04-28-print-method-pricing-gaps.md](changelog/2026-04-28-print-method-pricing-gaps.md) | Print method pricing gap analysis, new solvent/Epson 8-color methods, sticker category update; sticker material/method constraints and silent ink-cost bug fix |
| [changelog/2026-04-28-email-order-option.md](changelog/2026-04-28-email-order-option.md) | Add "Order via Email" button and pre-filled modal popup to the product builder UI |
| [changelog/2026-04-26-binding-page-constraints-refactor.md](changelog/2026-04-26-binding-page-constraints-refactor.md) | Refactor booklet page rules into TechnologyConstraints; add weight-based saddle stitch tiers and binding method max-page limits |
| [changelog/2026-04-25-fix-lamination-pricing-per-sheet-area.md](changelog/2026-04-25-fix-lamination-pricing-per-sheet-area.md) | Fix finish surcharges: sheet-priced → per press sheet; area-priced → per m² |
| [changelog/2026-04-22-update-minimum-order-price-200-czk.md](changelog/2026-04-22-update-minimum-order-price-200-czk.md) | Update minimum order price from 500 CZK to 200 CZK in sample pricelists |
| [changelog/2026-04-22-ink-configuration-pricing-analysis.md](changelog/2026-04-22-ink-configuration-pricing-analysis.md) | Analysis document for ink configuration pricing — additive per-press model proposal |
| [changelog/2026-04-21-fix-manufacturing-ui-and-pricelist-table.md](changelog/2026-04-21-fix-manufacturing-ui-and-pricelist-table.md) | Fix Manufacturing UI blank page and Pricelist empty table (regressions from PR #133) |
| [changelog/2026-04-21-scoring-stepper-and-pricing-fix.md](changelog/2026-04-21-scoring-stepper-and-pricing-fix.md) | Scoring: replace radio buttons with stepper input; fix MissingScoringPrice error in pricelistCzkSheet |
| [changelog/2026-04-20-scoring-creasing-feature.md](changelog/2026-04-20-scoring-creasing-feature.md) | Session log for Creasing/Scoring feature (ScoringParams, ScoringCountSurcharge, ScoringSetupFee, max-crease caps) |
| [changelog/2026-04-20-banner-product-overhaul.md](changelog/2026-04-20-banner-product-overhaul.md) | Session log for Banner Product Overhaul (PVC 510g, area tiers, gum rope, max-dimension rule) |
| [changelog/2026-04-16-remove-sbt-from-docs-and-pipeline.md](changelog/2026-04-16-remove-sbt-from-docs-and-pipeline.md) | Session log for removing sbt from root docs and CI pipeline |
| [changelog/2026-04-15-price-preview-validate-button-layout.md](changelog/2026-04-15-price-preview-validate-button-layout.md) | Session log for moving validate action/per-item price into the price preview card |
