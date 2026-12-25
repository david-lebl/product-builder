//! mp-ordering — Rust port of the `ordering` bounded context: `modules/ordering/01-c-core` (carts, checkout options,
//! orders & staff order intake), `02-o-memory` ([`memory`]), `02-o-db` ([`db`]) and the serde encodings of
//! `modules/json/OrderingCodecs.scala`. See `README.md` for the public API and the deviations from Scala.

pub mod cart;
pub mod checkout;
pub mod core;
pub mod db;
pub mod error;
pub mod events;
pub mod ids;
pub mod memory;
pub mod order;
pub mod services;
pub mod snapshot;

#[cfg(test)]
mod tests;

pub use cart::{CartLine, CartView, production_note};
pub use checkout::{
    BankAccountConfig, CourierServiceOption, DeliveryOptionChoice, DeliveryOptionQuote,
    PaymentInstructions, PaymentOption, ShopPickupLocation,
};
pub use core::Order;
pub use error::OrderError;
pub use events::{OrderConfirmed, OrderPaymentStatusChanged, OrderPlaced, OrderStatusChanged};
pub use ids::{DeliveryOptionId, OrderAccessKey, OrderLineId, OrderNumber};
pub use order::{
    DeliverySelection, EditOrderLineCmd, OrderActor, OrderCustomerSnapshot, OrderFilter,
    OrderInternalNote, OrderLine, OrderPriority, OrderStatus, OrderStatusEvent, OrderStatusKind,
    OrderTotals, OrderView, PaymentMethod, PaymentRecord, PaymentStatus, PlaceOrderCmd,
};
pub use services::{CartService, CheckoutOptionsService, OrderService, OrderingServices};
pub use snapshot::{
    AppliedPromoSnapshot, ComponentSnapshot, FinishSnapshot, InkSnapshot, LinePriceSnapshot,
    ProductSnapshot, ProductSpecSnapshot, SideInkSnapshot, finish_snapshot, product_spec_snapshot,
    side_ink_snapshot,
};
