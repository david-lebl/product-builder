# Documentation

Entry point to the PrintCraft Studio / Product Builder documentation.

## Sections

| Section | Purpose |
|---|---|
| **[features/](features/README.md)** | Business & feature specifications — *what* the platform does for customers and print-shop staff |
| **[architecture/](architecture/README.md)** | Cross-cutting technical architecture — module layout, persistence, HTTP API, UI design system, multi-tenancy |
| **[guides/](guides/README.md)** | Practical developer how-tos & engineering style rules |

High-churn developer memory (troubleshooting, tactical backlog, session changelogs, archived plans) lives in **[.dev/](../.dev/README.md)** to keep `docs/` focused on evergreen system truth.

## Component & Root Documentation

Component-specific technical capabilities and boundaries live next to their code:

- **[modules/design/README.md](../modules/design/README.md)** — Design Studio visual editor, print document model, die-cut stickers & manufacturing PDF pipeline
- **[modules/artwork/README.md](../modules/artwork/README.md)** — Artwork assets, preflight, `ArtworkStoragePolicy` & staged streaming uploads
- **[modules/notifications/README.md](../modules/notifications/README.md)** — Channel-agnostic notification outbox, templates, event ACL & mail delivery
- **[deploy/staging/staging-deployment.md](../deploy/staging/staging-deployment.md)** — Staging deployment (Docker Compose, Caddy, Cloudflare Tunnel & Access)

Top-level project docs:

- **[README.md](../README.md)** — Project overview, live demo, screenshots & quickstart
- **[HOW_TO_RUN.md](../HOW_TO_RUN.md)** — Running locally (`scripts/dev.scala`, manual `./mill` commands, env vars, demo logins)
- **[PLAN.md](../PLAN.md)** — Forward-looking roadmap & future ideas
- **[alternatives/](../alternatives/README.md)** — Same platform on full alternative stacks (`zio` = ZIO + Laminar, `cats` = cats-effect + Laminar), benchmarks & library findings
- **[AGENTS.md](../AGENTS.md)** (`CLAUDE.md`) — Build commands, conventions & key paths for contributors and AI assistants
