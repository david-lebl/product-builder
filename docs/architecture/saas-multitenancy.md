# SaaS Architecture, Multi-Tenancy & `CallContext`

> **Status:** Proposed (2026-12-05) — architectural analysis and phased timeline for evolving the platform into a multi-tenant SaaS.

This document analyses what is required to run Product Builder as a multi-tenant SaaS for print shops, and how one shared call context can carry tenant isolation, RBAC permissions and database audit trails.

---

## 1. Tenancy Models

Two deployment topologies are viable on top of the current modular monolith:

| Dimension | Model A: Single-tenant per shop | Model B: Shared multi-tenant SaaS |
|---|---|---|
| **Runtime** | 1 container + 1 PostgreSQL DB (or schema) per print shop | 1 shared deployment + 1 shared PostgreSQL cluster |
| **Schema / code changes** | Zero changes to existing `02-o-db` schemas or queries | `tenant_id` + PostgreSQL RLS across all context schemas + `tenants` context |
| **Custom domains & isolation** | Trivial per-shop reverse proxy & physical DB isolation | Host → `TenantId` resolution + dynamic TLS/CORS + RLS |
| **Best fit** | First ~5–30 print shops (fastest path to live customers) | Self-serve signups and 50–1,000+ print shops |

The two models are not mutually exclusive: launching on **Model A** validates staging, security, PDF output, and payments immediately, while introducing `CallContext` and migrating to **Model B** when self-serve scale justifies it.

---

## 2. Carrying the context: an explicit `CallContext`

Facade methods repeat `token: SessionToken`, and ordering and customers each have their own actor type (`OrderActor`, `CustomerActor`). A single `CallContext` in `modules/shared` covers tenant scoping, RBAC and audit attribution:

```ts
export type Actor =
  | { readonly _tag: 'Anonymous' }
  | { readonly _tag: 'Guest'; readonly sessionId: string }
  | { readonly _tag: 'Customer'; readonly id: string; readonly displayName: string }
  | { readonly _tag: 'Staff'; readonly id: string; readonly displayName: string; readonly role: string }
  | { readonly _tag: 'System'; readonly component: string } // e.g. 'seeder', 'payment-webhook', 'pdf-worker'

export type CallContext = {
  readonly tenantId: TenantId
  readonly actor: Actor
  readonly requestId?: string | undefined
}
```

Facades and services take it as their first parameter (`accept(ctx, orderId)`). A missing context is then a compile error, and it works the same in the browser demo; Node's `AsyncLocalStorage` does not exist there, so it is only an option for server-side observability (request ids in logs, traces).

### Key benefits

1. **Reliable audit trails**: services take the actor from `ctx`, so a user action cannot be attributed to `System` by omission. Background workers and webhooks build their own context.
2. **Centralized RBAC & ownership**: the HTTP edge resolves `Host` → `TenantId` and the optional `Authorization: Bearer` → `Actor` once. Facade methods drop the `token` parameter and use small helpers (`requireRole(ctx, 'Manager')`, `requireCustomerOwner(ctx, order.customerId)`) that apply equally to blob downloads and draft deletions.
3. **Static demo compatibility**: the in-memory demo supplies a default tenant where it creates the facades; UI libraries remain untouched.

### Guardrails

- **Keep domain aggregates pure**: entity operations take `actor` as a plain value; only the service layer sees the whole context.
- **Make `System` permissions explicit**: permission checks state whether `System` is permitted (e.g. payment confirmation allows a Manager or `System`; manual intake actions do not).
- **Async boundaries carry the context**: anything that outlives a request (`EventBus` events, PDF render jobs, scheduled tasks) stores `tenantId` and the originating actor in its payload.
- **Keep business inputs explicit**: `Language`, `Currency` and service dependencies do not belong in `CallContext`.

### Cross-context transactions

Each repository method in `02-o-db` opens its own `db.tx(...)`, so multi-context workflows in the storefront facade (placing an order, redeeming a promo code, attaching artwork) commit in separate transactions. A unit-of-work port implemented by `platform/db` would let a facade wrap them in one transaction without exposing SQL to `01-c-core`.

---

## 3. PostgreSQL Isolation & DB-Level Audit

Because every SQL call in the server already funnels through `Database.run` / `Database.tx` / `Database.attempt` (`platform/db/src/database.ts`):

1. **Session-local variables per transaction**:
   - `SET LOCAL app.tenant_id = $tenantId` — enforced by PostgreSQL **Row-Level Security (RLS)** on every tenant-owned table so a missing `WHERE tenant_id = ...` clause cannot leak cross-tenant data.
   - `SET LOCAL app.actor = $actor` — available to PostgreSQL audit triggers or `created_by` / `updated_by` columns automatically.
   - *(Note: `SET LOCAL` requires a transaction; `Database.run` should wrap read queries in a lightweight read-only transaction when RLS is active.)*
