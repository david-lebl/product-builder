# SaaS Architecture, Multi-Tenancy & Kyo `CallContext`

> **Status:** Partially Implemented (Phase 1 `AppIO` / `Env[CallContext]` & unified `Actor` and Phase 2 PostgreSQL `SET LOCAL app.actor` + `platform.audit_log` triggers implemented; Phase 3 multi-tenancy remains proposed).

This document analyses what is required to run Product Builder as a multi-tenant SaaS for print shops, and how Kyo's effect system (`Env` and `Local`) simplifies tenant isolation, RBAC permissions, and database audit trails without threading boilerplate parameters through every service.

---

## 1. Tenancy Models

Two deployment topologies are viable on top of the current modular monolith:

| Dimension | Model A: Single-tenant per shop | Model B: Shared multi-tenant SaaS |
|---|---|---|
| **Runtime** | 1 container + 1 PostgreSQL DB (or schema) per print shop | 1 shared deployment + 1 shared PostgreSQL cluster |
| **Schema / code changes** | Zero changes to existing `02-o-db` schemas or queries | `tenant_id` + PostgreSQL RLS across all 6 schemas + `tenants` context |
| **Custom domains & isolation** | Trivial per-shop reverse proxy & physical DB isolation | Host → `TenantId` resolution + dynamic TLS/CORS + RLS |
| **Best fit** | First ~5–30 print shops (fastest path to live customers) | Self-serve signups and 50–1,000+ print shops |

The two models are not mutually exclusive: launching on **Model A** validates staging, security, PDF output, and payments immediately, while introducing `Env[CallContext]` and migrating to **Model B** when self-serve scale justifies it.

---

## 2. Kyo Effect Design: `Env[CallContext]` vs `Local` vs Explicit Parameters

### Why `Env[CallContext]` belongs in the pending type

Passing `tenantId` and `actor` as explicit method parameters pollutes every facade, service, and repository signature. Today the codebase already duplicates `OrderActor` (`modules/ordering`) and `CustomerActor` (`modules/customers`) with `= *.System` defaults (making it easy to accidentally attribute a user action to `System`), and repeats `token: SessionToken` across ~60 `BackofficeFacade` methods.

A single shared `CallContext` in `modules/shared` (`CallContext.scala`) solves audit attribution today and tenant scoping when multi-tenancy is added:

```scala
// Implemented in modules/shared/src/main/scala/mpbuilder/shared/CallContext.scala
enum Actor derives CanEqual:
  case System(component: String)
  case Anonymous
  case Guest(guestId: GuestId, name: Option[NonEmptyString] = None)
  case Customer(customerId: CustomerId, name: NonEmptyString)
  case Employee(employeeId: EmployeeId, name: NonEmptyString)

final case class CallContext(actor: Actor /*, tenantId: TenantId — Phase 3 */) derives CanEqual

type App       = Async & Env[CallContext]
type AppIO[+A] = A < App
```

*(Note: BFF facade traits `StorefrontFacade` / `BackofficeFacade` keep `SessionToken` explicit because they are the client-facing contract implemented by both `*FacadeLive` and `ui/http-client`; `*FacadeLive` resolves the session and enters `Env.run(ctx)` once per request.)*

| Mechanism | Effect row | Compile-time checked? | Intended use |
|---|---|---|---|
| **Explicit parameter** | `A < Async` | Yes (noisy) | Pure aggregate methods (`Order.accept(actor, ...)`), `tenants` context itself, and async job / `EventBus` payloads |
| **`Env[CallContext]`** | `A < (Async & Env[CallContext])` | **Yes** — missing context is a compile error | Security & correctness invariants: `TenantId`, `Actor` (RBAC, ownership, DB audit) |
| **`kyo.Local[...]`** | `A < Async` (invisible) | No (runtime) | Observability & runtime mechanics: structured logging / OpenTelemetry trace metadata, ambient DB transaction (Unit-of-Work), idempotency key |

### Key benefits

