//! Domain events published on the [`EventBus`](mp_shared::EventBus) (Scala `OrderingApi.scala`, "Domain Events").

use mp_shared::time::Instant;
use mp_shared::{Currency, CustomerId, DomainEvent, Money, NonEmptyVec, OrderId};

use crate::ids::OrderNumber;
use crate::order::{OrderActor, OrderLine, OrderStatus, PaymentMethod, PaymentStatus};

/// An order was placed (once per order, before any other event of it).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OrderPlaced {
    pub order_id: OrderId,
    pub order_number: OrderNumber,
    pub customer_id: Option<CustomerId>,
    pub grand_total_gross: Money,
    pub currency: Currency,
    pub occurred_at: Instant,
}

impl DomainEvent for OrderPlaced {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

/// An order reached `Confirmed` (placed with an approved invoice, or paid): the production hand-off.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OrderConfirmed {
    pub order_id: OrderId,
    pub order_number: OrderNumber,
    pub lines: NonEmptyVec<OrderLine>,
    pub occurred_at: Instant,
}

impl DomainEvent for OrderConfirmed {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

/// Every change of an order's lifecycle status, whoever caused it (staff, customer or `System`). The actor and note
/// are the ones recorded in the order's status history.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OrderStatusChanged {
    pub order_id: OrderId,
    pub order_number: OrderNumber,
    pub from: OrderStatus,
    pub to: OrderStatus,
    pub actor: OrderActor,
    pub note: Option<String>,
    pub occurred_at: Instant,
}

impl DomainEvent for OrderStatusChanged {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

/// Every change of an order's payment status (independent of whether it moved the order status too).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OrderPaymentStatusChanged {
    pub order_id: OrderId,
    pub order_number: OrderNumber,
    pub method: PaymentMethod,
    pub from: PaymentStatus,
    pub to: PaymentStatus,
    pub occurred_at: Instant,
}

impl DomainEvent for OrderPaymentStatusChanged {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}
