# Work Changelog

> Session-by-session work logs documenting what was done, decisions made, and issues encountered. Each entry corresponds to a PR, feature, or agent session.

## Format

Each changelog entry is a markdown file named `YYYY-MM-DD-short-description.md` (e.g., `2026-04-13-documentation-knowledge-base.md`).

### Template

```markdown
# [Date] — [Short Title]

**PR:** #[number] or N/A
**Author:** [human / agent name]
**Type:** feature | bugfix | refactoring | documentation | analysis

## Summary

Brief description of what was accomplished in this session.

## Changes Made

- List of concrete changes (files created, modified, deleted)
- ...

## Decisions & Rationale

- Key decisions made and why
- Alternatives considered (if any)

## Issues Encountered

- Problems hit during the session and how they were resolved
- Reference troubleshooting.md entries if applicable

## Follow-up Items

- [ ] Things left to do or discovered during this session
- [ ] ...
```

---

## Log Entries

| Date | Title | PR | Type |
|------|-------|----|------|
| 2026-12-12 | [Laminar UI on cats-effect: Kyo Removed from the Whole Project](2026-12-12-laminar-ui-on-cats-effect.md) | refactor/laminar-cats-effect | refactoring |
| 2026-12-11 | [Backend to cats-effect (`cats-backend`)](2026-12-11-backend-to-cats-effect.md) | #314 | refactoring |
| 2026-12-10 | [Stack Alternatives: `kyo-ui` & `laminar-ui`, One Structure for Every Layer](2026-12-10-stack-alternatives.md) | #311 | docs |
| 2026-12-10 | [Backend Alternatives: `kyo-backend` & `zio-backend`](2026-12-10-backend-alternatives.md) | #308 | docs |
| 2026-12-10 | [Frontend Rewritten from Kyo UI to Laminar](2026-12-10-frontend-to-laminar.md) | refactor/frontend-to-laminar | refactoring |
| 2026-12-10 | [Split BFF Contracts (`01-c-api`) from Implementations + `verifyDeps` Guard](2026-12-10-bff-api-split-dep-guard.md) | refactor/bff-api-split-dep-guard | refactoring |
| 2026-12-10 | [One Web Bundle per App × Mode (HTTP-Only Production, In-Memory Demo)](2026-12-10-web-bundles-per-mode.md) | refactor/web-bundles-per-mode | refactoring |
| 2026-12-09 | [Per-Context `02-o-memory` Adapters, `demo-data` & One `AppAssembly`](2026-12-09-memory-adapters-app-assembly.md) | refactor/memory-adapters-app-assembly | refactoring |
| 2026-12-09 | [Split `ui/core` into kit · shared · configurator · storefront · calculator](2026-12-09-split-ui-core.md) | refactor/split-ui-core | refactoring |
| 2026-12-09 | [Delete `BackofficeClient` in Favour of `BackofficeFacade`](2026-12-09-remove-backoffice-client.md) | refactor/remove-backoffice-client | refactoring |
| 2026-12-09 | [Module Layout Move (`platform/ · modules/ · ui/ · apps/`)](2026-12-09-module-layout-move.md) | refactor/restructure-module-layout | refactoring |
| 2026-12-09 | [Module Layout Restructure Analysis](2026-12-09-module-layout-restructure-analysis.md) | refactor/restructure-module-layout | analysis |
| 2026-12-09 | [Background Manufacturing PDF Queue & Worker (Off Checkout Path)](2026-12-09-design-pdf-background-queue.md) | feat/design-pdf-background-queue | refactoring |
| 2026-12-09 | [Manufacturing-Ready PDF Generator (Phase 2: Chromium → Ghostscript → PDFBox)](2026-12-09-design-pdf-generator-phase2.md) | feat/design-pdf-phase2-renderer | feature |
| 2026-12-08 | [Design Studio Persistence, Background Asset Sync & Multi-RIP Manufacturing PDF Core (Part 1)](2026-12-08-design-manufacturing-pdf-core.md) | feat/design-print-pdf-core | feature |
| 2026-12-08 | [Backoffice Tables Remember Their Split Ratio](2026-12-08-remember-backoffice-split-ratio.md) | feat/remember-backoffice-split-ratio | feature |
| 2026-12-08 | [Guest Order Link](2026-12-08-guest-order-link.md) | feat/guest-order-history | feature |
| 2026-12-06 | [Non-Blocking Storefront Navigation](2026-12-06-storefront-nonblocking-navigation.md) | perf/storefront-nonblocking-navigation | bugfix |
| 2026-12-06 | [Price Matrix Performance (Postgres)](2026-12-06-backend-price-matrix-performance.md) | perf/backend-price-matrix | refactoring |
| 2026-12-06 | [Fast First Paint for the SPAs](2026-12-06-fast-first-paint.md) | perf/fast-first-paint | feature |
| 2026-12-06 | [UI Loading Indicators (network bar & skeletons)](2026-12-06-ui-loading-indicators.md) | feat/ui-loading-indicators | feature |
| 2026-12-05 | [Channel-Agnostic Customer Notifications & Platform Mail Client](2026-12-05-channel-agnostic-notifications.md) | t3/notifications-3-core..7-platform-mail | feature |
| 2026-12-02 | [Cart Line Edit, Copy & Add Artwork (UI)](2026-12-02-cart-line-edit-ui.md) | t3/basket-edit-copy-artwork | feature |
| 2026-12-02 | [Cart Line Editing & Copies (Backend)](2026-12-02-cart-line-edit-backend.md) | t3/cart-line-edit-backend | feature |
| 2026-12-02 | [ARES Company Autofill (UI)](2026-12-02-ares-company-autofill-ui.md) | t3/ares-company-autofill-ui | feature |
| 2026-12-02 | [ARES Company Autofill (Backend)](2026-12-02-ares-company-autofill-backend.md) | t3/ares-company-autofill | feature |
| 2026-12-02 | [One Session per Storefront Client, One Cart per Shopper](2026-12-02-shopper-sessions.md) | t3/shopper-sessions | refactoring |
| 2026-12-02 | [UI & HTTP Cleanups](2026-12-02-ui-http-cleanups.md) | t3/storefront-cleanups | refactoring |
| 2026-12-02 | [Artwork Upload Limits & Safe File Serving](2026-12-02-artwork-upload-limits.md) | t3/artwork-upload-limits | feature |
| 2026-12-01 | [Relational Persistence for Transactional Contexts](2026-12-01-relational-db-columns.md) | t3/relational-db-columns | refactoring |
| 2026-11-27 | [Full Product Configuration on Cart & Order Lines](2026-11-27-order-line-full-product-configuration.md) | t3/store-full-product-config-on-order-lines | feature |
| 2026-11-26 | [Backoffice Customer Management UX Redesign](2026-11-26-backoffice-customer-detail-ux.md) | t3/backoffice-customer-detail-ux | feature |
| 2026-11-26 | [Order-Line Production Instructions](2026-11-26-order-line-production-notes.md) | t3/order-line-manufacturing-note | feature |
| 2026-11-26 | [Backoffice Margin Simulator Inputs Fixed](2026-11-26-backoffice-margin-simulator-fix.md) | t3/fix-backoffice-margin-simulator | bugfix |
| 2026-11-26 | [Backoffice B2B Agreement Editor](2026-11-26-backoffice-b2b-agreement-editor.md) | t3/backoffice-b2b-agreement-config | feature |
| 2026-11-25 | [Mobile Configurator Sticky Price Dock](2026-11-25-mobile-configurator-sticky-dock.md) | t3/mobile-configurator-sticky-bar | feature |
| 2026-11-25 | [Searchable Material Combo Box](2026-11-25-configurator-material-combobox.md) | t3/configurator-material-searchable-combobox | feature |
| 2026-11-24 | [UI Visual & UX Modernization](2026-11-24-ui-visual-ux-modernization.md) | t3/optimise-ui-visual-ux | feature |
| 2026-11-24 | [Backend Rewritten on Kyo](2026-11-24-kyo-backend-rewrite.md) | t3/rewrite-backend-in-kyo | refactoring |
| 2026-11-23 | [Quick Order Re-priced on the Server](2026-11-23-quick-order-server-pricing.md) | rewrite/backend-core | bugfix |
| 2026-11-23 | [HTTP API, Server & Frontend Network Wiring (Phase 4)](2026-11-23-phase4-http-api.md) | feat/phase4-http-api | feature |
| 2026-11-23 | [PostgreSQL Persistence & Artwork Blob Storage (Phase 3)](2026-11-23-phase3-postgres-persistence.md) | feat/phase3-postgres-persistence | feature |
| 2026-08-13 | [Standalone Embeddable Price Calculator](2026-08-13-standalone-calculator-widget.md) | — | feature |
| 2026-05-03 | [Printing Method Setup Fee](2026-05-03-printing-method-setup-fee.md) | copilot/add-setup-fee-for-print-methods | feature |
| 2026-05-03 | [Promotional Ink Config Pricing Fix (DTG, Sublimation, UV Flatbed Mug)](2026-05-03-dtg-sublimation-uv-mug-pricing-fix.md) | copilot/check-prices-for-print-methods | bugfix |
| 2026-05-03 | [Ink Config Single-Sided Constraint & Sticker Pricing Fix](2026-05-03-ink-config-single-sided-constraint.md) | copilot/check-prices-for-print-methods | bugfix |
| 2026-04-28 | [Print Method Pricing Gaps & New Sticker Methods](2026-04-28-print-method-pricing-gaps.md) | copilot/check-prices-for-print-methods | feature |
| 2026-04-28 | [Email Order Option](2026-04-28-email-order-option.md) | copilot/add-email-order-option-ui | feature |
| 2026-04-26 | [Binding Page Constraints Refactor](2026-04-26-binding-page-constraints-refactor.md) | — | refactoring |
| 2026-04-25 | [Fix Lamination Pricing: Per Sheet and Per Area](2026-04-25-fix-lamination-pricing-per-sheet-area.md) | — | bugfix |
| 2026-04-22 | [Update minimum order price to 200 CZK](2026-04-22-update-minimum-order-price-200-czk.md) | — | bugfix |
| 2026-04-22 | [Additive Ink Configuration Pricing](2026-04-22-ink-configuration-additive-pricing.md) | #135 | feature |
| 2026-04-22 | [Ink Configuration Pricing Analysis](2026-04-22-ink-configuration-pricing-analysis.md) | — | analysis |
| 2026-04-21 | [Fix Manufacturing UI crash and Pricelist empty table](2026-04-21-fix-manufacturing-ui-and-pricelist-table.md) | #134 | bugfix |
| 2026-04-21 | [Scoring: stepper input and pricing fix](2026-04-21-scoring-stepper-and-pricing-fix.md) | — | bugfix |
| 2026-04-20 | [Creasing/Scoring feature](2026-04-20-scoring-creasing-feature.md) | — | feature |
| 2026-04-20 | [Banner Product Overhaul](2026-04-20-banner-product-overhaul.md) | — | feature |
| 2026-04-18 | [Fix Mill SSL failure in Copilot Agent environment](2026-04-18-fix-mill-ssl-copilot-agent.md) | — | bugfix |
| 2026-04-16 | [Compact UI Redesign for ProductBuilderApp](2026-04-16-compact-ui-redesign.md) | — | refactoring |
| 2026-04-16 | [Remove sbt from root docs and GitHub pipeline](2026-04-16-remove-sbt-from-docs-and-pipeline.md) | — | documentation |
| 2026-04-15 | [Price preview validate button & per-item display layout](2026-04-15-price-preview-validate-button-layout.md) | — | bugfix |
| 2026-04-13 | [Documentation knowledge base & agent skills](2026-04-13-documentation-knowledge-base.md) | — | documentation |
| 2026-04-13 | [Extract post-work docs into Claude Code skill](2026-04-13-claude-skills-extraction.md) | — | documentation |
