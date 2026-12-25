//! Delivery catalog & checkout option models (Scala `OrderingApi.scala`, "Delivery Catalog & Checkout Option
//! Models").

use rust_decimal::Decimal;
use serde::{Deserialize, Serialize};

use mp_shared::{Address, Currency, LocalizedString, Money, NonEmptyString, TaxRate};

use crate::ids::DeliveryOptionId;
use crate::order::PaymentMethod;

fn yes() -> bool {
    true
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ShopPickupLocation {
    pub id: DeliveryOptionId,
    pub name: LocalizedString,
    pub address: LocalizedString,
    pub opening_hours: Option<LocalizedString>,
    #[serde(default = "yes")]
    pub is_active: bool,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CourierServiceOption {
    pub id: DeliveryOptionId,
    pub name: LocalizedString,
    pub estimated_delivery: LocalizedString,
    pub fee_net: Money,
    pub currency: Currency,
    pub tax_rate: TaxRate,
    pub free_shipping_threshold_net: Option<Money>,
    pub max_weight_grams: Option<Decimal>,
    #[serde(default = "yes")]
    pub is_active: bool,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BankAccountConfig {
    pub iban: NonEmptyString,
    pub bic: Option<NonEmptyString>,
    pub account_holder: NonEmptyString,
}

/// Customer's selection during checkout — the server resolves the authoritative shipping fee from this.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum DeliveryOptionChoice {
    ShopPickup {
        location_id: DeliveryOptionId,
    },
    Courier {
        service_id: DeliveryOptionId,
        shipping_address: Address,
    },
}

/// Priced and eligibility-evaluated delivery option presented to the storefront UI.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeliveryOptionQuote {
    pub id: DeliveryOptionId,
    pub is_pickup: bool,
    pub name: LocalizedString,
    pub description: LocalizedString,
    pub fee_net: Money,
    pub tax_rate: TaxRate,
    pub fee_gross: Money,
    pub currency: Currency,
    pub free_shipping_applied: bool,
    pub available: bool,
    pub unavailable_reason: Option<String>,
}

/// Eligibility-evaluated payment option presented to the storefront UI.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PaymentOption {
    pub method: PaymentMethod,
    pub available: bool,
    pub unavailable_reason: Option<String>,
}

/// Actionable payment details returned after order placement.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
#[allow(clippy::upper_case_acronyms)]
pub enum PaymentInstructions {
    BankTransferQR {
        iban: NonEmptyString,
        #[serde(default)]
        bic: Option<NonEmptyString>,
        account_holder: NonEmptyString,
        variable_symbol: NonEmptyString,
        amount: Money,
        currency: Currency,
        qr_payload: String,
    },
    CardPending {
        #[serde(default)]
        checkout_url: Option<String>,
        message: String,
    },
    InvoiceScheduled {
        due_days: i32,
        invoice_reference: NonEmptyString,
    },
}
