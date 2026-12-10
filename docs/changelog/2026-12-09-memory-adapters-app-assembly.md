# 2026-12-09 — Per-Context `02-o-memory` Adapters, `demo-data` & One `AppAssembly`

**PR:** refactor/memory-adapters-app-assembly (stacked on refactor/restructure-module-layout)
**Author:** Claude (agent)
**Type:** refactoring

## Summary

PR 5 of the [module layout restructure](../analysis/module-layout-restructure.md) (§3 problems 6 & 7, §5, §8).
`apps/runtime/showcase` used to mix in-memory repositories, demo fixtures and a hand-written composition root,
and `PostgresRuntime.services` duplicated that composition root. Now:

- every context's in-memory adapter is its own cross-compiled module, `modules/<ctx>/02-o-memory`;
- demo fixtures live in `apps/runtime/demo-data`;
- `AppAssembly.assemble(adapters: ContextAdapters, …)` in `apps/runtime/wiring` is the ONE service graph. Both the
  showcase (`MemoryAdapters`) and `PostgresRuntime` (`PostgresAdapters`) delegate to it.

## Changes Made

- **New modules** `modules/{catalog,pricing,customers,identity,artwork,ordering,manufacturing,design,notifications}/02-o-memory`
  (JVM + JS, `mpbuilder.<ctx>.memory`, Mill trait `ContextMemoryModule`). Each depends only on its own core and
  takes seed data as plain parameters: `CatalogMemory`, `PricingMemory`, `CustomerMemory`, `IdentityMemory`
  (+ `InMemoryOtpInbox`, `SequentialTokenGenerator`, named credential/OTP/session repositories), `ArtworkMemory`,
  `OrderingMemory`, `ManufacturingMemory` (was `wiring`'s `InMemoryManufacturing`), `DesignMemory`,
  `NotificationsMemory`.
- **New module** `apps/runtime/demo-data` (`mpbuilder.<ctx>.demo`): `SampleCustomers`, `SampleCompanyRegistry`,
  `SampleIdentity` (+ `registerDemoCredentials`, shared by the showcase and `DemoSeeder`), `SampleManufacturing`,
  `SampleDeliveryCatalog`, `SampleSeedOrders`, `SampleArtworks` (`submissions`, `seedFiles`).
- **`apps/runtime/seed`**: + `mpbuilder.manufacturing.sample.SampleSpeedPolicies` (was
  `InMemoryManufacturing.defaultSpeedPolicies`; production uses it too).
- **`apps/runtime/wiring`**: + `mpbuilder.wiring.{ContextAdapters, AppAssembly, AppServices}`. `AppAssembly` wires the
  `EventBus`, OTP delivery (`NotificationOtpDelivery`), the `CustomerNotificationHandler` registration, the
  manufacturing → pricing capacity bridge (`ManufacturingCapacityBridge`, with `busyPeriods`), `StorefrontFacade.make`
  and `BackofficeFacade.make`. These are now called from exactly one place.
- **`apps/runtime/showcase`**: `MemoryAdapters` + `SampleShowcaseRuntime.make` (same signature and defaults, same
  `ShowcaseRuntime` fields). `ShowcaseFacade` and `DomainBridges` moved to test sources. The duplicate
  `DomainBridges.toDynamicPricingContext` was deleted.
- **`apps/server/prod`**: + `PostgresAdapters`. `PostgresRuntime.services` = `AppAssembly` over it, with background
  notification dispatch. `PostgresServices(db, app: AppServices)` exports the service fields. `IdentityWiring.postgres`
  takes the OTP delivery from the assembly. The module still has no dependency on `showcase` or `demo-data`. It now
  depends on `manufacturing/02-o-memory`, because manufacturing is in-memory in every runtime.
- **Cores**: `OrderingServices` (from `ordering/02-o-db`) and `DesignServices` (was `DesignDb.Services`) moved into
  their cores, so both adapter families return the same type. `ShopCapacityPort.fetching` in the pricing core
  replaces the duplicated `LiveShopCapacityPort` / `FetchShopCapacityPort`.
- **Build**: `ContextDbModule(core, memory)` replaces the `includeSampleInTests` flag. Each contract spec depends on
  its own `02-o-memory`, plus `contractFixtures` where it round-trips fixtures. `modules.json.jvm.test` depends on
  `seed` instead of the whole showcase.
- **Contract specs** for identity and notifications now use the shared in-memory repositories instead of private
  copies.
- Deleted dead helpers: `StaticShopCapacityPort`, `PricingSampleWiring.makeLiveCapacityPort` / `defaultPricelists`,
  `setActive`, `upsert`, `updateCatalog` / `updateRuleset`, `InMemoryArtworkRepository.listAll`.

## Decisions & Rationale

- **Runtime differences are parameters of `assemble`**, not separate code paths: `notificationDispatch`
  (`Inline` in memory, `Background` in Postgres), `busyPeriods`, `pdfRenderer`, `storagePolicy` and
  `companyRegistry`. Each adapter family keeps its own `IdSequence` (in-memory vs. `PostgresIdSequence`), token
  generator (sequential vs. `SecureRandom`) and seeding (`seedSampleOrders`, OTP inbox recording).
- **Contract specs on fixtures**: the catalog and pricing specs round-trip the real bootstrap documents
  (`apps.runtime.seed`). The customers, ordering and artwork specs round-trip `apps.runtime.demo-data`. These two
  modules hold only pure fixtures and depend only on context cores, so the specs stay single-context. Copying
  ~1,000 lines of fixtures into test sources would be worse. Only `02-o-db` test classpaths see them, never main
  code.
- **`MemoryAdapters` lives in `showcase`, not `wiring`**, so `apps.server.prod` (which depends on `wiring`) never
  links demo fixtures.
- Fixture vals that carry `private[ctx]` aggregates (`SampleCustomers.all`, `SampleSeedOrders.initialOrders`,
  `SampleArtworks.submissions`) are now public, so `MemoryAdapters` can hand them to the memory constructors.

## Breaking Changes

- Packages `mpbuilder.<ctx>.sample` (in-memory adapters & demo fixtures) → `mpbuilder.<ctx>.memory` /
  `mpbuilder.<ctx>.demo`. `mpbuilder.manufacturing.inmemory` → `mpbuilder.manufacturing.memory`. The `seed`
  packages (`mpbuilder.{catalog,pricing,manufacturing}.sample`) are unchanged.
- `*SampleWiring` objects → `<Ctx>Memory`. They no longer default to fixtures.
- `DesignDb.Services` → `mpbuilder.design.DesignServices`. `mpbuilder.ordering.db.OrderingServices` →
  `mpbuilder.ordering.OrderingServices`.
- `InMemoryOtpInbox` is no longer an `OtpDeliveryPort`. Use `inbox.recording(delegate)`.
- `PostgresRuntime.services` returns `PostgresServices < Async` (was `< Sync`).

## Follow-up Items

- [ ] PR 6: `verifyDeps` CI check (e.g. `apps.server.prod` must not see `showcase` / `demo-data`).
- [ ] Give manufacturing its own `02-o-db`. `PostgresAdapters.manufacturing` is then the only line to change.
