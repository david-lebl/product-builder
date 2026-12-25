//! Order models, commands (Scala `OrderingApi.scala`, "Order Models" and "Commands").

use std::collections::{BTreeMap, BTreeSet};
use std::fmt;

use rust_decimal::Decimal;
use serde::{Deserialize, Deserializer, Serialize, Serializer};

use mp_shared::time::Instant;
use mp_shared::{
    Address, ArtworkId, ComponentKey, Currency, CustomerId, CustomerSegment, EmailAddress,
    EmployeeId, Language, ManufacturingSpeed, Money, NonEmptyString, NonEmptyVec, OrderId,
    Quantity, TaxRate, VersionCount,
};

use crate::cart::one;
use crate::ids::{OrderAccessKey, OrderLineId, OrderNumber};
use crate::snapshot::{AppliedPromoSnapshot, LinePriceSnapshot, ProductSnapshot};

fn czech() -> Language {
    Language::Cs
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderCustomerSnapshot {
    pub customer_id: Option<CustomerId>,
    pub segment: CustomerSegment,
    pub full_name: NonEmptyString,
    pub email: EmailAddress,
    pub phone: Option<NonEmptyString>,
    pub company_name: Option<NonEmptyString>,
    pub company_reg_no: Option<NonEmptyString>,
    pub vat_id: Option<NonEmptyString>,
    /// The language the customer shopped in; customer e-mails about the order are written in it.
    #[serde(default = "czech")]
    pub language: Language,
}

impl OrderCustomerSnapshot {
    /// The Scala defaults: no phone / company details, language `Cs`.
    pub fn new(
        customer_id: Option<CustomerId>,
        segment: CustomerSegment,
        full_name: NonEmptyString,
        email: EmailAddress,
    ) -> OrderCustomerSnapshot {
        OrderCustomerSnapshot {
            customer_id,
            segment,
            full_name,
            email,
            phone: None,
            company_name: None,
            company_reg_no: None,
            vat_id: None,
            language: Language::Cs,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum DeliverySelection {
    ShopPickup {
        location_id: NonEmptyString,
    },
    Courier {
        service_id: NonEmptyString,
        shipping_address: Address,
        shipping_fee_net: Money,
        shipping_tax_rate: TaxRate,
    },
}

mp_shared::named_enum! {
    /// JSON: `"BankTransferQR"`, `"Card"`, `"InvoiceOnAccount"`.
    #[allow(clippy::upper_case_acronyms)]
    pub enum PaymentMethod { BankTransferQR, Card, InvoiceOnAccount }
}

mp_shared::named_enum! {
    pub enum PaymentStatus { Pending, Authorized, Confirmed, Failed, Refunded }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PaymentRecord {
    pub method: PaymentMethod,
    pub status: PaymentStatus,
    pub external_reference: Option<String>,
    pub confirmed_at: Option<Instant>,
}

impl PaymentRecord {
    pub fn new(method: PaymentMethod, status: PaymentStatus) -> PaymentRecord {
        PaymentRecord {
            method,
            status,
            external_reference: None,
            confirmed_at: None,
        }
    }
}

/// An order's lifecycle status. JSON: `{"Accepted": {}}`, `{"OnHold": {"reason": "…"}}` (a wrapped sum because of
/// `OnHold` / `Cancelled`). `Display` is the Scala `toString` (`Accepted`, `OnHold(Waiting for PDF)`), which the
/// [`OrderError`](crate::OrderError) messages embed.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum OrderStatus {
    Placed {},
    AwaitingPayment {},
    Confirmed {},
    Accepted {},
    InProduction {},
    ReadyForDispatch {},
    Dispatched {},
    Completed {},
    OnHold { reason: NonEmptyString },
    Cancelled { reason: NonEmptyString },
}

impl OrderStatus {
    pub fn kind(&self) -> OrderStatusKind {
        match self {
            OrderStatus::Placed {} => OrderStatusKind::Placed,
            OrderStatus::AwaitingPayment {} => OrderStatusKind::AwaitingPayment,
            OrderStatus::Confirmed {} => OrderStatusKind::Confirmed,
            OrderStatus::Accepted {} => OrderStatusKind::Accepted,
            OrderStatus::InProduction {} => OrderStatusKind::InProduction,
            OrderStatus::ReadyForDispatch {} => OrderStatusKind::ReadyForDispatch,
            OrderStatus::Dispatched {} => OrderStatusKind::Dispatched,
            OrderStatus::Completed {} => OrderStatusKind::Completed,
            OrderStatus::OnHold { .. } => OrderStatusKind::OnHold,
            OrderStatus::Cancelled { .. } => OrderStatusKind::Cancelled,
        }
    }

    pub fn on_hold(reason: NonEmptyString) -> OrderStatus {
        OrderStatus::OnHold { reason }
    }

    pub fn cancelled(reason: NonEmptyString) -> OrderStatus {
        OrderStatus::Cancelled { reason }
    }

    /// The `OnHold` / `Cancelled` reason.
    pub fn reason(&self) -> Option<&NonEmptyString> {
        match self {
            OrderStatus::OnHold { reason } | OrderStatus::Cancelled { reason } => Some(reason),
            _ => None,
        }
    }

    /// The status of `kind` (with `reason` for `OnHold` / `Cancelled`); `None` when such a status needs a reason
    /// and none was given.
    pub fn of_kind(kind: OrderStatusKind, reason: Option<NonEmptyString>) -> Option<OrderStatus> {
        Some(match kind {
            OrderStatusKind::Placed => OrderStatus::Placed {},
            OrderStatusKind::AwaitingPayment => OrderStatus::AwaitingPayment {},
            OrderStatusKind::Confirmed => OrderStatus::Confirmed {},
            OrderStatusKind::Accepted => OrderStatus::Accepted {},
            OrderStatusKind::InProduction => OrderStatus::InProduction {},
            OrderStatusKind::ReadyForDispatch => OrderStatus::ReadyForDispatch {},
            OrderStatusKind::Dispatched => OrderStatus::Dispatched {},
            OrderStatusKind::Completed => OrderStatus::Completed {},
            OrderStatusKind::OnHold => OrderStatus::OnHold { reason: reason? },
            OrderStatusKind::Cancelled => OrderStatus::Cancelled { reason: reason? },
        })
    }

    pub fn is_on_hold(&self) -> bool {
        matches!(self, OrderStatus::OnHold { .. })
    }

    pub fn is_cancelled(&self) -> bool {
        matches!(self, OrderStatus::Cancelled { .. })
    }

    pub fn is_terminal(&self) -> bool {
        matches!(
            self,
            OrderStatus::Completed {} | OrderStatus::Cancelled { .. }
        )
    }

    /// Customers may upload or replace print artwork freely while the order has not yet been accepted.
    pub fn allows_customer_artwork_upload(&self) -> bool {
        matches!(
            self,
            OrderStatus::Placed {} | OrderStatus::AwaitingPayment {} | OrderStatus::Confirmed {}
        )
    }
}

impl fmt::Display for OrderStatus {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            OrderStatus::OnHold { reason } => write!(f, "OnHold({reason})"),
            OrderStatus::Cancelled { reason } => write!(f, "Cancelled({reason})"),
            other => f.write_str(other.kind().name()),
        }
    }
}

mp_shared::named_enum! {
    pub enum OrderStatusKind {
        Placed, AwaitingPayment, Confirmed, Accepted, InProduction, ReadyForDispatch, Dispatched, Completed, OnHold,
        Cancelled
    }
}

/// Who caused a status change. JSON: `{"System": {}}`, `{"Customer": {"customerId"?: …, "name": …}}`,
/// `{"Employee": {"employeeId": …, "name"?: …}}`.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum OrderActor {
    System {},
    Customer {
        #[serde(default)]
        customer_id: Option<CustomerId>,
        name: NonEmptyString,
    },
    Employee {
        employee_id: EmployeeId,
        #[serde(default)]
        name: Option<NonEmptyString>,
    },
}

impl OrderActor {
    pub fn employee(employee_id: EmployeeId, name: Option<NonEmptyString>) -> OrderActor {
        OrderActor::Employee { employee_id, name }
    }

    pub fn customer(customer_id: Option<CustomerId>, name: NonEmptyString) -> OrderActor {
        OrderActor::Customer { customer_id, name }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderStatusEvent {
    pub from: Option<OrderStatus>,
    pub to: OrderStatus,
    pub actor: OrderActor,
    pub note: Option<String>,
    pub occurred_at: Instant,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderInternalNote {
    pub author_id: EmployeeId,
    pub author_name: Option<NonEmptyString>,
    pub text: NonEmptyString,
    pub created_at: Instant,
}

/// Staff order search (semantics: `OrderSearch` in the core). `Default` = no filter.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderFilter {
    /// A Scala `Set`.
    #[serde(default)]
    pub statuses: BTreeSet<OrderStatusKind>,
    pub payment_status: Option<PaymentStatus>,
    pub customer_id: Option<CustomerId>,
    pub query: Option<String>,
}

mp_shared::named_enum! {
    /// Production priority derived from the lines' speeds. JSON: the case name (Scala `enumByName`).
    pub enum OrderPriority { Urgent, Standard, Economy }
}

impl OrderPriority {
    pub fn rank(self) -> i32 {
        match self {
            OrderPriority::Urgent => 0,
            OrderPriority::Standard => 1,
            OrderPriority::Economy => 2,
        }
    }

    pub fn from_speed(speed: ManufacturingSpeed) -> OrderPriority {
        match speed {
            ManufacturingSpeed::Express => OrderPriority::Urgent,
            ManufacturingSpeed::Standard => OrderPriority::Standard,
            ManufacturingSpeed::Economy => OrderPriority::Economy,
        }
    }

    pub fn turnaround_hours(speed: ManufacturingSpeed) -> i64 {
        match speed {
            ManufacturingSpeed::Express => 24,
            ManufacturingSpeed::Standard => 72,
            ManufacturingSpeed::Economy => 120,
        }
    }

    pub fn for_lines(lines: &NonEmptyVec<OrderLine>) -> OrderPriority {
        lines
            .iter()
            .map(|l| OrderPriority::from_speed(l.speed))
            .min_by_key(|p| p.rank())
            .expect("non-empty lines")
    }

    pub fn deadline_for(placed_at: Instant, speed: ManufacturingSpeed) -> Instant {
        placed_at + chrono::Duration::seconds(OrderPriority::turnaround_hours(speed) * 3600)
    }

    pub fn order_deadline(placed_at: Instant, lines: &NonEmptyVec<OrderLine>) -> Instant {
        lines
            .iter()
            .map(|l| OrderPriority::deadline_for(placed_at, l.speed))
            .min()
            .expect("non-empty lines")
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderLine {
    pub line_id: OrderLineId,
    pub product: ProductSnapshot,
    pub run_quantity: Quantity,
    pub version_count: VersionCount,
    pub speed: ManufacturingSpeed,
    pub price: LinePriceSnapshot,
    #[serde(default)]
    pub artwork_ids: BTreeMap<ComponentKey, ArtworkId>,
    #[serde(default = "one")]
    pub copies: Quantity,
    pub weight_grams: Option<Decimal>,
    /// Internal specification note maintained by staff (not shown to the customer).
    pub spec_note: Option<String>,
    /// Customer's optional production instructions for this line (see [`production_note`](crate::production_note)).
    pub production_note: Option<String>,
}

impl OrderLine {
    pub fn line_net_total(&self) -> Money {
        (self.price.net_amount * Decimal::from(self.copies.value())).rounded()
    }

    pub fn line_tax_total(&self) -> Money {
        (self.price.tax_amount * Decimal::from(self.copies.value())).rounded()
    }

    pub fn line_gross_total(&self) -> Money {
        (self.price.gross_amount * Decimal::from(self.copies.value())).rounded()
    }

    pub fn total_weight_grams(&self) -> Option<Decimal> {
        self.weight_grams
            .map(|w| w * Decimal::from(self.copies.value()))
    }

    pub fn estimated_deadline(&self, placed_at: Instant) -> Instant {
        OrderPriority::deadline_for(placed_at, self.speed)
    }
}

fn zero() -> Money {
    Money::ZERO
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderTotals {
    pub lines_net_total: Money,
    pub shipping_net: Money,
    pub tax_total: Money,
    pub grand_total_gross: Money,
    pub currency: Currency,
    #[serde(default = "zero")]
    pub promo_discount_net: Money,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderView {
    pub id: OrderId,
    pub order_number: OrderNumber,
    pub customer: OrderCustomerSnapshot,
    pub billing_address: Address,
    pub delivery: DeliverySelection,
    pub payment: PaymentRecord,
    pub status: OrderStatus,
    pub lines: NonEmptyVec<OrderLine>,
    pub totals: OrderTotals,
    pub customer_note: Option<String>,
    pub placed_at: Instant,
    pub applied_promo: Option<AppliedPromoSnapshot>,
    #[serde(default)]
    pub status_history: Vec<OrderStatusEvent>,
    #[serde(default)]
    pub internal_notes: Vec<OrderInternalNote>,
    /// The secret of a guest order's link; `None` for customers' orders (see [`OrderAccessKey`]).
    pub access_key: Option<OrderAccessKey>,
}

impl OrderView {
    pub fn priority(&self) -> OrderPriority {
        OrderPriority::for_lines(&self.lines)
    }

    pub fn calculated_deadline(&self) -> Instant {
        OrderPriority::order_deadline(self.placed_at, &self.lines)
    }

    pub fn has_mixed_speeds(&self) -> bool {
        let speeds: BTreeSet<ManufacturingSpeed> = self.lines.iter().map(|l| l.speed).collect();
        speeds.len() > 1
    }

    pub fn is_paid(&self) -> bool {
        self.payment.status == PaymentStatus::Confirmed
    }
}

// ── Commands ─────────────────────────────────────────────────────────────────

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaceOrderCmd {
    pub order_id: OrderId,
    pub order_number: OrderNumber,
    pub customer: OrderCustomerSnapshot,
    pub billing_address: Address,
    pub delivery: DeliverySelection,
    pub payment_method: PaymentMethod,
    pub invoice_approved: bool,
    pub lines: NonEmptyVec<OrderLine>,
    pub customer_note: Option<String>,
    pub applied_promo: Option<AppliedPromoSnapshot>,
}

/// A staff edit of one order line; `None` fields keep the current value. `spec_note`: `None` keeps the note,
/// `Some(None)` clears it, `Some(Some(text))` sets it — on the wire the Scala `Option[Option[String]]` as a wrapped
/// sum: absent / `{"None": {}}` / `{"Some": {"value": "…"}}`.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EditOrderLineCmd {
    pub order_id: OrderId,
    pub line_id: OrderLineId,
    pub run_quantity: Option<Quantity>,
    pub copies: Option<Quantity>,
    pub speed: Option<ManufacturingSpeed>,
    #[serde(
        default,
        with = "wrapped_option",
        skip_serializing_if = "Option::is_none"
    )]
    pub spec_note: Option<Option<String>>,
}

impl EditOrderLineCmd {
    /// An edit changing nothing yet.
    pub fn new(order_id: OrderId, line_id: OrderLineId) -> EditOrderLineCmd {
        EditOrderLineCmd {
            order_id,
            line_id,
            run_quantity: None,
            copies: None,
            speed: None,
            spec_note: None,
        }
    }
}

/// serde for an outer `Option` (absent when `None`, see `skip_serializing_if`) around an inner `Option` written as
/// the wrapped sum `{"Some": {"value": v}}` / `{"None": {}}` (how jsoniter-scala derives a nested `Option`).
mod wrapped_option {
    use super::*;

    #[derive(Serialize, Deserialize)]
    enum Wrapped<T> {
        Some { value: T },
        None {},
    }

    pub fn serialize<S: Serializer, T: Serialize + Clone>(
        value: &Option<Option<T>>,
        s: S,
    ) -> Result<S::Ok, S::Error> {
        match value {
            Some(Some(v)) => Wrapped::Some { value: v.clone() }.serialize(s),
            Some(None) => Wrapped::<T>::None {}.serialize(s),
            None => s.serialize_none(),
        }
    }

    pub fn deserialize<'de, D: Deserializer<'de>, T: Deserialize<'de>>(
        d: D,
    ) -> Result<Option<Option<T>>, D::Error> {
        Ok(Some(match Wrapped::<T>::deserialize(d)? {
            Wrapped::Some { value } => Some(value),
            Wrapped::None {} => None,
        }))
    }
}
