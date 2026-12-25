//! `mp-notifications-events` — Rust port of `modules/notifications/02-i-events`: the inbound event adapter (ACL)
//! turning ordering & artwork domain events into customer notifications.
//!
//! [`CustomerNotificationHandler`] is the only component that knows both sides: it decides *whether* an event is
//! worth notifying the customer about ([`CustomerNotificationPolicy`]), reads what the notification needs from the
//! publishing contexts' public APIs (the order, its pickup point or courier, bank details) and hands a localised
//! [`NotificationContent`] to the outbox ([`NotificationService`]).

use std::sync::Arc;

use async_trait::async_trait;
use mp_artwork::{ArtworkChangesRequested, ArtworkOwner, ArtworkRejected};
use mp_notifications::{
    DeliveryInfo, NotificationContent, NotificationId, NotificationService, NotifyCmd,
    OrderLineSummary, OrderPage, OrderRef, PaymentInfo, PickupPlace, Recipient, RecipientAddress,
};
use mp_ordering::{
    CheckoutOptionsService, DeliverySelection, OrderLine, OrderPaymentStatusChanged, OrderPlaced,
    OrderService, OrderStatus, OrderStatusChanged, OrderView, PaymentInstructions, PaymentMethod,
    PaymentStatus,
};
use mp_shared::{
    ComponentKey, DomainEvent, EventBus, EventHandler, HandlerAlreadyRegistered, Language, OrderId,
    event_type,
};

/// When enqueued notifications are sent.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DispatchMode {
    /// Right after enqueueing, inside the publisher's call (in-memory runtimes, tests, the static demo).
    Inline,
    /// By a separate background dispatcher (the API server).
    Background,
}

/// Inbound event adapter (ACL) turning ordering & artwork domain events into customer notifications (Scala
/// `CustomerNotificationHandler`).
pub struct CustomerNotificationHandler {
    notifications: Arc<dyn NotificationService>,
    orders: Arc<dyn OrderService>,
    checkout: Arc<dyn CheckoutOptionsService>,
    dispatch: DispatchMode,
}

impl CustomerNotificationHandler {
    /// Name of the handler on the bus; one per bus.
    pub const NAME: &'static str = "customer-notifications";

    pub fn new(
        notifications: Arc<dyn NotificationService>,
        orders: Arc<dyn OrderService>,
        checkout: Arc<dyn CheckoutOptionsService>,
        dispatch: DispatchMode,
    ) -> CustomerNotificationHandler {
        CustomerNotificationHandler {
            notifications,
            orders,
            checkout,
            dispatch,
        }
    }

    /// Subscribes a handler to `bus` for the bus's lifetime; fails if `bus` already has one.
    pub fn register(
        bus: &EventBus,
        notifications: Arc<dyn NotificationService>,
        orders: Arc<dyn OrderService>,
        checkout: Arc<dyn CheckoutOptionsService>,
        dispatch: DispatchMode,
    ) -> Result<(), HandlerAlreadyRegistered> {
        let handler = Arc::new(CustomerNotificationHandler::new(
            notifications,
            orders,
            checkout,
            dispatch,
        ));
        bus.register(EventHandler::for_types(
            Self::NAME,
            Self::consumed(),
            move |event: Arc<dyn DomainEvent>| {
                let handler = handler.clone();
                async move { handler.handle(&*event).await }
            },
        ))
    }

    /// The events this handler declares to the bus (Scala `Consumed`); every other event never reaches it.
    pub fn consumed() -> [std::any::TypeId; 5] {
        [
            event_type::<OrderPlaced>(),
            event_type::<OrderStatusChanged>(),
            event_type::<OrderPaymentStatusChanged>(),
            event_type::<ArtworkChangesRequested>(),
            event_type::<ArtworkRejected>(),
        ]
    }

