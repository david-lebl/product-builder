//! `PostgresIdSequence` (Scala `PostgresIdSequence.scala`).

use async_trait::async_trait;
use mp_shared::IdSequence;

use crate::database::Database;

/// [`IdSequence`] backed by the `platform.id_sequence` PostgreSQL sequence (restart-safe IDs, starting at 10000).
#[derive(Debug, Clone)]
pub struct PostgresIdSequence {
    db: Database,
}

impl PostgresIdSequence {
    pub fn new(db: Database) -> Self {
        Self { db }
    }
}

#[async_trait]
impl IdSequence for PostgresIdSequence {
    async fn next(&self) -> i64 {
        self.db
            .run(async |c| {
                sqlx::query_scalar::<_, i64>("SELECT nextval('platform.id_sequence')")
                    .fetch_one(c)
                    .await
            })
            .await
    }
}