1. **Unforgeable audit trails**: `OrderServiceLive` and `CustomerServiceLive` read `actor` from `Env[CallContext]` instead of accepting defaulted `OrderActor.System` / `CustomerActor.System` parameters. Background workers and webhooks explicitly run inside `Env.run(CallContext(tenantId, Actor.System("payment-webhook")))`.
2. **Centralized RBAC & ownership**: The HTTP edge resolves `Host` → `TenantId` and optional `Authorization: Bearer` → `Actor` once, then runs `Env.run(ctx)`. Facade methods drop the repetitive `token: SessionToken` parameter and use small helpers (`requireRole(StaffRole.Manager)`, `requireCustomerOwner(order.customerId)`) that apply equally to blob downloads and draft deletions.
3. **Static demo compatibility**: The GitHub Pages in-memory demo wraps facade calls with `Env.run(CallContext(TenantId.Default, currentActor))` at the UI adapter boundary — `ui/core` and `ui/backoffice` remain untouched.

### Guardrails

- **Keep domain aggregates pure**: Pure entity methods (`Order.accept`, `Customer.approve`) continue to take `actor: Actor` as a plain value parameter with no Kyo effects. Only the service layer reads `Env[CallContext]`.
- **Make `Actor.System` permissions explicit**: Permission checks should explicitly state whether `Actor.System` is permitted (e.g. `confirmPayment` allows `Staff(Manager)` or `System`; staff-only manual intake actions do not), rather than unconditionally bypassing authorization for `System`.
- **Async boundaries capture context explicitly**: Anything that outlives an HTTP request (`EventBus` events, background PDF render jobs, scheduled tasks) must store `tenantId` (and originating `actor` or `Actor.System(...)`) in its payload and re-enter `Env.run(...)`.
- **Keep business inputs explicit**: Do **not** hide `Language`, `Currency`, or service dependencies in `Env` — `Language`/`Currency` are explicit per-call business parameters, and services stay wired via plain constructors (`AppRuntime.postgresServices`).

### Ambient DB transactions via `kyo.Local`

Currently each repository method in `02-o-db` opens its own `Database.tx(...)`, so multi-context workflows in `StorefrontFacade` (e.g. placing an order + redeeming a promo code + attaching artwork + recording payment) commit in separate transactions.

Storing an optional active transaction handle in a `kyo.Local` inside `platform`'s `Database` lets facades wrap multi-context operations in a `TransactionManager.transactional { ... }` block while keeping `01-c-core` signatures completely free of `DB` / `SqlException`.

---

## 3. PostgreSQL Isolation & DB-Level Audit

Because every SQL call in the server already funnels through `Database.run` / `Database.tx` / `Database.attempt` (`platform/src/main/scala/mpbuilder/platform/db/Database.scala`):

1. **Session-local variables per transaction**:
   - `SET LOCAL app.tenant_id = $tenantId` — enforced by PostgreSQL **Row-Level Security (RLS)** on every tenant-owned table so a missing `WHERE tenant_id = ...` clause cannot leak cross-tenant data.
   - `SET LOCAL app.actor = $actor` — available to PostgreSQL audit triggers or `created_by` / `updated_by` columns automatically.
   - *(Note: `SET LOCAL` requires a transaction; `Database.run` should wrap read queries in a lightweight read-only transaction when RLS is active.)*
2. **Schema updates across all `02-o-db` contexts** (`identity`, `customers`, `catalog`, `pricing`, `ordering`, `artwork`, `notifications`):
   - Add `tenant_id` column + RLS policy to every table.
   - Scope unique constraints to `(tenant_id, ...)`: e.g. `(tenant_id, email)`, `(tenant_id, order_number)`, `(tenant_id, promo_code)`.
   - Make `PostgresIdSequence` per-tenant for human-facing order numbers (`ORD-YYYY-NNNN`) so shops don't observe gaps from other tenants.

---

## 4. Application & Infrastructure Requirements for SaaS

