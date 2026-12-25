//! Scala `ProductionPdfDispatcher.loop`: background worker draining queued manufacturing PDF jobs outside the
//! checkout request path.

use std::convert::Infallible;
use std::panic::AssertUnwindSafe;
use std::sync::Arc;
use std::time::Duration;

use futures::FutureExt;
use mp_shared::time;

use super::production_service::panic_message;
use crate::api::{DEFAULT_PROCESS_LIMIT, DesignProductionService};

/// Recovers stale `Generating` rows left behind by an unclean shutdown once, then polls and renders queued jobs
/// every `interval`. Individual job failures are persisted as `Failed(reason)`; panics are logged and never end the
/// loop.
///
/// ```ignore
/// tokio::spawn(ProductionPdfDispatcher::new(services.production.clone()).run());
/// ```
#[derive(Clone)]
pub struct ProductionPdfDispatcher {
    service: Arc<dyn DesignProductionService>,
    interval: Duration,
    stale_after: Duration,
}

impl ProductionPdfDispatcher {
    /// Scala defaults: poll every 2 s, requeue jobs `Generating` for more than 10 minutes.
    pub fn new(service: Arc<dyn DesignProductionService>) -> Self {
        ProductionPdfDispatcher {
            service,
            interval: Duration::from_secs(2),
            stale_after: Duration::from_secs(600),
        }
    }

    pub fn with_interval(self, interval: Duration) -> Self {
        ProductionPdfDispatcher { interval, ..self }
    }

    pub fn with_stale_after(self, stale_after: Duration) -> Self {
        ProductionPdfDispatcher {
            stale_after,
            ..self
        }
    }

    /// Startup crash recovery (Scala `recoverOnce`); returns the number of requeued jobs (0 after a panic).
    pub async fn recover_once(&self) -> i32 {
        let older_than = time::now()
            - chrono::Duration::from_std(self.stale_after).unwrap_or(chrono::Duration::zero());
        match AssertUnwindSafe(self.service.recover_stale_generating(older_than))
            .catch_unwind()
            .await
        {
            Ok(n) => {
                if n > 0 {
                    tracing::warn!(
                        "Production PDF worker: requeued {n} stale Generating job(s) after startup"
                    );
                }
                n
            }
            Err(panic) => {
                tracing::error!(
                    "Production PDF worker: stale job recovery failed: {}",
                    panic_message(&*panic)
                );
                0
            }
        }
    }

    /// One drain cycle (Scala `cycle`).
    pub async fn cycle(&self) {
        match AssertUnwindSafe(self.service.process_queued(DEFAULT_PROCESS_LIMIT))
            .catch_unwind()
            .await
        {
            Ok(r) if r.failed > 0 => tracing::warn!(
                "Production PDF worker: processed={} ready={} failed={}",
                r.processed,
                r.ready,
                r.failed
            ),
            Ok(r) if r.ready > 0 => tracing::info!(
                "Production PDF worker: generated {} manufacturing PDF output(s)",
                r.ready
            ),
            Ok(_) => {}
            Err(panic) => tracing::error!(
                "Production PDF worker cycle failed: {}",
                panic_message(&*panic)
            ),
        }
    }

    /// Runs forever (`tokio::spawn` it; abort the task to stop).
    pub async fn run(self) -> Infallible {
        self.recover_once().await;
        loop {
            self.cycle().await;
            time::sleep(self.interval).await;
        }
    }
}
