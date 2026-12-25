//! Time: `Instant` (Java `java.time.Instant`) and the ambient clock.
//!
//! Domain and service code reads the current time with [`now()`] — never `Utc::now()` directly — so tests can pin
//! it with [`ManualClock`] (port of the Scala testkit `ManualClock`):
//!
//! ```
//! # #[tokio::main(flavor = "current_thread")] async fn main() {
//! use mp_shared::time::{self, ManualClock};
//! let t0 = "2026-01-15T10:00:00Z".parse().unwrap();
//! ManualClock::run(t0, |clock| async move {
//!     assert_eq!(time::now(), t0);
//!     clock.advance(chrono::Duration::hours(2));
//!     assert_eq!(time::now(), t0 + chrono::Duration::hours(2));
//! })
//! .await;
//! # }
//! ```
//!
//! The override is a `tokio::task_local!`: it covers everything *awaited* inside the scope, but not tasks started
//! with `tokio::spawn` — wrap their future with [`in_current_clock`] (or use [`spawn`]) to carry the clock over.
//!
//! Wire format: `Instant` serializes exactly like Java's `Instant.toString` (`2025-06-15T12:00:00Z`,
//! `…:00.120Z`, `…:00.123456Z`, `…:00.123456789Z`) through chrono's own serde.

use std::future::Future;
use std::sync::{Arc, Mutex};

use chrono::{DateTime, SubsecRound, Utc};

/// `java.time.Instant`.
pub type Instant = DateTime<Utc>;

tokio::task_local! {
    static CLOCK: ManualClock;
}

/// The current time: the enclosing [`ManualClock`] if any, else the system clock truncated to microseconds (what
/// the JVM's `Instant.now()` yields and what PostgreSQL `timestamptz` stores, so values survive a DB round trip
/// unchanged).
pub fn now() -> Instant {
    CLOCK.try_with(|c| c.now()).unwrap_or_else(|_| system_now())
}

/// The system clock, truncated to microseconds (ignores any [`ManualClock`]).
pub fn system_now() -> Instant {
    Utc::now().trunc_subsecs(6)
}

/// The clock override active in the current task, if any.
pub fn current_manual_clock() -> Option<ManualClock> {
    CLOCK.try_with(|c| c.clone()).ok()
}

/// Wraps `fut` so it runs under the current task's clock override (if any) — for futures handed to
/// `tokio::spawn` or kept beyond the current scope.
pub fn in_current_clock<F: Future>(fut: F) -> impl Future<Output = F::Output> {
    let clock = current_manual_clock();
    async move {
        match clock {
            Some(c) => CLOCK.scope(c, fut).await,
            None => fut.await,
        }
    }
}

/// `tokio::spawn` that keeps the current clock override.
pub fn spawn<F>(fut: F) -> tokio::task::JoinHandle<F::Output>
where
    F: Future + Send + 'static,
    F::Output: Send + 'static,
{
    tokio::spawn(in_current_clock(fut))
}

/// Live sleep (also under a [`ManualClock`], like Scala's `ManualClock.sleep`).
pub async fn sleep(duration: std::time::Duration) {
    tokio::time::sleep(duration).await
}

/// A wall clock the test moves by hand (`set` / `advance`); `sleep` and timers stay live. Clones share the same
/// time.
#[derive(Debug, Clone)]
pub struct ManualClock {
    now: Arc<Mutex<Instant>>,
}

impl ManualClock {
    pub fn new(start: Instant) -> ManualClock {
        ManualClock {
            now: Arc::new(Mutex::new(start)),
        }
    }

    pub fn now(&self) -> Instant {
        *self.now.lock().expect("clock lock")
    }

    pub fn set(&self, instant: Instant) {
        *self.now.lock().expect("clock lock") = instant;
    }

    pub fn advance(&self, d: chrono::Duration) {
        let mut now = self.now.lock().expect("clock lock");
        *now += d;
    }

    /// Runs `fut` with this clock as the ambient clock.
    pub async fn scope<F: Future>(&self, fut: F) -> F::Output {
        CLOCK.scope(self.clone(), fut).await
    }

    /// Scala `ManualClock.run(start) { clock => … }`: runs `f(clock)` with a fresh clock starting at `start`
    /// installed as the ambient clock.
    pub async fn run<F, Fut>(start: Instant, f: F) -> Fut::Output
    where
        F: FnOnce(ManualClock) -> Fut,
        Fut: Future,
    {
        let clock = ManualClock::new(start);
        CLOCK.scope(clock.clone(), f(clock)).await
    }
}
