//! Scala `EventBus.scala`: in-process domain event bus usable by every bounded context.
//!
//! ```
//! # #[tokio::main(flavor = "current_thread")] async fn main() {
//! use mp_shared::{DomainEvent, EventBus, EventHandler, time::Instant};
//!
//! #[derive(Debug, Clone)]
//! struct OrderPlaced { order: String, at: Instant }
//! impl DomainEvent for OrderPlaced {
//!     fn occurred_at(&self) -> Instant { self.at }
//! }
//!
//! let bus = EventBus::new();
//! bus.register(EventHandler::for_type("audit", |e: OrderPlaced| async move {
//!     tracing::info!("placed {}", e.order);
//! }))
//! .unwrap();
//! bus.publish(OrderPlaced { order: "ord-1".into(), at: mp_shared::time::now() }).await;
//! # }
//! ```

use std::any::{Any, TypeId};
use std::collections::HashSet;
use std::fmt;
use std::future::Future;
use std::panic::AssertUnwindSafe;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use futures::FutureExt;
use futures::future::BoxFuture;

use crate::cached_value::panic_message;
use crate::time::Instant;

/// Implemented automatically for every `'static + Send + Sync` type: gives `dyn DomainEvent` its `as_any()` and
/// type name. Prefer [`downcast_ref`](trait.DomainEvent.html#method.downcast_ref) on `dyn DomainEvent` (calling
/// `as_any()` on an `Arc<dyn DomainEvent>` would pick the `Arc`'s own impl).
pub trait AsAny: Any + Send + Sync {
    fn as_any(&self) -> &dyn Any;
    /// The short type name (Scala `getClass.getSimpleName`), for logs.
    fn type_name(&self) -> &'static str;
}

impl<T: Any + Send + Sync> AsAny for T {
    fn as_any(&self) -> &dyn Any {
        self
    }
    fn type_name(&self) -> &'static str {
        let full = std::any::type_name::<T>();
        let base = full.split('<').next().unwrap_or(full);
        let start = base.rfind("::").map_or(0, |i| i + 2);
        &full[start..]
    }
}

/// Marker trait for all cross-context domain events published over the in-process [`EventBus`].
/// Only `occurred_at` must be implemented; `as_any()` comes from [`AsAny`].
pub trait DomainEvent: AsAny + fmt::Debug {
    fn occurred_at(&self) -> Instant;
}

impl dyn DomainEvent {
    /// The event as `T`, if it is one.
    pub fn downcast_ref<T: DomainEvent>(&self) -> Option<&T> {
        AsAny::as_any(self).downcast_ref::<T>()
    }

    pub fn is<T: DomainEvent>(&self) -> bool {
        AsAny::as_any(self).is::<T>()
    }

    pub fn event_name(&self) -> &'static str {
        AsAny::type_name(self)
    }
}

/// The `TypeId` of an event type, for [`EventHandler::for_types`].
pub fn event_type<E: DomainEvent>() -> TypeId {
    TypeId::of::<E>()
}

/// What a handler's future may return: `()` or `Result<(), E: Display>` (an `Err` is logged like a panic).
pub trait HandlerOutcome {
    fn into_outcome(self) -> Result<(), String>;
}

impl HandlerOutcome for () {
    fn into_outcome(self) -> Result<(), String> {
        Ok(())
    }
}

impl<E: fmt::Display> HandlerOutcome for Result<(), E> {
    fn into_outcome(self) -> Result<(), String> {
        self.map_err(|e| e.to_string())
    }
}

type Applies = Arc<dyn Fn(&dyn DomainEvent) -> bool + Send + Sync>;
type Run =
    Arc<dyn Fn(Arc<dyn DomainEvent>) -> BoxFuture<'static, Result<(), String>> + Send + Sync>;

/// A named consumer of the domain events it declared (one type, several types, or all).
/// The bus asks [`is_applicable`](EventHandler::is_applicable) before running it.
#[derive(Clone)]
pub struct EventHandler {
    name: String,
    applies: Applies,
    run: Run,
}

