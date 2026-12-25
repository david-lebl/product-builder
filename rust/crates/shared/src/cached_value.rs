//! Scala `CachedValue.scala`: a lazily loaded, invalidatable in-process copy of one value (read-through cache).

use std::future::Future;
use std::panic::AssertUnwindSafe;
use std::sync::{Arc, Mutex};

use futures::FutureExt;
use futures::future::{BoxFuture, Shared};

type Load<A> = Arc<dyn Fn() -> BoxFuture<'static, A> + Send + Sync>;
type InFlight<A> = Shared<BoxFuture<'static, Result<A, Arc<str>>>>;

struct Slot<A> {
    generation: u64,
    value: InFlight<A>,
}

/// A lazily loaded, invalidatable copy of one value.
///
/// - The first [`get`](CachedValue::get) runs `load`; later calls return (a clone of) the same value.
/// - Concurrent callers during a load share that single in-flight load (no thundering herd).
/// - [`invalidate`](CachedValue::invalidate) drops the slot; the next `get` reloads. A load already running when
///   `invalidate` was called still answers its waiters, and never overwrites or evicts a newer entry.
/// - A failed (panicking) load is not cached; the next `get` retries.
/// - The load runs in its own tokio task (under the caller's [`time`](crate::time) clock), so a cancelled caller
///   can't leave other waiters hanging.
///
/// Used to keep document-shaped configuration (catalog, pricelists, …) in memory between requests. Clones share
/// the cache.
pub struct CachedValue<A> {
    inner: Arc<Inner<A>>,
}

struct Inner<A> {
    slot: Mutex<Option<Slot<A>>>,
    next_generation: Mutex<u64>,
    load: Load<A>,
}

impl<A> Clone for CachedValue<A> {
    fn clone(&self) -> Self {
        CachedValue {
            inner: self.inner.clone(),
        }
    }
}

impl<A: Clone + Send + Sync + 'static> CachedValue<A> {
    /// Scala `CachedValue.init(load)`.
    pub fn new<F, Fut>(load: F) -> CachedValue<A>
    where
        F: Fn() -> Fut + Send + Sync + 'static,
        Fut: Future<Output = A> + Send + 'static,
    {
        CachedValue {
            inner: Arc::new(Inner {
                slot: Mutex::new(None),
                next_generation: Mutex::new(0),
                load: Arc::new(move || load().boxed()),
            }),
        }
    }

    /// The cached value, loading it first when needed. Panics when the load it waits for panicked (Scala: the
    /// defect propagates to every waiter); see [`try_get`](CachedValue::try_get).
    pub async fn get(&self) -> A {
        match self.try_get().await {
            Ok(a) => a,
            Err(msg) => panic!("CachedValue load failed: {msg}"),
        }
    }

    /// Like [`get`](CachedValue::get), but a panicking load is reported as `Err(panic message)`.
    pub async fn try_get(&self) -> Result<A, Arc<str>> {
        let in_flight = {
            let mut slot = self.inner.slot.lock().expect("cache lock");
            match slot.as_ref() {
                Some(s) => s.value.clone(),
                None => {
                    let generation = {
                        let mut g = self.inner.next_generation.lock().expect("cache lock");
                        *g += 1;
                        *g
                    };
                    let value = self.start_load(generation);
                    *slot = Some(Slot {
                        generation,
                        value: value.clone(),
                    });
                    value
                }
            }
        };
        in_flight.await
    }

    fn start_load(&self, generation: u64) -> InFlight<A> {
        let weak = Arc::downgrade(&self.inner);
        // A failed load is not cached — unless the slot already holds a newer one.
        let clear = move || {
            if let Some(inner) = weak.upgrade() {
                let mut slot = inner.slot.lock().expect("cache lock");
                if slot.as_ref().is_some_and(|s| s.generation == generation) {
                    *slot = None;
                }
            }
        };
        let clear_on_join_error = clear.clone();
        let load = (self.inner.load)();
        let handle = crate::time::spawn(async move {
            match AssertUnwindSafe(load).catch_unwind().await {
                Ok(a) => Ok(a),
                Err(panic) => {
                    clear();
                    Err(Arc::<str>::from(panic_message(&panic)))
                }
            }
        });
        async move {
            match handle.await {
                Ok(result) => result,
                Err(e) => {
                    clear_on_join_error();
                    Err(Arc::<str>::from(format!("load task failed: {e}")))
                }
            }
        }
        .boxed()
        .shared()
    }

    /// Drops the cached value (call after every write of the underlying data).
    pub fn invalidate(&self) {
        *self.inner.slot.lock().expect("cache lock") = None;
    }
}

pub(crate) fn panic_message(panic: &Box<dyn std::any::Any + Send>) -> String {
    if let Some(s) = panic.downcast_ref::<&str>() {
        (*s).to_string()
    } else if let Some(s) = panic.downcast_ref::<String>() {
        s.clone()
    } else {
        "panic".to_string()
    }
}
