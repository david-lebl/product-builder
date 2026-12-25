//! Port of `CachedValueSpec.scala`.

use std::sync::Arc;
use std::sync::atomic::{AtomicI32, Ordering};
use std::time::Duration;

use mp_shared::CachedValue;
use pretty_assertions::assert_eq;

#[tokio::test]
async fn loads_once_serves_from_memory_and_reloads_after_invalidate() {
    let loads = Arc::new(AtomicI32::new(0));
    let l = loads.clone();
    let cache = CachedValue::new(move || {
        let l = l.clone();
        async move { l.fetch_add(1, Ordering::SeqCst) + 1 }
    });
    let a = cache.get().await;
    let b = cache.get().await;
    cache.invalidate();
    let c = cache.get().await;
    let d = cache.get().await;
    assert_eq!((a, b, c, d), (1, 1, 2, 2));
    assert_eq!(loads.load(Ordering::SeqCst), 2);
}

#[tokio::test(flavor = "multi_thread", worker_threads = 4)]
async fn concurrent_callers_share_one_in_flight_load() {
    let loads = Arc::new(AtomicI32::new(0));
    let l = loads.clone();
    let cache = CachedValue::new(move || {
        let l = l.clone();
        async move {
            tokio::time::sleep(Duration::from_millis(50)).await;
            l.fetch_add(1, Ordering::SeqCst) + 1
        }
    });
    let handles: Vec<_> = (0..16)
        .map(|_| {
            let c = cache.clone();
            tokio::spawn(async move { c.get().await })
        })
        .collect();
    let mut results = Vec::new();
    for h in handles {
        results.push(h.await.unwrap());
    }
    assert!(results.iter().all(|r| *r == 1));
    assert_eq!(loads.load(Ordering::SeqCst), 1);
}

#[tokio::test]
async fn a_load_overtaken_by_invalidate_is_not_cached() {
    let loads = Arc::new(AtomicI32::new(0));
    let l = loads.clone();
    let cache = CachedValue::new(move || {
        let l = l.clone();
        async move {
            tokio::time::sleep(Duration::from_millis(50)).await;
            l.fetch_add(1, Ordering::SeqCst) + 1
        }
    });
    let c = cache.clone();
    let fiber = tokio::spawn(async move { c.get().await });
    tokio::time::sleep(Duration::from_millis(10)).await;
    cache.invalidate();
    let stale = fiber.await.unwrap();
    let fresh = cache.get().await;
    assert_eq!(stale, 1);
    assert_eq!(fresh, 2);
}

#[tokio::test]
async fn a_failed_load_is_not_cached() {
    let attempts = Arc::new(AtomicI32::new(0));
    let a = attempts.clone();
    let cache = CachedValue::new(move || {
        let a = a.clone();
        async move {
            if a.fetch_add(1, Ordering::SeqCst) + 1 == 1 {
                panic!("boom");
            }
            "ok".to_string()
        }
    });
    let first = cache.try_get().await;
    let second = cache.get().await;
    assert_eq!(first.unwrap_err().as_ref(), "boom");
    assert_eq!(second, "ok");
    // `get` propagates the failure as a panic
    let attempts2 = Arc::new(AtomicI32::new(0));
    let failing: CachedValue<i32> = CachedValue::new(move || {
        attempts2.fetch_add(1, Ordering::SeqCst);
        async { panic!("always") }
    });
    let joined = tokio::spawn(async move { failing.get().await }).await;
    assert!(joined.unwrap_err().is_panic());
}

#[tokio::test]
async fn a_failing_load_overtaken_by_invalidate_does_not_evict_the_newer_entry() {
    let attempts = Arc::new(AtomicI32::new(0));
    let a = attempts.clone();
    let cache = CachedValue::new(move || {
        let n = a.fetch_add(1, Ordering::SeqCst) + 1;
        async move {
            if n == 1 {
                tokio::time::sleep(Duration::from_millis(50)).await;
                panic!("boom");
            }
            format!("v{n}")
        }
    });
    let c = cache.clone();
    let f1 = tokio::spawn(async move { c.try_get().await });
    tokio::time::sleep(Duration::from_millis(10)).await;
    cache.invalidate();
    let v2 = cache.get().await;
    let r1 = f1.await.unwrap();
    let again = cache.get().await;
    assert!(r1.is_err());
    assert_eq!(v2, "v2");
    assert_eq!(again, "v2");
    assert_eq!(attempts.load(Ordering::SeqCst), 2);
}
