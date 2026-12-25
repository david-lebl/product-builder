//! `OrderError` (Scala `OrderingApi.scala`, "Commands & Errors"). Case names are the Scala ones: the HTTP layer maps
//! them to statuses by name (`*NotFound` → 404, …).

use serde::{Deserialize, Serialize};

use mp_shared::{ArtworkId, Currency, EmailAddress, OrderId};

use crate::ids::{DeliveryOptionId, OrderLineId};
use crate::order::OrderStatus;

/// JSON: `{"OrderNotFound": {"orderId": "ord-1"}}`, singleton cases `{"EmptyCart": {}}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
#[error("{}", self.message())]
pub enum OrderError {
    CartLineNotFound {
        line_id: OrderLineId,
    },
    OrderNotFound {
        order_id: OrderId,
    },
    OrderLinkNotFound {},
    OrderLineNotFound {
        order_id: OrderId,
        line_id: OrderLineId,
    },
    OrderNotEditable {
        order_id: OrderId,
        status: OrderStatus,
    },
    EmptyCart {},
    CurrencyMismatch {
        expected: Currency,
        actual: Currency,
    },
    ArtworkAlreadyInCart {
        artwork_id: ArtworkId,
    },
    InvoiceNotAllowed {
        customer_email: EmailAddress,
    },
    DeliveryOptionNotFound {
        option_id: DeliveryOptionId,
    },
    DeliveryOptionUnavailable {
        option_id: DeliveryOptionId,
        reason: String,
    },
    InvalidStatusTransition {
        order_id: OrderId,
        from: OrderStatus,
        to: OrderStatus,
    },
    OrderAlreadyCancelled {
        order_id: OrderId,
    },
    OrderNotOnHold {
        order_id: OrderId,
        current_status: OrderStatus,
    },
    OrderAlreadyLinked {
        order_id: OrderId,
    },
    ProductionNoteLocked {
        order_id: OrderId,
        status: OrderStatus,
    },
}

impl OrderError {
    /// The Scala `message` text.
    pub fn message(&self) -> String {
        match self {
            OrderError::CartLineNotFound { line_id } => {
                format!("Line '{line_id}' is not in the cart")
            }
            OrderError::OrderNotFound { order_id } => format!("Order '{order_id}' not found"),
            OrderError::OrderLinkNotFound {} => "This order link is not valid".to_string(),
            OrderError::OrderLineNotFound { order_id, line_id } => {
                format!("Line '{line_id}' not found in order '{order_id}'")
            }
            OrderError::OrderNotEditable { order_id, status } => {
                format!("Order '{order_id}' cannot be edited while in status {status}")
            }
            OrderError::EmptyCart {} => "Cannot place an order from an empty cart".to_string(),
            OrderError::CurrencyMismatch { expected, actual } => {
                format!("Currency mismatch: expected {expected}, got {actual}")
            }
            OrderError::ArtworkAlreadyInCart { artwork_id } => {
                format!("Artwork '{artwork_id}' is already attached to another cart line")
            }
            OrderError::InvoiceNotAllowed { customer_email } => {
                format!("Customer '{customer_email}' is not approved for InvoiceOnAccount payment")
            }
            OrderError::DeliveryOptionNotFound { option_id } => {
                format!("Delivery option '{option_id}' not found or inactive")
            }
            OrderError::DeliveryOptionUnavailable { option_id, reason } => {
                format!("Delivery option '{option_id}' is unavailable: {reason}")
            }
            OrderError::InvalidStatusTransition { order_id, from, to } => {
                format!("Cannot transition order '{order_id}' from {from} to {to}")
            }
            OrderError::OrderAlreadyCancelled { order_id } => {
                format!("Order '{order_id}' is already cancelled")
            }
            OrderError::OrderNotOnHold {
                order_id,
                current_status,
            } => format!("Order '{order_id}' is not on hold (current status: {current_status})"),
            OrderError::OrderAlreadyLinked { order_id } => {
                format!("Order '{order_id}' is already linked to a customer account")
            }
            OrderError::ProductionNoteLocked { order_id, status } => format!(
                "Production instructions of order '{order_id}' can no longer be changed (status: {status})"
            ),
        }
    }

    /// The Scala case name (`"OrderNotFound"`), for status mapping.
    pub fn case_name(&self) -> &'static str {
        match self {
            OrderError::CartLineNotFound { .. } => "CartLineNotFound",
            OrderError::OrderNotFound { .. } => "OrderNotFound",
            OrderError::OrderLinkNotFound {} => "OrderLinkNotFound",
            OrderError::OrderLineNotFound { .. } => "OrderLineNotFound",
            OrderError::OrderNotEditable { .. } => "OrderNotEditable",
            OrderError::EmptyCart {} => "EmptyCart",
            OrderError::CurrencyMismatch { .. } => "CurrencyMismatch",
            OrderError::ArtworkAlreadyInCart { .. } => "ArtworkAlreadyInCart",
            OrderError::InvoiceNotAllowed { .. } => "InvoiceNotAllowed",
            OrderError::DeliveryOptionNotFound { .. } => "DeliveryOptionNotFound",
            OrderError::DeliveryOptionUnavailable { .. } => "DeliveryOptionUnavailable",
            OrderError::InvalidStatusTransition { .. } => "InvalidStatusTransition",
            OrderError::OrderAlreadyCancelled { .. } => "OrderAlreadyCancelled",
            OrderError::OrderNotOnHold { .. } => "OrderNotOnHold",
            OrderError::OrderAlreadyLinked { .. } => "OrderAlreadyLinked",
            OrderError::ProductionNoteLocked { .. } => "ProductionNoteLocked",
        }
    }
}
