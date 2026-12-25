//! Background delivery (Scala `NotificationDispatcher.loop`).

use std::future::Future;
use std::panic::AssertUnwindSafe;
use std::sync::Arc;
use std::time::Duration;

use futures::FutureExt;

use crate::ports::NotificationService;

/// Background delivery: attempts due notifications every `interval`. A failed (panicking) round is logged and the
/// next one runs as usual (each notification's own retry schedule lives in the outbox).
///
/// The Scala server forks `NotificationDispatcher.loop(rt.notifications, 2.seconds)` next to the HTTP server; here:
///
/// ```ignore
/// let shutdown = tokio_util::sync::CancellationToken::new();
/// let worker = mp_shared::time::spawn(NotificationDispatcher::run_until(
///     notifications.clone(),
///     NotificationDispatcher::SERVER_INTERVAL,
///     shutdown.clone().cancelled_owned(),
/// ));
/// // … on shutdown:
/// shutdown.cancel();
/// worker.await.ok();
/// ```
pub struct NotificationDispatcher;

impl NotificationDispatcher {
    /// The interval the Scala `AppServer.run` uses.
    pub const SERVER_INTERVAL: Duration = Duration::from_secs(2);

    /// Runs forever (Scala `loop`): never completes; stop it by dropping the future / aborting its task (a round
    /// interrupted mid-way may leave its current notification `Pending`, to be retried — like a ZIO interruption).
    pub async fn run(service: Arc<dyn NotificationService>, interval: Duration) {
        Self::run_until(service, interval, std::future::pending()).await
    }

    /// Like [`run`](Self::run), but returns once `shutdown` completes: a round in progress is finished first,
    /// a pending sleep is cut short.
    pub async fn run_until(
        service: Arc<dyn NotificationService>,
        interval: Duration,
        shutdown: impl Future<Output = ()>,
    ) {
        let mut shutdown = std::pin::pin!(shutdown);
        loop {
            match AssertUnwindSafe(service.dispatch_due())
                .catch_unwind()
                .await
            {
                Err(panic) => tracing::error!(
                    "Customer notification dispatch failed: {}",
                    super::panic_message(&panic)
                ),
                Ok(r) if r.retrying + r.failed > 0 => tracing::warn!(
                    "Customer notifications: sent={} retrying={} failed={}",
                    r.sent,
                    r.retrying,
                    r.failed
                ),
                Ok(_) => {}
            }
            tokio::select! {
                biased;
                _ = &mut shutdown => return,
                _ = tokio::time::sleep(interval) => {}
            }
        }
    }
}
