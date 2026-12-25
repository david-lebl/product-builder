//! What the HTTP server and the background lifecycle loops need from any runtime (Scala
//! `apps/server/core` `AppRuntime`, `Housekeeping`, and the background fibers of `AppServer.run`).

use std::panic::AssertUnwindSafe;
use std::sync::Arc;
use std::time::Duration;

use futures::FutureExt;
use futures::future::BoxFuture;
use mp_artwork::ArtworkService;
use mp_backoffice::BackofficeFacade;
use mp_design::{DesignProductionService, ProductionPdfDispatcher};
use mp_identity::IdentityService;
use mp_notifications::{NotificationDispatcher, NotificationService};
use mp_shared::BlobStorage;
use mp_storefront::StorefrontFacade;
use tokio::task::JoinHandle;
use tokio_util::sync::CancellationToken;

/// Readiness probe (`/readyz`): `Err(reason)` when the runtime cannot serve (e.g. the database is down).
pub type Readiness = Arc<dyn Fn() -> BoxFuture<'static, Result<(), String>> + Send + Sync>;

/// A readiness probe that always succeeds (in-memory runtimes).
pub fn always_ready() -> Readiness {
    Arc::new(|| async { Ok(()) }.boxed())
}

/// What the HTTP server and background lifecycle loops need from any runtime (prod Postgres, dev Postgres, or
/// memory).
#[derive(Clone)]
pub struct AppRuntime {
    pub storefront: Arc<dyn StorefrontFacade>,
    pub backoffice: Arc<dyn BackofficeFacade>,
    /// Customer notification outbox; [`BackgroundTasks::spawn`] runs its dispatcher.
    pub notifications: Arc<dyn NotificationService>,
    /// Manufacturing PDF queue; [`BackgroundTasks::spawn`] runs its worker loop.
    pub production: Arc<dyn DesignProductionService>,
    pub blobs: Arc<dyn BlobStorage>,
    /// Periodic clean-ups [`BackgroundTasks::spawn`] runs.
    pub housekeeping: Vec<Housekeeping>,
    /// `memory` / `postgres` (shown by `/healthz`).
    pub storage_label: String,
    pub readiness: Readiness,
}

/// One housekeeping run: returns how many items it removed.
pub type HousekeepingRun = Arc<dyn Fn() -> BoxFuture<'static, i32> + Send + Sync>;

/// A periodic clean-up job: run once at start-up and then every `every`. A failed (panicking) run is logged and
/// retried on the next cycle.
#[derive(Clone)]
pub struct Housekeeping {
    pub name: String,
    pub every: Duration,
    pub run: HousekeepingRun,
}

impl Housekeeping {
    pub const HOURLY: Duration = Duration::from_secs(3600);

    /// Every guest visit leaves a session row: purge ended ones hourly.
    pub fn ended_sessions(identity: Arc<dyn IdentityService>) -> Housekeeping {
        Housekeeping {
            name: "ended sessions".to_string(),
            every: Self::HOURLY,
            run: Arc::new(move || {
                let identity = identity.clone();
                async move { identity.purge_ended_sessions().await }.boxed()
            }),
        }
    }

    /// Staged uploads nobody claimed before they expired (and their bytes): purge hourly.
    pub fn expired_uploads(artwork: Arc<dyn ArtworkService>) -> Housekeeping {
        Housekeeping {
            name: "expired uploads".to_string(),
            every: Self::HOURLY,
            run: Arc::new(move || {
                let artwork = artwork.clone();
                async move { artwork.purge_expired_uploads().await }.boxed()
            }),
        }
    }

    /// The clean-ups every runtime needs.
    pub fn standard(
        identity: Arc<dyn IdentityService>,
        artwork: Arc<dyn ArtworkService>,
    ) -> Vec<Housekeeping> {
        vec![
            Self::ended_sessions(identity),
            Self::expired_uploads(artwork),
        ]
    }

    /// One run, logging its outcome (a panic is logged as a failure). Returns the count, `None` when it failed.
    pub async fn run_once(&self) -> Option<i32> {
        match AssertUnwindSafe((self.run)()).catch_unwind().await {
            Ok(n) => {
                tracing::info!("Housekeeping: purged {n} {}", self.name);
                Some(n)
            }
            Err(panic) => {
                tracing::warn!(
                    "Housekeeping: purging {} failed: {}",
                    self.name,
                    panic_message(&*panic)
                );
                None
            }
        }
    }

