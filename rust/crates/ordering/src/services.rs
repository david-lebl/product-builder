//! Public inbound ports (Scala `OrderingApi.scala`, "Public Inbound Ports"). Scala default arguments have no Rust
//! equivalent: callers pass them explicitly (`free_delivery_promo = false`, `card_enabled = false`,
//! `invoice_due_days = None`, `by_name = None`, `note = None`, `OrderFilter::default()`).

use std::collections::BTreeMap;
use std::sync::Arc;

use async_trait::async_trait;
use rust_decimal::Decimal;

use mp_shared::{
    ArtworkId, ComponentKey, Currency, CustomerId, EmployeeId, Money, NonEmptyString, OrderId,
    Quantity, Shopper,
};

use crate::cart::{CartLine, CartView};
use crate::checkout::{
    BankAccountConfig, CourierServiceOption, DeliveryOptionChoice, DeliveryOptionQuote,
    PaymentInstructions, PaymentOption, ShopPickupLocation,
};
use crate::error::OrderError;
use crate::ids::{DeliveryOptionId, OrderAccessKey, OrderLineId, OrderNumber};
use crate::order::{
    DeliverySelection, EditOrderLineCmd, OrderActor, OrderFilter, OrderStatus, OrderView,
    PaymentMethod, PaymentStatus, PlaceOrderCmd,
};
use crate::snapshot::AppliedPromoSnapshot;

/// The shopper's cart. Created by the first `add_line`; every other mutation fails (`CartLineNotFound` /
/// `EmptyCart`) until then.
#[async_trait]
pub trait CartService: Send + Sync {
    async fn get_cart(&self, owner: &Shopper) -> Option<CartView>;

    /// Adds a line, starting the shopper's cart if they have none. Fails with `CurrencyMismatch` or
    /// `ArtworkAlreadyInCart`.
    async fn add_line(&self, owner: &Shopper, line: CartLine) -> Result<CartView, OrderError>;

    async fn update_line_copies(
        &self,
        owner: &Shopper,
        line_id: &OrderLineId,
        copies: Quantity,
    ) -> Result<CartView, OrderError>;

    /// Replaces the line with `line.line_id` (an edited configuration) in place. Fails with `CartLineNotFound`,
    /// `CurrencyMismatch` against the other lines, or `ArtworkAlreadyInCart` when another line uses its artwork.
    async fn replace_line(&self, owner: &Shopper, line: CartLine) -> Result<CartView, OrderError>;

    /// Removes a line; `None` when it was the last one (the cart is gone).
    async fn remove_line(
        &self,
        owner: &Shopper,
        line_id: &OrderLineId,
    ) -> Result<Option<CartView>, OrderError>;

    async fn clear_cart(&self, owner: &Shopper);

    /// Fails with `EmptyCart` when the shopper has no cart.
    async fn apply_promo(
        &self,
        owner: &Shopper,
        promo: AppliedPromoSnapshot,
    ) -> Result<CartView, OrderError>;

    async fn remove_promo(&self, owner: &Shopper) -> Option<CartView>;

    /// Moves `from`'s cart to `to` (a guest signing in), merging into `to`'s cart when they already have one.
    /// Returns the lines that could not join because `to`'s cart is in another currency.
    async fn transfer_cart(&self, from: &Shopper, to: &Shopper) -> Vec<CartLine>;
}

/// Delivery & payment options at checkout, plus the admin delivery / bank settings.
#[async_trait]
pub trait CheckoutOptionsService: Send + Sync {
    /// Active pickup locations (free) followed by the active couriers of `currency`, priced.
    async fn available_delivery_options(
        &self,
        currency: Currency,
        items_net_subtotal: Money,
        total_weight_grams: Option<Decimal>,
        free_delivery_promo: bool,
    ) -> Vec<DeliveryOptionQuote>;

    /// Fails with `DeliveryOptionNotFound` / `DeliveryOptionUnavailable`.
    async fn resolve_delivery(
        &self,
        choice: &DeliveryOptionChoice,
        currency: Currency,
        items_net_subtotal: Money,
        total_weight_grams: Option<Decimal>,
        free_delivery_promo: bool,
    ) -> Result<DeliverySelection, OrderError>;

    /// Always `[BankTransferQR, Card, InvoiceOnAccount]`, with availability.
    async fn available_payment_options(
        &self,
        invoice_approved: bool,
        card_enabled: bool,
    ) -> Vec<PaymentOption>;

    /// Bank transfer: the currency's bank account (or the built-in fallback) and an SPD QR payload; card: pending;
    /// invoice: due in `invoice_due_days` (default 14).
    async fn generate_payment_instructions(
        &self,
        order_number: &OrderNumber,
        method: PaymentMethod,
        grand_total_gross: Money,
        currency: Currency,
        invoice_due_days: Option<i32>,
    ) -> PaymentInstructions;