    /// Handles one consumed event (others are ignored).
    pub async fn handle(&self, event: &dyn DomainEvent) {
        if let Some(e) = event.downcast_ref::<OrderPlaced>() {
            if let Some(order) = self.with_order(&e.order_id).await {
                let content = self.order_received(&order).await;
                let key = format!("placed/{}", e.occurred_at.timestamp_millis());
                self.enqueue_for(&order, &key, content).await;
            }
        } else if let Some(e) = event.downcast_ref::<OrderStatusChanged>() {
            if let Some(order) = self.with_order(&e.order_id).await
                && let Some(build) = CustomerNotificationPolicy::for_status_change(&e.from, &e.to)
            {
                let lookups = OrderLookups {
                    handler: self,
                    order: &order,
                };
                if let Some(content) = build.build(&order, ref_of(&order), &lookups).await {
                    let key = format!(
                        "status/{}-{}/{}",
                        e.from.kind().name(),
                        e.to.kind().name(),
                        e.occurred_at.timestamp_millis()
                    );
                    self.enqueue_for(&order, &key, content).await;
                }
            }
        } else if let Some(e) = event.downcast_ref::<OrderPaymentStatusChanged>() {
            if e.to == PaymentStatus::Confirmed
                && let Some(order) = self.with_order(&e.order_id).await
            {
                let content = NotificationContent::PaymentReceived {
                    order: ref_of(&order),
                    amount: order.totals.grand_total_gross,
                    currency: order.totals.currency,
                };
                let key = format!(
                    "payment/{}-{}/{}",
                    e.from.name(),
                    e.to.name(),
                    e.occurred_at.timestamp_millis()
                );
                self.enqueue_for(&order, &key, content).await;
            }
        } else if let Some(e) = event.downcast_ref::<ArtworkChangesRequested>() {
            if let Some((order, line)) = self.on_order_line(&e.owner).await {
                let content = NotificationContent::ArtworkChangesRequested {
                    order: ref_of(&order),
                    item: item_name(&order, &line, &e.component_key),
                    notes: e.notes.value().to_string(),
                };
                let key = format!(
                    "artwork/{}/changes/{}",
                    e.artwork_id.value(),
                    e.occurred_at.timestamp_millis()
                );
                self.enqueue_for(&order, &key, content).await;
            }
        } else if let Some(e) = event.downcast_ref::<ArtworkRejected>()
            && let Some((order, line)) = self.on_order_line(&e.owner).await
        {
            let content = NotificationContent::ArtworkRejected {
                order: ref_of(&order),
                item: item_name(&order, &line, &e.component_key),
                reason: e.reason.value().to_string(),
            };
            let key = format!(
                "artwork/{}/rejected/{}",
                e.artwork_id.value(),
                e.occurred_at.timestamp_millis()
            );
            self.enqueue_for(&order, &key, content).await;
        }
    }

    // ── Enqueue ────────────────────────────────────────────────────────────────

    /// `key` identifies the triggering event within the order (kind of change + time), so the same event is enqueued
    /// once while two different changes in the same millisecond (accept, then resume) stay distinct.
    async fn enqueue_for(&self, order: &OrderView, key: &str, content: NotificationContent) {
        let c = &order.customer;
        let cmd = NotifyCmd {
            id: NotificationId::unchecked(format!("order/{}/{key}/email", order.id.value())),
            recipient: Recipient::new(
                c.full_name.value(),
                c.language,
                RecipientAddress::email(c.email.clone()),
            ),
            order_id: Some(order.id.clone()),
            content,
        };
        match self.notifications.enqueue(&cmd).await {
            Ok(true) if self.dispatch == DispatchMode::Inline => {
                self.notifications.dispatch_due().await;
            }
            Ok(_) => {}
            Err(e) => tracing::warn!(
                "Customer notification {} failed to enqueue: {}",
                cmd.id.value(),
                e
            ),
        }
    }

    async fn with_order(&self, order_id: &OrderId) -> Option<OrderView> {
        match self.orders.get_order(order_id).await {
            Ok(order) => Some(order),
            Err(e) => {
                tracing::warn!(
                    "Customer notification skipped, order {} unavailable: {}",
                    order_id.value(),
                    e
                );
                None
            }
        }
    }

    /// Artwork events only concern customers once the artwork belongs to an order (drafts have no recipient yet).
    async fn on_order_line(&self, owner: &ArtworkOwner) -> Option<(OrderView, OrderLine)> {
        match owner {
            ArtworkOwner::OrderLineRef {
                order_id,
                line_index,
            } => {
                let order = self.with_order(order_id).await?;
                let line = usize::try_from(*line_index)
                    .ok()
                    .and_then(|i| order.lines.get(i).cloned());
                match line {
                    Some(line) => Some((order, line)),
                    None => {
                        tracing::warn!(
                            "Customer notification skipped, order {} has no line {}",
                            order_id.value(),
                            line_index
                        );
                        None
                    }
                }
            }
            ArtworkOwner::Draft { .. } => None,
        }
    }