2. **Schema updates across all `02-o-db` contexts** (`identity`, `customers`, `catalog`, `pricing`, `ordering`, `artwork`, `design`, `notifications`):
   - Add `tenant_id` column + RLS policy to every table.
   - Scope unique constraints to `(tenant_id, ...)`: e.g. `(tenant_id, email)`, `(tenant_id, order_number)`, `(tenant_id, promo_code)`.
   - Make `postgresIdSequence` per-tenant for human-facing order numbers (`ORD-YYYY-NNNN`) so shops don't observe gaps from other tenants.

---

## 4. Application & Infrastructure Requirements for SaaS

### New `tenants` bounded context (runs outside `CallContext`)
- `Tenant`: `TenantId`, slug, custom domains, lifecycle status (`Trial`, `Active`, `Suspended`), plan/entitlements, white-label branding (shop name, logo, theme tokens, default currency & enabled languages, legal/invoice identity).
- **Provisioning**: Create tenant → seed starter catalog/rules/pricelists (generalizing `seedCatalogAndPricingIfEmpty` per tenant) → create initial `Admin` staff account.
- **Storefront branding endpoint**: `/api/v1/storefront/tenant` so one SPA bundle renders each print shop's branding.

### Tenant-scoping existing singletons (`apps/server/prod/src/postgres-runtime.ts`)
- **Sessions & Auth**: Bind `Session` to `TenantId` so tokens from Shop A are rejected on Shop B; distinguish tenant staff from platform operators.
- **Blob storage**: Prefix keys with `<tenantId>/<key>` in `BlobStorage` and use an object store (the GCS adapter exists; S3 / Cloudflare R2 would be new) instead of local files.
- **`EventBus`**: Tag domain events with `TenantId` so subscribers never cross-fire between tenants.
- **`Manufacturing`**: Move from in-memory singleton (`createMemoryManufacturingService`) to PostgreSQL persistence (or tenant-keyed storage).
- **ARES company registry cache**: Safe to remain global (public Czech registry data).
- **Dynamic CORS & custom domains**: The API server currently supports a single `corsOrigin` or `*`. Support multi-tenant custom domains via reverse-proxy same-origin routing (e.g. Caddy on-demand TLS) and/or a dynamic per-tenant CORS allow-list (needed for embedded `MPCalculator` widgets).

### Production & SaaS operational layers
- **Security hardening**: Argon2/bcrypt password hashing (replacing salted SHA-256), ownership/role checks on blob downloads and draft deletion, per-tenant rate limiting, typed transport errors in `ui/http-client`.
- **Per-tenant transactional email**: `modules/notifications` + `MailClient` (SMTP) already deliver order and OTP emails; for SaaS, add per-tenant sender/reply-to settings, branded templates, and `tenant_id` on the notification outbox.
- **Payments (two flows)**:
  1. *Shop → Customer*: per-tenant payment provider credentials (Stripe Connect / GoPay / Comgate / bank transfer) + webhooks.
  2. *Platform → Shop*: subscription billing + plan quotas (orders, storage, Design Studio / PDF add-ons).
- **Durable async jobs**: Postgres-backed job queue (`SELECT ... FOR UPDATE SKIP LOCKED`) for print-ready PDF/X-4 rendering, carrying `TenantId`.

---

## 5. Phased Implementation Timeline

1. **Stage 1 — Cloud Staging & Hardening (Single-Tenant)**
   - Docker images, reverse proxy and a staging stack on PostgreSQL (done, see [staging-deployment.md](../../deploy/staging/staging-deployment.md)).
   - Argon2/bcrypt password hashing, blob/draft authorization, and typed HTTP transport errors.
2. **Stage 2 — `CallContext` & Cross-Context Transactions**
   - Unify `OrderActor` + `CustomerActor` into shared `Actor` and introduce `CallContext`.
   - Replace the per-method `SessionToken` parameter in `BackofficeFacade` / `StorefrontFacade`; add structured logging from `CallContext`.
   - Add a unit-of-work port over `Database.tx` for cross-context atomicity.
3. **Stage 3 — Shared Multi-Tenancy & SaaS Control Plane**
   - Add `tenants` bounded context, `Host` → `TenantId` resolution, per-tenant provisioning/seeding, and white-label branding endpoint.
   - Add `tenant_id` + PostgreSQL RLS (`SET LOCAL app.tenant_id` / `app.actor`) across all `02-o-db` schemas, tenant-prefixed blobs, and tenant-scoped `EventBus` & `Manufacturing`.
   - Add subscription billing, plan quotas, and per-tenant payment/courier integrations.
