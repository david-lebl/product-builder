//! `mp-server` — Rust port of `apps/server/{core,dev,prod}`: the HTTP server assembly ([`http`]: both BFF routers,
//! system routes, CORS, body limit, rate limiters), the configuration read from the environment ([`config`]: the
//! Scala `ConfigReaders`, `ProdConfig`, `MemoryConfig`, `DevPostgresConfig`), the runtimes built from it and the
//! server lifecycle ([`app`]), and the `mp-server` binary's command line ([`cli`]: `prod`, `dev-memory`,
//! `dev-postgres`).

pub mod app;
pub mod cli;
pub mod config;
pub mod http;

pub use app::{AppServer, RunningServer};
pub use config::{
    BlobConfig, BlobStorageMode, CompanyRegistryMode, ConfigReaders, DevConfigReaders, DevMailMode,
    DevPostgresConfig, MailConfig, MemoryConfig, ProdConfig, ProdMailMode,
};
pub use http::{HttpConfig, Throttles};