    // ── Admin delivery & payment configuration ──
    async fn list_all_pickup_locations(&self) -> Vec<ShopPickupLocation>;
    async fn upsert_pickup_location(&self, loc: ShopPickupLocation) -> ShopPickupLocation;
    async fn delete_pickup_location(&self, id: &DeliveryOptionId);
    async fn list_all_courier_options(&self) -> Vec<CourierServiceOption>;
    async fn upsert_courier_option(&self, opt: CourierServiceOption) -> CourierServiceOption;
    async fn delete_courier_option(&self, id: &DeliveryOptionId, currency: Currency);
    async fn list_bank_accounts(&self) -> BTreeMap<Currency, BankAccountConfig>;
    async fn upsert_bank_account(
        &self,
        currency: Currency,
        config: BankAccountConfig,
    ) -> BankAccountConfig;
}

/// Order placement, the customer-facing order operations and staff order intake. Every status / payment change
/// publishes `OrderStatusChanged` / `OrderPaymentStatusChanged` (+ `OrderConfirmed` on reaching `Confirmed`).
#[async_trait]
pub trait OrderService: Send + Sync {
    /// Publishes `OrderPlaced` (+ `OrderConfirmed` for approved invoice orders). Guest orders (no customer id) get a
    /// fresh random `access_key`.
    async fn place_order(&self, cmd: PlaceOrderCmd) -> Result<OrderView, OrderError>;
    async fn confirm_payment(
        &self,
        order_id: &OrderId,
        reference: Option<String>,
    ) -> Result<OrderView, OrderError>;
    async fn mark_in_production(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;
    async fn mark_ready_for_dispatch(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;
    async fn mark_dispatched(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;
    async fn complete(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;
    async fn cancel(
        &self,
        order_id: &OrderId,
        reason: NonEmptyString,
    ) -> Result<OrderView, OrderError>;
    /// Fails only with `OrderNotFound`.
    async fn get_order(&self, order_id: &OrderId) -> Result<OrderView, OrderError>;

    /// The guest order opened by `key` (its e-mailed link); `OrderLinkNotFound` otherwise.
    async fn get_order_by_access_key(&self, key: &OrderAccessKey) -> Result<OrderView, OrderError>;

    /// Links the guest order opened by `key` to an existing customer account and revokes its bearer link. Fails with
    /// `OrderLinkNotFound` when `key` does not match an unlinked guest order.
    async fn link_guest_order_to_customer(
        &self,
        key: &OrderAccessKey,
        customer_id: &CustomerId,
        actor: OrderActor,
    ) -> Result<OrderView, OrderError>;

    /// Newest first.
    async fn list_orders_by_customer(&self, customer_id: &CustomerId) -> Vec<OrderView>;

    // ── Staff order intake & manual stage management ──
    /// Newest first (`placed_at` desc, then id desc).
    async fn list_orders(&self, filter: &OrderFilter) -> Vec<OrderView>;
    async fn accept_order(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        note: Option<String>,
    ) -> Result<OrderView, OrderError>;
    async fn put_on_hold(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        reason: NonEmptyString,
    ) -> Result<OrderView, OrderError>;
    async fn resume_from_hold(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        note: Option<String>,
    ) -> Result<OrderView, OrderError>;
    /// `Accepted` → `accept_order`, `OnHold` → `put_on_hold`, `Cancelled` → `cancel_by_staff`, anything else a plain
    /// transition by the employee.
    async fn advance_stage(
        &self,
        order_id: &OrderId,
        target: OrderStatus,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        note: Option<String>,
    ) -> Result<OrderView, OrderError>;
    async fn confirm_payment_by_staff(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        reference: Option<String>,
    ) -> Result<OrderView, OrderError>;
    async fn mark_payment_status(
        &self,
        order_id: &OrderId,
        status: PaymentStatus,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        reference: Option<String>,
    ) -> Result<OrderView, OrderError>;
    async fn edit_order_line(
        &self,
        cmd: EditOrderLineCmd,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
    ) -> Result<OrderView, OrderError>;
    async fn cancel_by_staff(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        reason: NonEmptyString,
    ) -> Result<OrderView, OrderError>;
    async fn add_internal_note(
        &self,
        order_id: &OrderId,
        by: &EmployeeId,
        by_name: Option<NonEmptyString>,
        text: NonEmptyString,
    ) -> Result<OrderView, OrderError>;
    /// `OrderLineNotFound(order, "index-<n>")` when `line_index` is out of range.
    async fn attach_artwork(
        &self,
        order_id: &OrderId,
        line_index: i32,
        component_key: ComponentKey,
        artwork_id: ArtworkId,
    ) -> Result<OrderView, OrderError>;

    /// Customer edits a line's production instructions; allowed only while artwork uploads are open
    /// (`OrderStatus::allows_customer_artwork_upload`, else `ProductionNoteLocked`). The change is recorded in the
    /// status history.
    async fn update_line_production_note(
        &self,
        order_id: &OrderId,
        line_id: &OrderLineId,
        note: Option<String>,
        actor: OrderActor,
    ) -> Result<OrderView, OrderError>;
}

/// The three ordering services built over one adapter family (in-memory or PostgreSQL).
#[derive(Clone)]
pub struct OrderingServices {
    pub carts: Arc<dyn CartService>,
    pub checkout_options: Arc<dyn CheckoutOptionsService>,
    pub orders: Arc<dyn OrderService>,
}