    // ── Content ────────────────────────────────────────────────────────────────

    async fn order_received(&self, order: &OrderView) -> NotificationContent {
        let l = lang(order);
        let delivery = self.delivery_info(order).await;
        let payment = self.payment_info(order).await;
        NotificationContent::OrderReceived {
            order: ref_of(order),
            lines: order
                .lines
                .iter()
                .map(|line| OrderLineSummary {
                    description: line.product.category_name.get(l).to_string(),
                    quantity: line.run_quantity.value(),
                    copies: line.copies.value(),
                })
                .collect(),
            total_gross: order.totals.grand_total_gross,
            currency: order.totals.currency,
            delivery,
            payment,
        }
    }

    async fn payment_info(&self, order: &OrderView) -> PaymentInfo {
        match order.payment.method {
            PaymentMethod::Card => PaymentInfo::Card {},
            PaymentMethod::InvoiceOnAccount => PaymentInfo::OnAccount { due_days: None },
            PaymentMethod::BankTransferQR => {
                let instructions = self
                    .checkout
                    .generate_payment_instructions(
                        &order.order_number,
                        order.payment.method,
                        order.totals.grand_total_gross,
                        order.totals.currency,
                        None,
                    )
                    .await;
                match instructions {
                    PaymentInstructions::BankTransferQR {
                        iban,
                        bic,
                        account_holder,
                        variable_symbol,
                        ..
                    } => PaymentInfo::BankTransfer {
                        iban: iban.value().to_string(),
                        bic: bic.map(|b| b.value().to_string()),
                        account_holder: account_holder.value().to_string(),
                        variable_symbol: variable_symbol.value().to_string(),
                    },
                    _ => PaymentInfo::Card {},
                }
            }
        }
    }

    async fn delivery_info(&self, order: &OrderView) -> DeliveryInfo {
        match &order.delivery {
            DeliverySelection::ShopPickup { location_id } => DeliveryInfo::Pickup {
                place: self.pickup_place(order).await.unwrap_or(PickupPlace {
                    name: location_id.value().to_string(),
                    address: String::new(),
                    opening_hours: None,
                }),
            },
            DeliverySelection::Courier {
                service_id,
                shipping_address: address,
                ..
            } => DeliveryInfo::Courier {
                service: self
                    .courier_name(order)
                    .await
                    .unwrap_or_else(|| service_id.value().to_string()),
                address: format!(
                    "{}, {} {}",
                    address.street.value(),
                    address.postal_code.value(),
                    address.city.value()
                ),
            },
        }
    }

    async fn pickup_place(&self, order: &OrderView) -> Option<PickupPlace> {
        match &order.delivery {
            DeliverySelection::ShopPickup { location_id } => {
                let l = lang(order);
                self.checkout
                    .list_all_pickup_locations()
                    .await
                    .into_iter()
                    .find(|p| p.id.value() == location_id.value())
                    .map(|p| PickupPlace {
                        name: p.name.get(l).to_string(),
                        address: p.address.get(l).to_string(),
                        opening_hours: p.opening_hours.map(|h| h.get(l).to_string()),
                    })
            }
            DeliverySelection::Courier { .. } => None,
        }
    }

    async fn courier_name(&self, order: &OrderView) -> Option<String> {
        match &order.delivery {
            DeliverySelection::Courier { service_id, .. } => self
                .checkout
                .list_all_courier_options()
                .await
                .into_iter()
                .find(|o| o.id.value() == service_id.value() && o.currency == order.totals.currency)
                .map(|o| o.name.get(lang(order)).to_string()),
            DeliverySelection::ShopPickup { .. } => None,
        }
    }
}

fn ref_of(order: &OrderView) -> OrderRef {
    OrderRef::new(
        order.order_number.value(),
        match &order.access_key {
            Some(k) => OrderPage::Guest {
                access_key: k.value().to_string(),
            },
            None => OrderPage::Account {},
        },
    )
}

fn lang(order: &OrderView) -> Language {
    order.customer.language
}

fn item_name(order: &OrderView, line: &OrderLine, key: &ComponentKey) -> String {
    let product = line.product.category_name.get(lang(order));
    if line.product.components.len() > 1 {
        format!(
            "{product} – {}",
            CustomerNotificationPolicy::component_name(key, lang(order))
        )
    } else {
        product.to_string()
    }
}