### New `tenants` bounded context (runs outside `Env[CallContext]`)
- `Tenant`: `TenantId`, slug, custom domains, lifecycle status (`Trial`, `Active`, `Suspended`), plan/entitlements, white-label branding (shop name, logo, theme tokens, default currency & enabled languages, legal/invoice identity).
- **Provisioning**: Create tenant → seed starter catalog/rules/pricelists (generalizing `AppRuntime.seedIfEmpty` per tenant) → create initial `Admin` staff account.
- **Storefront branding endpoint**: `/api/v1/storefront/tenant` so one SPA bundle renders each print shop's branding.

### Tenant-scoping existing singletons (`apps/server/prod/AppRuntime.scala`)
- **Sessions & Auth**: Bind `Session` to `TenantId` so tokens from Shop A are rejected on Shop B; distinguish tenant staff from platform operators.
- **Blob storage**: Prefix keys with `<tenantId>/<key>` in `BlobStorage` and replace `LocalFileBlobStorage` with an S3 / Cloudflare R2 adapter.
- **`EventBus`**: Tag domain events with `TenantId` so subscribers never cross-fire between tenants.
- **`Manufacturing`**: Move from in-memory singleton (`ManufacturingMemory`) to PostgreSQL persistence (or tenant-keyed storage).
- **`AresCompanyRegistry` cache**: Safe to remain global (public Czech registry data).
- **Dynamic CORS & custom domains**: `ApiHttpServer` currently supports a single `corsOrigin` or `*`. Support multi-tenant custom domains via reverse-proxy same-origin routing (e.g. Caddy on-demand TLS) and/or a dynamic per-tenant CORS allow-list (needed for embedded `MPCalculator` widgets).

### Production & SaaS operational layers
- **Security hardening**: Argon2/bcrypt password hashing (replacing salted SHA-256), ownership/role checks on blob downloads and draft deletion, per-tenant rate limiting, typed transport errors in `ui/http-client`.
- **Per-tenant transactional email**: `modules/notifications` + `MailClient` (SMTP) already deliver order and OTP emails; for SaaS, add per-tenant sender/reply-to settings, branded templates, and `tenant_id` on the notification outbox.
- **Payments (two flows)**:
  1. *Shop → Customer*: per-tenant payment provider credentials (Stripe Connect / GoPay / Comgate / bank transfer) + webhooks.
  2. *Platform → Shop*: subscription billing + plan quotas (orders, storage, Design Studio / PDF add-ons).
- **Durable async jobs**: Postgres-backed job queue (`SELECT ... FOR UPDATE SKIP LOCKED`) for Design Studio server sync and print-ready PDF/X-4 rendering, carrying `TenantId`.

---

## 5. Phased Implementation Timeline

1. **Stage 1 — Cloud Staging & Hardening (Single-Tenant)**
   - Multi-stage `Dockerfile` + reverse-proxy static/API serving + staging environment on PostgreSQL.
   - Argon2/bcrypt password hashing, blob/draft authorization, and typed HTTP transport errors.
2. **Stage 2 — `Env[CallContext]` & Ambient Transactions**
   - Unify `OrderActor` + `CustomerActor` into shared `Actor` and introduce `CallContext(tenantId, actor, requestId)` in `Env[CallContext]`.
   - Remove per-method `SessionToken` drilling in `BackofficeFacade` / `StorefrontFacade`; add structured logging from `CallContext`.
   - Add `kyo.Local`-backed ambient transaction support in `Database` for cross-context atomicity.
3. **Stage 3 — Shared Multi-Tenancy & SaaS Control Plane**
   - Add `tenants` bounded context, `Host` → `TenantId` resolution, per-tenant provisioning/seeding, and white-label branding endpoint.
   - Add `tenant_id` + PostgreSQL RLS (`SET LOCAL app.tenant_id` / `app.actor`) across all `02-o-db` schemas, tenant-prefixed S3/R2 blobs, and tenant-scoped `EventBus` & `Manufacturing`.
   - Add subscription billing, plan quotas, and per-tenant payment/courier integrations.
