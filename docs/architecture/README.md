# Architecture & Design

Cross-cutting technical architecture of the platform.

| Document | Description |
|---|---|
| [module-layout.md](module-layout.md) | `platform/ · modules/ · ui/ · apps/` layout, BFF contract split, per-mode web bundles, `pnpm verify-deps` rules |
| [persistence-and-http-api.md](persistence-and-http-api.md) | PostgreSQL persistence, migrations, endpoint contracts & OpenAPI, wire format, sessions, `BlobStorage` & staged uploads |
| [ui-design-system.md](ui-design-system.md) | Shared design system (`ui/kit` theme tokens, light/dark/system mode, icons, responsive rules, loading bar & skeletons) |
| [saas-multitenancy.md](saas-multitenancy.md) | Proposal: multi-tenancy, `CallContext`, PostgreSQL RLS, phased rollout |

## Module-Local Technical Docs

- **[modules/design/README.md](../../modules/design/README.md)** — Design Studio, print document model, die-cut stickers, sync & manufacturing PDFs
- **[modules/artwork/README.md](../../modules/artwork/README.md)** — artwork lifecycle, preflight, `ArtworkStoragePolicy` & staged streaming uploads
- **[modules/notifications/README.md](../../modules/notifications/README.md)** — channel-agnostic outbox, templates, `EventBus` ACL & mail delivery
- **[ui/kit/README.md](../../ui/kit/README.md)** — UI state primitives, components, theme and i18n API
- **[.claude/skills/platform-and-adapters/SKILL.md](../../.claude/skills/platform-and-adapters/SKILL.md)** — where backend code goes (`01-c-core` vs `02-*` adapters vs `platform`)