    /// Runs the job forever (start-up first, then every `every`) — Scala `Housekeeping.loop`; returns once
    /// `shutdown` completes (a run in progress is finished first).
    pub async fn run_until(self, shutdown: impl Future<Output = ()>) {
        let mut shutdown = std::pin::pin!(shutdown);
        loop {
            self.run_once().await;
            tokio::select! {
                biased;
                _ = &mut shutdown => return,
                _ = tokio::time::sleep(self.every) => {}
            }
        }
    }
}

fn panic_message(panic: &(dyn std::any::Any + Send)) -> String {
    if let Some(s) = panic.downcast_ref::<&str>() {
        (*s).to_string()
    } else if let Some(s) = panic.downcast_ref::<String>() {
        s.clone()
    } else {
        "panic".to_string()
    }
}

/// Intervals of the background loops (Scala `AppServer.run`: notifications every 2 s, PDF worker every 1 s).
#[derive(Debug, Clone, Copy)]
pub struct BackgroundIntervals {
    pub notifications: Duration,
    pub production_pdf: Duration,
}

impl Default for BackgroundIntervals {
    fn default() -> BackgroundIntervals {
        BackgroundIntervals {
            notifications: NotificationDispatcher::SERVER_INTERVAL,
            production_pdf: Duration::from_secs(1),
        }
    }
}

/// The background loops of a server (Scala `AppServer.run`'s forked fibers): every housekeeping job, the customer
/// notification dispatcher and the manufacturing PDF worker. Spawned on the current tokio runtime (under the
/// caller's `ManualClock`, if any); [`shutdown`](Self::shutdown) stops them gracefully.
pub struct BackgroundTasks {
    token: CancellationToken,
    handles: Vec<JoinHandle<()>>,
}

impl BackgroundTasks {
    /// Spawns every loop of `rt` with the Scala intervals.
    pub fn spawn(rt: &AppRuntime) -> BackgroundTasks {
        Self::spawn_with(rt, BackgroundIntervals::default())
    }

    pub fn spawn_with(rt: &AppRuntime, intervals: BackgroundIntervals) -> BackgroundTasks {
        let token = CancellationToken::new();
        let mut handles = Vec::new();
        for job in rt.housekeeping.iter().cloned() {
            handles.push(mp_shared::time::spawn(
                job.run_until(token.clone().cancelled_owned()),
            ));
        }
        handles.push(mp_shared::time::spawn(NotificationDispatcher::run_until(
            rt.notifications.clone(),
            intervals.notifications,
            token.clone().cancelled_owned(),
        )));
        handles.push(mp_shared::time::spawn(production_pdf_loop(
            ProductionPdfDispatcher::new(rt.production.clone()),
            intervals.production_pdf,
            token.clone().cancelled_owned(),
        )));
        BackgroundTasks { token, handles }
    }

    /// A token cancelled by [`shutdown`](Self::shutdown) (e.g. to stop the HTTP server with the loops).
    pub fn token(&self) -> CancellationToken {
        self.token.clone()
    }

    /// Stops every loop (each finishes the round in progress) and waits for them.
    pub async fn shutdown(self) {
        self.token.cancel();
        for h in self.handles {
            if let Err(e) = h.await
                && e.is_panic()
            {
                tracing::error!("Background task panicked: {e}");
            }
        }
    }
}

/// Scala `ProductionPdfDispatcher.loop` with graceful shutdown: stale-job recovery once, then a drain cycle every
/// `interval` until `shutdown`.
async fn production_pdf_loop(
    dispatcher: ProductionPdfDispatcher,
    interval: Duration,
    shutdown: impl Future<Output = ()>,
) {
    let dispatcher = dispatcher.with_interval(interval);
    let mut shutdown = std::pin::pin!(shutdown);
    dispatcher.recover_once().await;
    loop {
        dispatcher.cycle().await;
        tokio::select! {
            biased;
            _ = &mut shutdown => return,
            _ = tokio::time::sleep(interval) => {}
        }
    }
}
