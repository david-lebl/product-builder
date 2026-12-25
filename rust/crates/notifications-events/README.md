# mp-notifications-events

Rust port of `modules/notifications/02-i-events` — the inbound event adapter (ACL) turning ordering & artwork domain
events into customer notifications. The only crate that sees both sides: depends on `mp-shared`, `mp-notifications`,
`mp-ordering`, `mp-artwork`.

## API

```rust
pub enum DispatchMode { Inline, Background }   // send right after enqueue (memory runtimes) / leave it to the dispatcher

pub struct CustomerNotificationHandler;
impl CustomerNotificationHandler {
    pub const NAME: &str = "customer-notifications";            // one per bus
    pub fn register(bus: &EventBus, notifications: Arc<dyn NotificationService>, orders: Arc<dyn OrderService>,
                    checkout: Arc<dyn CheckoutOptionsService>, dispatch: DispatchMode)
        -> Result<(), HandlerAlreadyRegistered>;
    pub fn new(notifications, orders, checkout, dispatch) -> Self;   // unregistered, for direct use
    pub async fn handle(&self, event: &dyn DomainEvent);            // ignores other events
    pub fn consumed() -> [TypeId; 5];                               // Scala `Consumed`
}

pub trait Lookups { async fn pickup_place(&self) -> Option<PickupPlace>; async fn courier_name(&self) -> Option<String>; }
pub enum StatusNotification { Cancelled { reason }, OnHold { reason }, Resumed, Accepted, ReadyForDispatch, Dispatched }
impl StatusNotification { pub async fn build(&self, &OrderView, OrderRef, &dyn Lookups) -> Option<NotificationContent>; }
pub struct CustomerNotificationPolicy;
impl CustomerNotificationPolicy {
    pub fn for_status_change(from: &OrderStatus, to: &OrderStatus) -> Option<StatusNotification>;
    pub fn component_name(key: &ComponentKey, lang: Language) -> String;
}
```

Behaviour = Scala:

| Event | Notification |
|---|---|
| `OrderPlaced` | `OrderReceived` (lines in the customer's language, total, pickup place / courier name + address, bank-transfer details via `generate_payment_instructions`, card, on account) |
| `OrderStatusChanged` | → `Cancelled` / `OnHold` / from `OnHold` → `OrderResumed` / → `Accepted` / → `ReadyForDispatch` (pickup orders only: `ReadyForPickup`) / → `Dispatched` (`OrderDispatched` + courier name); everything else silent |
| `OrderPaymentStatusChanged` | only `to == Confirmed`: `PaymentReceived` |
| `ArtworkChangesRequested` / `ArtworkRejected` | only for `OrderLineRef` owners with an existing line; item = category name (+ ` – <component>` for multi-component products) |

Notification id: `order/<orderId>/<key>/email` with keys `placed/<ms>`, `status/<FromKind>-<ToKind>/<ms>`,
`payment/<From>-<To>/<ms>`, `artwork/<artworkId>/{changes,rejected}/<ms>` (ms = `occurred_at` epoch millis), so the
outbox's idempotent `enqueue` drops replays. Recipient = the order's customer snapshot (name, language, e-mail);
guest orders link to their order page (`OrderPage::Guest`), customers to their account. With `Inline`, an
`Ok(true)` enqueue is followed by `dispatch_due()`. Missing orders / enqueue failures are logged (`tracing::warn!`)
and skipped — never fail the publisher.

## Tests (`tests/handler.rs`)

Scala has no spec in `02-i-events` (it is covered end-to-end by the showcase's `CustomerNotificationsSpec`, ported in
`mp-wiring`). Here, over the in-memory ordering & notification services seeded with the demo orders (`mp-demo-data`,
dev-dependency): duplicate registration refused, `OrderPlaced` → `OrderReceived` content (pickup, bank transfer,
guest page, recipient, id), the status sequence accept → payment → hold → resume → in production (silent) → ready for
pickup → completed (silent), courier ready (silent) / dispatched + cancellation, artwork events (order line ok; draft,
missing line, missing order skipped), `Background` only enqueues, staff-only changes send nothing, the policy table and
the component names.

## Deviations

- Scala's `Build` function type is the enum `StatusNotification` with an async `build`; `Lookups` is an async trait.
- Scala's union type `Consumed` is `consumed()` (the `TypeId`s registered with `EventHandler::for_types`).
- Log messages print the error's `Display` instead of Scala's `Left(…)` `toString`.
