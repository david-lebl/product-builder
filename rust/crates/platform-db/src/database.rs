//! `Database` (Scala `Database.scala`): a pooled PostgreSQL handle with `run` / `tx` / `attempt` blocks.

use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

use sqlx::postgres::{PgPool, PgPoolOptions};
use sqlx::{PgConnection, Postgres, Transaction};

use crate::config::{DbConfig, DbError};
use crate::migrations::{self, MigrationSet};

/// Thin, infallible-by-contract wrapper around a sqlx [`PgPool`] (cheap to clone, shares the pool).
///
/// Repository ports in the domain cores are infallible (persistence is not a business failure), so unexpected SQL
/// errors in [`Database::run`] / [`Database::tx`] **panic** (the Scala `orDie` defect); adapters that need to
/// translate expected errors (unique violations) use [`Database::attempt`].
///
/// Blocks are async closures receiving the connection, e.g.
/// ```ignore
/// let n: i64 = db.run(async |c| sqlx::query_scalar("SELECT count(*) FROM t").fetch_one(c).await).await;
/// db.tx(async |c| {
///     sqlx::query("DELETE FROM t WHERE id = $1").bind(id).execute(&mut *c).await?;
///     sqlx::query("INSERT INTO t (id) VALUES ($1)").bind(id).execute(&mut *c).await?;
///     Ok(())
/// }).await;
/// ```
#[derive(Clone)]
pub struct Database {
    pool: PgPool,
    blocks: Arc<AtomicU64>,
}

impl std::fmt::Debug for Database {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Database")
            .field("pool", &self.pool)
            .finish()
    }
}

impl Database {
    /// Opens a connection pool, then runs the platform migration set followed by every set in `sets` (Scala
    /// `Database.make`). Close it with [`Database::close`] (or just drop it).
    pub async fn connect(config: &DbConfig, sets: &[MigrationSet]) -> Result<Database, DbError> {
        let options = config.connect_options()?;
        let pool = PgPoolOptions::new()
            .max_connections(config.max_pool_size.max(1))
            .acquire_timeout(Duration::from_secs(30))
            .connect_with(options)
            .await
            .map_err(|e| {
                DbError::Unexpected(format!("cannot connect to {}: {e}", config.safe_url()))
            })?;
        tracing::info!("Opened connection pool to {}", config.safe_url());
        let db = Database::from_pool(pool);
        let mut all = vec![migrations::platform()];
        all.extend(sets.iter().cloned());
        migrations::run(&db, &all).await?;
        Ok(db)
    }

    /// Wraps an existing pool (no migrations are run).
    pub fn from_pool(pool: PgPool) -> Database {
        Database {
            pool,
            blocks: Arc::new(AtomicU64::new(0)),
        }
    }

    /// The underlying pool, for statements issued directly (`sqlx::query(…).fetch_all(db.pool())`).
    /// Each call counts as one block in [`Database::block_count`].
    pub fn pool(&self) -> &PgPool {
        self.count();
        &self.pool
    }

    /// The pool without counting a block (platform internals: migrations).
    pub(crate) fn raw_pool(&self) -> &PgPool {
        &self.pool
    }

    /// Number of [`run`](Self::run) / [`tx`](Self::tx) / [`attempt`](Self::attempt) / [`begin`](Self::begin) /
    /// [`pool`](Self::pool) blocks started on this pool so far — a cheap diagnostic (≈ database round trips) used by
    /// performance tests to guard query budgets.
    pub fn block_count(&self) -> u64 {
        self.blocks.load(Ordering::SeqCst)
    }

    fn count(&self) {
        self.blocks.fetch_add(1, Ordering::SeqCst);
    }

    /// Runs statements on one pooled connection (auto-commit). Panics on an SQL error.
    pub async fn run<A>(
        &self,
        f: impl AsyncFnOnce(&mut PgConnection) -> Result<A, sqlx::Error>,
    ) -> A {
        self.count();
        let mut conn = self
            .pool
            .acquire()
            .await
            .unwrap_or_else(|e| defect("acquire connection", &e));
        f(&mut conn).await.unwrap_or_else(|e| defect("run", &e))
    }

    /// Runs statements inside one transaction (commit on success, rollback on failure). Panics on an SQL error.
    pub async fn tx<A>(
        &self,
        f: impl AsyncFnOnce(&mut PgConnection) -> Result<A, sqlx::Error>,
    ) -> A {
        self.count();
        self.transact(f).await.unwrap_or_else(|e| defect("tx", &e))
    }

    /// Like [`tx`](Self::tx), but surfaces SQL failures as typed [`DbError`]s (the transaction is rolled back).
    pub async fn attempt<A>(
        &self,
        f: impl AsyncFnOnce(&mut PgConnection) -> Result<A, sqlx::Error>,
    ) -> Result<A, DbError> {
        self.count();
        self.transact(f).await.map_err(|e| DbError::from_sqlx(&e))
    }

    /// Starts a transaction to drive by hand (`execute(&mut *tx)`, then `tx.commit().await`); dropping it without
    /// committing rolls back. Panics when no transaction can be started.
    pub async fn begin(&self) -> Transaction<'static, Postgres> {
        self.count();
        self.pool
            .begin()
            .await
            .unwrap_or_else(|e| defect("begin", &e))
    }

    /// Closes the pool (waits for checked-out connections to be returned).
    pub async fn close(&self) {
        self.pool.close().await;
    }

    async fn transact<A>(
        &self,
        f: impl AsyncFnOnce(&mut PgConnection) -> Result<A, sqlx::Error>,
    ) -> Result<A, sqlx::Error> {
        let mut tx = self.pool.begin().await?;
        match f(&mut tx).await {
            Ok(a) => {
                tx.commit().await?;
                Ok(a)
            }
            Err(e) => {
                let _ = tx.rollback().await;
                Err(e)
            }
        }
    }
}

/// An unexpected SQL failure in an infallible repository call: a defect.
fn defect(what: &str, e: &sqlx::Error) -> ! {
    panic!("Unexpected database error in {what}: {e}")
}
