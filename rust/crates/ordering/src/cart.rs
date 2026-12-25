//! Cart models (Scala `OrderingApi.scala`, "Cart Models").

use std::collections::BTreeMap;

use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use mp_shared::{
    ArtworkId, ComponentKey, Currency, CustomerId, ManufacturingSpeed, Money, Quantity, Shopper,
    VersionCount,
};

use crate::ids::OrderLineId;
use crate::order::OrderLine;
use crate::snapshot::{AppliedPromoSnapshot, LinePriceSnapshot, ProductSnapshot};

pub(crate) fn one() -> Quantity {
    Quantity::ONE
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CartLine {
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
    pub production_note: Option<String>,
}

impl CartLine {
    /// A line with the Scala defaults: no artworks, one copy, no weight, no production note.
    pub fn new(
        line_id: OrderLineId,
        product: ProductSnapshot,
        run_quantity: Quantity,
        version_count: VersionCount,
        speed: ManufacturingSpeed,
        price: LinePriceSnapshot,
    ) -> CartLine {
        CartLine {
            line_id,
            product,
            run_quantity,
            version_count,
            speed,
            price,
            artwork_ids: BTreeMap::new(),
            copies: Quantity::ONE,
            weight_grams: None,
            production_note: None,
        }
    }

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

    pub fn to_order_line(&self) -> OrderLine {
        OrderLine {
            line_id: self.line_id.clone(),
            product: self.product.clone(),
            run_quantity: self.run_quantity,
            version_count: self.version_count,
            speed: self.speed,
            price: self.price.clone(),
            artwork_ids: self.artwork_ids.clone(),
            copies: self.copies,
            weight_grams: self.weight_grams,
            spec_note: None,
            production_note: production_note::normalize(self.production_note.as_deref()),
        }
    }
}

/// Customer-authored, optional production instructions for one order line ("print the logo side first", "keep the
/// cut tight to the trim", …). A single current value — not a conversation: it is a spec input for
/// prepress/manufacturing, editable by the customer only until the order is accepted. (Scala `object ProductionNote`.)
pub mod production_note {
    pub const MAX_LENGTH: usize = 1000;

    /// Trims, maps blank to `None` and caps the length at [`MAX_LENGTH`] characters.
    pub fn normalize(raw: Option<&str>) -> Option<String> {
        raw.map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| s.chars().take(MAX_LENGTH).collect())
    }
}

/// A shopper's cart: each shopper has at most one, and it exists only while it has lines.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CartView {
    pub owner: Shopper,
    pub currency: Currency,
    #[serde(default)]
    pub lines: Vec<CartLine>,
    pub applied_promo: Option<AppliedPromoSnapshot>,
    pub lines_net_total: Money,
    pub promo_discount_net: Money,
    pub net_total: Money,
    pub tax_total: Money,
    pub gross_total: Money,
    pub total_weight_grams: Option<Decimal>,
}

impl CartView {
    pub fn applied_promo_code(&self) -> Option<&str> {
        self.applied_promo.as_ref().map(|p| p.code.value())
    }

    pub fn customer_id(&self) -> Option<&CustomerId> {
        self.owner.customer_id()
    }
}
