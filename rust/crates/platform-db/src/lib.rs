//! mp-platform-db — Rust port of `platform/db`: the PostgreSQL connection pool ([`Database`], [`DbConfig`],
//! [`DbError`]), the migration runner ([`MigrationSet`], [`migration_set!`], [`migrations::run`]), the
//! [`PostgresIdSequence`], SQL fragment helpers ([`Frag`], [`SqlWhere`]), column decoding helpers ([`columns`]), the
//! scale-preserving `NUMERIC` codec ([`Numeric`]) and the shared PostgreSQL test fixture ([`testing`]). See `README.md`.

pub mod columns;
mod config;
mod database;
mod id_sequence;
pub mod migrations;
mod numeric;
mod sql;
pub mod testing;

pub use config::{DbConfig, DbError};
pub use database::Database;
pub use id_sequence::PostgresIdSequence;
pub use migrations::MigrationSet;
pub use numeric::Numeric;
pub use sql::{Frag, SqlWhere};

/// Re-exported so adapters use the exact sqlx version of the platform.
pub use sqlx;