impl EventHandler {
    /// A handler for one event type, receiving the event by value (a clone):
    /// `EventHandler::for_type("audit", |e: OrderPlaced| async move { … })`.
    pub fn for_type<E, F, Fut>(name: impl Into<String>, handle: F) -> EventHandler
    where
        E: DomainEvent + Clone,
        F: Fn(E) -> Fut + Send + Sync + 'static,
        Fut: Future + Send + 'static,
        Fut::Output: HandlerOutcome,
    {
        let handle = Arc::new(handle);
        EventHandler {
            name: name.into(),
            applies: Arc::new(|event| event.is::<E>()),
            run: Arc::new(move |event| {
                let handle = handle.clone();
                async move {
                    match event.downcast_ref::<E>() {
                        Some(e) => handle(e.clone()).await.into_outcome(),
                        None => Ok(()),
                    }
                }
                .boxed()
            }),
        }
    }

    /// A handler for several event types (Scala `EventHandler[A | B]`), downcasting itself:
    /// `EventHandler::for_types("both", [event_type::<A>(), event_type::<B>()], |e| async move {
    ///     if let Some(a) = e.downcast_ref::<A>() { … } else if let Some(b) = e.downcast_ref::<B>() { … } })`.
    pub fn for_types<F, Fut>(
        name: impl Into<String>,
        types: impl IntoIterator<Item = TypeId>,
        handle: F,
    ) -> EventHandler
    where
        F: Fn(Arc<dyn DomainEvent>) -> Fut + Send + Sync + 'static,
        Fut: Future + Send + 'static,
        Fut::Output: HandlerOutcome,
    {
        let types: HashSet<TypeId> = types.into_iter().collect();
        EventHandler::when(
            name,
            move |event| types.contains(&AsAny::as_any(event).type_id()),
            handle,
        )
    }

    /// A handler for every event (Scala `EventHandler[DomainEvent]`).
    pub fn for_all<F, Fut>(name: impl Into<String>, handle: F) -> EventHandler
    where
        F: Fn(Arc<dyn DomainEvent>) -> Fut + Send + Sync + 'static,
        Fut: Future + Send + 'static,
        Fut::Output: HandlerOutcome,
    {
        EventHandler::when(name, |_| true, handle)
    }

    /// A handler with a custom applicability predicate.
    pub fn when<P, F, Fut>(name: impl Into<String>, applies: P, handle: F) -> EventHandler
    where
        P: Fn(&dyn DomainEvent) -> bool + Send + Sync + 'static,
        F: Fn(Arc<dyn DomainEvent>) -> Fut + Send + Sync + 'static,
        Fut: Future + Send + 'static,
        Fut::Output: HandlerOutcome,
    {
        let handle = Arc::new(handle);
        EventHandler {
            name: name.into(),
            applies: Arc::new(applies),
            run: Arc::new(move |event| {
                let handle = handle.clone();
                async move { handle(event).await.into_outcome() }.boxed()
            }),
        }
    }

    pub fn name(&self) -> &str {
        &self.name
    }

    /// Whether `event` is one of the events this handler declared.
    pub fn is_applicable(&self, event: &dyn DomainEvent) -> bool {
        (self.applies)(event)
    }

    /// Runs the handler when it declared `event`'s type; otherwise does nothing. Not isolated: a failure is
    /// returned (a panic propagates).
    pub async fn offer(&self, event: Arc<dyn DomainEvent>) -> Result<(), String> {
        if self.is_applicable(event.as_ref()) {
            (self.run)(event).await
        } else {
            Ok(())
        }
    }
}

impl fmt::Debug for EventHandler {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "EventHandler({})", self.name)
    }
}

/// `register` was called with a name another registered handler already uses.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
#[error("An event handler named '{name}' is already registered")]
pub struct HandlerAlreadyRegistered {
    pub name: String,
}

struct Registered {
    id: u64,
    subscription: bool,
    handler: EventHandler,
}

#[derive(Default)]
struct BusInner {
    handlers: Mutex<Vec<Arc<Registered>>>,
    next_id: AtomicU64,
}

/// Minimal in-process domain event bus (Scala `EventBus.init`). Clones share the bus.
///
/// Delivery is synchronous and ordered: `publish` runs every applicable handler, in registration order, awaiting
/// each, before it returns. A handler that fails (returns `Err` or panics) is logged and skipped — it never fails
/// the publisher. Handlers should therefore be quick (e.g. enqueue work).
#[derive(Clone, Default)]
pub struct EventBus {
    inner: Arc<BusInner>,
}

