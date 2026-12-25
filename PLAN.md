# Product Builder — Roadmap & Future Ideas

> Forward-looking priorities and backlog. For what the system does today, see [docs/features/](docs/features/README.md); for how it is built, see [docs/architecture/](docs/architecture/README.md).

## Vision

One platform for a print shop: customers configure, price and order print products (with artwork upload and automated preflight, or the built-in Design Studio), and staff take orders through intake and production while managing catalog, pricing, customers and store settings. The platform runs both as a **zero-backend static demo** and as a **client-server deployment on PostgreSQL**, from the same code.

## Before Production (Hardening)

- **Password hashing**: upgrade to Argon2 / bcrypt.
- **Blob & draft authorization**: enforce ownership and role checks on blob downloads and draft-artwork deletion.
- **Direct-to-object-storage uploads**: `DirectUploads` adapter (GCS create-only signed URLs) so large print files bypass the API server (currently streamed in 8 MiB parts through the API).
- **Artwork storage quotas & retention sweeper**: blob ledger, per-shopper quotas, and automated retention cleanup (see [modules/artwork/README.md](modules/artwork/README.md)).
- **Typed HTTP transport errors**: surface structured transport failures cleanly in `ui/http-client`.
- **Manufacturing persistence**: persist shop-floor manufacturing state in PostgreSQL (currently in-memory).

## Future Ideas & Medium-Term Roadmap

### Platform & Architecture
- **UI Component Catalog (`ui/kit` + `/kit/`)**: domain-free Laminar + ZIO component library with `using AppI18n[?]`, data-driven `FieldIssue`, parsing `Rule`/`Field`/`Form`, fluent builders, and an interactive `/kit/` catalog app, rolled out across Waves 1–4 while retiring `FocusKeeper` (see [docs/architecture/ui-component-catalog.md](docs/architecture/ui-component-catalog.md)).
- **`Env[CallContext]` & ambient transactions**: unified `Actor` / `TenantId` context for RBAC, DB audit columns, tracing, and cross-context transactions (see [docs/architecture/saas-multitenancy.md](docs/architecture/saas-multitenancy.md)).
- **SaaS multi-tenancy**: `tenants` bounded context, PostgreSQL Row-Level Security (RLS), white-labeling, and billing.
- **Codec / bundle footprint**: further trim Scala.js bundle size (e.g., splitting or streamlining JSON codecs).

### Product & Print-Shop Features
- **Storefront AI assistant** (next up): a chat on the catalog & builder pages that turns "I want shiny business cards" into a validated, priced configurator draft for signed-in customers. **Phase 1** is a UI-only scripted demo in `apps.web.demo`. Phase 2 adds the backend, Claude, server-side gating and spend limits (see [docs/features/storefront-ai-assistant.md](docs/features/storefront-ai-assistant.md) §11).
- **Manufacturing UI**: shop-floor production queue and job tracking views in the backoffice.
- **Design Studio enhancements**: bundled OFL fonts & ECI ICC profiles in the container image, material & 3D sticker preview, veraPDF CI validation.
- **Order-level customer ↔ backoffice conversation thread**: unified message thread per order alongside per-line production notes.
- **External integrations**: online payment gateway (card/Apple Pay/Google Pay), courier label & tracking APIs, accounting / invoicing export.
- **Additional notification channels**: SMS & WhatsApp adapters over the existing channel-agnostic `modules/notifications` outbox.

### CI & Developer Experience
- **Formatting & linting**: make `scalafmt` blocking (after a dedicated reformat commit in `.git-blame-ignore-revs`), evaluate Scalafix (`OrganizeImports`, `RemoveUnused`) and `-Werror`.
- **CI speed & automation**: staged/parallel test jobs, incremental `out/` caching, Scala Steward / Dependabot for GitHub Actions, JUnit PR annotations, and bundle-size reporting in job summaries.
