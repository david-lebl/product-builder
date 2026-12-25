//! `mp-wiring` — Rust port of `apps/runtime/wiring` (the ONE service graph: [`AppAssembly`], [`ContextAdapters`],
//! the cross-context ACL adapters), the in-memory runtime of `apps/runtime/showcase` ([`MemoryAdapters`],
//! [`SampleShowcaseRuntime`]), the PostgreSQL runtime of `apps/server/prod` ([`PostgresAdapters`],
//! [`PostgresRuntime`]), the dev seeding of `apps/server/dev` ([`DemoSeeder`], `*DevSeeder`) and the server
//! runtime value + background loops of `apps/server/core` ([`AppRuntime`], [`Housekeeping`], [`BackgroundTasks`]).
//!
//! A library: the server binary (`mp-server`) loads its configuration, builds one of these runtimes and serves it.

mod acl;
mod adapters;
mod assembly;
mod dev;
mod facades;
mod memory;
mod postgres;
mod runtime;

pub use acl::{CustomerServiceLookupAdapter, ManufacturingCapacityBridge, NotificationOtpDelivery};
pub use adapters::ContextAdapters;
pub use assembly::{AppAssembly, AppServices, AssemblyParams};
pub use dev::DevRuntime;
pub use dev::{ArtworkDevSeeder, CustomerDevSeeder, DemoSeeder, OrderingDevSeeder};
pub use memory::{
    MemoryAdapters, PdfRendererFactory, SampleShowcaseRuntime, ShowcaseOptions, ShowcaseRuntime,
};
pub use mp_notifications_events::DispatchMode;
pub use postgres::{PostgresAdapters, PostgresParams, PostgresRuntime, PostgresServices};
pub use runtime::{
    AppRuntime, BackgroundIntervals, BackgroundTasks, Housekeeping, HousekeepingRun, Readiness,
    always_ready,
};