impl fmt::Debug for EventBus {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let names: Vec<String> = self
            .inner
            .handlers
            .lock()
            .expect("bus lock")
            .iter()
            .map(|r| r.handler.name.clone())
            .collect();
        f.debug_struct("EventBus")
            .field("handlers", &names)
            .finish()
    }
}

impl EventBus {
    pub fn new() -> EventBus {
        EventBus::default()
    }

    pub async fn publish<E: DomainEvent>(&self, event: E) {
        self.publish_arc(Arc::new(event)).await
    }

    pub async fn publish_arc(&self, event: Arc<dyn DomainEvent>) {
        let handlers: Vec<Arc<Registered>> = self
            .inner
            .handlers
            .lock()
            .expect("bus lock")
            .iter()
            .filter(|r| r.handler.is_applicable(event.as_ref()))
            .cloned()
            .collect();
        for registered in handlers {
            let h = &registered.handler;
            let outcome = AssertUnwindSafe(async { (h.run)(event.clone()).await })
                .catch_unwind()
                .await;
            let failure = match outcome {
                Ok(Ok(())) => None,
                Ok(Err(e)) => Some(e),
                Err(panic) => Some(panic_message(&panic)),
            };
            if let Some(cause) = failure {
                tracing::error!(
                    "Event handler '{}' failed on {}: {}",
                    h.name,
                    event.event_name(),
                    cause
                );
            }
        }
    }

    /// Registers `handler` for the lifetime of the bus (composition-root wiring). Names are unique: registering a
    /// second handler under a taken name fails and leaves the bus unchanged.
    pub fn register(&self, handler: EventHandler) -> Result<(), HandlerAlreadyRegistered> {
        let mut handlers = self.inner.handlers.lock().expect("bus lock");
        if handlers
            .iter()
            .any(|r| !r.subscription && r.handler.name == handler.name)
        {
            return Err(HandlerAlreadyRegistered { name: handler.name });
        }
        let id = self.inner.next_id.fetch_add(1, Ordering::SeqCst);
        handlers.push(Arc::new(Registered {
            id,
            subscription: false,
            handler,
        }));
        Ok(())
    }

    /// Test support: buffers every event published while the returned [`Subscription`] is alive (Scala: while the
    /// enclosing `Scope` is open). Subscriptions bypass the name check.
    pub fn subscribe(&self) -> Subscription {
        let buffer: Arc<Mutex<Vec<Arc<dyn DomainEvent>>>> = Arc::default();
        let sink = buffer.clone();
        let handler = EventHandler::for_all("subscription", move |event| {
            sink.lock().expect("subscription lock").push(event);
            async {}
        });
        let id = self.inner.next_id.fetch_add(1, Ordering::SeqCst);
        self.inner
            .handlers
            .lock()
            .expect("bus lock")
            .push(Arc::new(Registered {
                id,
                subscription: true,
                handler,
            }));
        Subscription {
            bus: Arc::downgrade(&self.inner),
            id,
            buffer,
        }
    }
}

/// A live subscription buffering every event published after it was opened; unsubscribes when dropped.
pub struct Subscription {
    bus: std::sync::Weak<BusInner>,
    id: u64,
    buffer: Arc<Mutex<Vec<Arc<dyn DomainEvent>>>>,
}

impl Subscription {
    /// Returns (and removes) every event received so far, oldest first.
    pub fn drain(&self) -> Vec<Arc<dyn DomainEvent>> {
        std::mem::take(&mut *self.buffer.lock().expect("subscription lock"))
    }

    /// Drains the buffer and returns (clones of) the events of type `E`, oldest first.
    pub fn drain_of<E: DomainEvent + Clone>(&self) -> Vec<E> {
        self.drain()
            .iter()
            .filter_map(|e| e.downcast_ref::<E>().cloned())
            .collect()
    }
}

impl Drop for Subscription {
    fn drop(&mut self) {
        if let Some(bus) = self.bus.upgrade() {
            bus.handlers
                .lock()
                .expect("bus lock")
                .retain(|r| r.id != self.id);
        }
    }
}
