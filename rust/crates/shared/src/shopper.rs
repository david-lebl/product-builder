//! Scala `Shopper.scala`.

use serde::{Deserialize, Serialize};

use crate::{CustomerId, GuestId};

/// Who owns storefront state (cart, draft artwork): the subject of the caller's storefront session.
/// JSON: `{"Guest": {"guestId": "g-1"}}` / `{"Customer": {"customerId": "c-1"}}`.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum Shopper {
    Guest { guest_id: GuestId },
    Customer { customer_id: CustomerId },
}

impl Shopper {
    pub fn guest(guest_id: GuestId) -> Shopper {
        Shopper::Guest { guest_id }
    }

    pub fn customer(customer_id: CustomerId) -> Shopper {
        Shopper::Customer { customer_id }
    }

    /// Scala `customerIdOpt`.
    pub fn customer_id(&self) -> Option<&CustomerId> {
        match self {
            Shopper::Customer { customer_id } => Some(customer_id),
            Shopper::Guest { .. } => None,
        }
    }

    /// `"Guest"` or `"Customer"`: with [`Shopper::reference`], the key persistence adapters index owners by.
    pub fn kind(&self) -> &'static str {
        match self {
            Shopper::Guest { .. } => "Guest",
            Shopper::Customer { .. } => "Customer",
        }
    }

    /// The owner id's value (Scala `ref`; `ref` is a Rust keyword).
    pub fn reference(&self) -> &str {
        match self {
            Shopper::Guest { guest_id } => guest_id.value(),
            Shopper::Customer { customer_id } => customer_id.value(),
        }
    }
}
