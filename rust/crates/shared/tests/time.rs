//! `mp_shared::time`: ambient clock and `ManualClock` (port of the Scala testkit `ManualClock`).

use chrono::{Duration, SubsecRound};
use mp_shared::time::{self, Instant, ManualClock};
use pretty_assertions::assert_eq;

fn t0() -> Instant {
    "2026-01-15T10:00:00Z".parse().unwrap()
}

#[tokio::test]
async fn system_clock_by_default() {
    let before = chrono::Utc::now();
    let now = time::now();
    assert!(now >= before.trunc_subsecs(6) && now <= chrono::Utc::now());
    assert_eq!(
        now.timestamp_subsec_nanos() % 1000,
        0,
        "microsecond precision like the JVM"
    );
    assert!(time::current_manual_clock().is_none());
}

async fn nested_service_call() -> Instant {
    tokio::task::yield_now().await;
    time::now()
}

#[tokio::test]
async fn manual_clock_pins_and_advances_time_for_awaited_code() {
    let result = ManualClock::run(t0(), |clock| async move {
        assert_eq!(time::now(), t0());
        assert_eq!(nested_service_call().await, t0());
        clock.advance(Duration::hours(2));
        assert_eq!(nested_service_call().await, t0() + Duration::hours(2));
        clock.set(t0());
        // spawned tasks inherit the clock only through `time::spawn` / `in_current_clock`
        let inherited = time::spawn(async { time::now() }).await.unwrap();
        let plain = tokio::spawn(async { time::now() }).await.unwrap();
        (inherited, plain)
    })
    .await;
    assert_eq!(result.0, t0());
    assert_ne!(result.1, t0());
    assert_ne!(time::now(), t0());
}

#[tokio::test]
async fn clones_share_the_time_and_scope_installs_it() {
    let clock = ManualClock::new(t0());
    let other = clock.clone();
    other.advance(Duration::minutes(5));
    assert_eq!(clock.now(), t0() + Duration::minutes(5));
    let seen = clock.scope(async { time::now() }).await;
    assert_eq!(seen, t0() + Duration::minutes(5));
}