/// Order details a status notification may need, read only when that notification is actually sent.
#[async_trait]
pub trait Lookups: Send + Sync {
    async fn pickup_place(&self) -> Option<PickupPlace>;
    async fn courier_name(&self) -> Option<String>;
}

struct OrderLookups<'a> {
    handler: &'a CustomerNotificationHandler,
    order: &'a OrderView,
}

#[async_trait]
impl Lookups for OrderLookups<'_> {
    async fn pickup_place(&self) -> Option<PickupPlace> {
        self.handler.pickup_place(self.order).await
    }

    async fn courier_name(&self) -> Option<String> {
        self.handler.courier_name(self.order).await
    }
}

/// How to build the notification of a status change (Scala `CustomerNotificationPolicy.Build`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum StatusNotification {
    Cancelled {
        reason: String,
    },
    OnHold {
        reason: String,
    },
    Resumed,
    Accepted,
    /// Pickup orders only: "ready for pickup" (courier orders hear "dispatched" next).
    ReadyForDispatch,
    Dispatched,
}

impl StatusNotification {
    /// The notification for `order`; `None` when, given the order, it turns out not to need one.
    pub async fn build(
        &self,
        order: &OrderView,
        order_ref: OrderRef,
        lookups: &dyn Lookups,
    ) -> Option<NotificationContent> {
        match self {
            StatusNotification::Cancelled { reason } => Some(NotificationContent::OrderCancelled {
                order: order_ref,
                reason: reason.clone(),
            }),
            StatusNotification::OnHold { reason } => Some(NotificationContent::OrderOnHold {
                order: order_ref,
                reason: reason.clone(),
            }),
            StatusNotification::Resumed => {
                Some(NotificationContent::OrderResumed { order: order_ref })
            }
            StatusNotification::Accepted => {
                Some(NotificationContent::OrderAccepted { order: order_ref })
            }
            StatusNotification::ReadyForDispatch => match order.delivery {
                DeliverySelection::ShopPickup { .. } => Some(NotificationContent::ReadyForPickup {
                    order: order_ref,
                    place: lookups.pickup_place().await,
                }),
                DeliverySelection::Courier { .. } => None,
            },
            StatusNotification::Dispatched => Some(NotificationContent::OrderDispatched {
                order: order_ref,
                service: lookups.courier_name().await,
            }),
        }
    }
}

/// Which order status changes the customer hears about (see `docs/analysis/customer-notifications.md`).
pub struct CustomerNotificationPolicy;

impl CustomerNotificationPolicy {
    pub fn for_status_change(from: &OrderStatus, to: &OrderStatus) -> Option<StatusNotification> {
        match (from, to) {
            (_, OrderStatus::Cancelled { reason }) => Some(StatusNotification::Cancelled {
                reason: reason.value().to_string(),
            }),
            (_, OrderStatus::OnHold { reason }) => Some(StatusNotification::OnHold {
                reason: reason.value().to_string(),
            }),
            (OrderStatus::OnHold { .. }, _) => Some(StatusNotification::Resumed),
            (_, OrderStatus::Accepted {}) => Some(StatusNotification::Accepted),
            (_, OrderStatus::ReadyForDispatch {}) => Some(StatusNotification::ReadyForDispatch),
            (_, OrderStatus::Dispatched {}) => Some(StatusNotification::Dispatched),
            // InProduction (the accepted notification announced it), Completed (after pickup/delivery it is noise),
            // Confirmed (the payment notification covers it) and the initial statuses are silent.
            _ => None,
        }
    }

    pub fn component_name(key: &ComponentKey, lang: Language) -> String {
        let cs = lang == Language::Cs;
        let pick = |c: &str, e: &str| if cs { c } else { e }.to_string();
        match key.value() {
            "cover" => pick("obálka", "cover"),
            "body" => pick("vnitřní blok", "inner pages"),
            "stand" => pick("stojan", "stand"),
            "insert" => pick("vložka", "insert"),
            "box-base" => pick("spodní díl krabičky", "box base"),
            "box-lid" => pick("víko krabičky", "box lid"),
            "front-print" => pick("přední strana", "front"),
            "back-print" => pick("zadní strana", "back"),
            other => other.to_string(),
        }
    }
}
