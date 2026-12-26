# Architecture & Design

Cross-cutting technical architecture of the platform — how modules, persistence, HTTP APIs, UI libraries, and multi-tenancy fit together.

| Document | Description |
|---|---|
| [module-layout.md](module-layout.md) | `platform/ · modules/ · ui/ · apps/` modular monolith layout, BFF contract split, per-mode web bundles, and `./mill verifyDeps` rules |
| [persistence-and-http-api.md](persistence-and-http-api.md) | PostgreSQL persistence (`kyo-sql`, schema per context, migrations), `kyo-http` API & OpenAPI, `BlobStorage`, HTTP clients, and Kyo conventions |
| [ui-design-system.md](ui-design-system.md) | Shared ZIO + Laminar UI design system (`ui/kit` theme tokens, light/dark/system mode, icons, responsive rules, loading bar & skeletons) |
| [ui-component-catalog.md](ui-component-catalog.md) | Plan and API of the reusable UI components in `ui/kit`: form fields, validation, buttons, catalog app, later waves |
| [ui-component-catalog-waves-2-4.md](ui-component-catalog-waves-2-4.md) | Detailed plan of the later waves: choices, overlays, feedback, layout, data, dates |
| [saas-multitenancy.md](saas-multitenancy.md) | Proposed SaaS & multi-tenancy architecture: `Env[CallContext]`, ambient transactions, PostgreSQL RLS, and phased rollout |

## Module-Local Technical Docs

Detailed capabilities, boundaries, and internal pipelines for individual bounded contexts live in their own folders:

- **[modules/design/README.md](../../modules/design/README.md)** — Design Studio editor, print document model, die-cut stickers, sync & 3-stage manufacturing PDF renderer
- **[modules/artwork/README.md](../../modules/artwork/README.md)** — Artwork lifecycle, preflight, `ArtworkStoragePolicy` & staged streaming upload protocol
- **[modules/notifications/README.md](../../modules/notifications/README.md)** — Channel-agnostic outbox, templates, `EventBus` ACL & mail delivery
- **[.agents/skills/platform-and-adapters/SKILL.md](../../.agents/skills/platform-and-adapters/SKILL.md)** — Backend layering checklist (`01-c-core` vs `02-*` adapters vs `platform`)
