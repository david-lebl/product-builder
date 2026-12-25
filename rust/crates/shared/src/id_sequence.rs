//! Monotonic ID sequence port (Scala `IdSequence` in `BlobStorage.scala`).

use std::sync::atomic::{AtomicI64, Ordering};

use async_trait::async_trait;

/// Source of unique, monotonically increasing numbers for human-friendly IDs (`ord-N`, `ORD-YYYY-NNNN`).
/// In-memory for the demo; backed by a PostgreSQL `SEQUENCE` in persistent mode (`mp-platform-db`).
#[async_trait]
pub trait IdSequence: Send + Sync {
    async fn next(&self) -> i64;
}

/// Scala `IdSequence.inMemory(start)`: the first `next()` returns `start + 1`.
#[derive(Debug)]
pub struct InMemoryIdSequence {
    counter: AtomicI64,
}

impl InMemoryIdSequence {
    pub fn new(start: i64) -> Self {
        Self {
            counter: AtomicI64::new(start),
        }
    }
}

impl Default for InMemoryIdSequence {
    fn default() -> Self {
        Self::new(0)
    }
}

#[async_trait]
impl IdSequence for InMemoryIdSequence {
    async fn next(&self) -> i64 {
        self.counter.fetch_add(1, Ordering::SeqCst) + 1
    }
}
