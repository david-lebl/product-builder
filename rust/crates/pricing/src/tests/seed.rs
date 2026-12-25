//! The pricing seed exported from Scala (`rust/crates/seed/data/*.json`), loaded directly (no `mp-seed` dep).

use mp_shared::Currency;
use serde::de::DeserializeOwned;

use crate::models::*;

pub(crate) fn load<T: DeserializeOwned>(file: &str) -> T {
    let path = format!("{}/../seed/data/{file}", env!("CARGO_MANIFEST_DIR"));
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{path}: {e}"));
    serde_json::from_str(&text).unwrap_or_else(|e| panic!("{path}: {e}"))
}

fn by_currency(file: &str, currency: Currency) -> Pricelist {
    load::<Vec<Pricelist>>(file)
        .into_iter()
        .find(|p| p.currency == currency)
        .expect("pricelist")
}

/// Scala `SamplePricelist.pricelistCzk` (per-unit CZK).
pub(crate) fn pricelist_czk() -> Pricelist {
    by_currency("pricelists-unit-czk.json", Currency::CZK)
}

/// Scala `SamplePricelist.pricelistCzkSheet` (SRA3 sheet CZK).
pub(crate) fn pricelist_czk_sheet() -> Pricelist {
    by_currency("pricelists-sheet-czk.json", Currency::CZK)
}

pub(crate) fn pricelist_usd() -> Pricelist {
    by_currency("pricelists-sheet-czk.json", Currency::USD)
}

pub(crate) fn agreements() -> Vec<CustomerPriceAgreement> {
    load("agreements.json")
}

pub(crate) fn promo_codes() -> Vec<PromoCode> {
    load("promo-codes.json")
}

/// `[costSheetUsd, costSheetCzk]`.
pub(crate) fn cost_sheets() -> Vec<ProductionCostSheet> {
    load("cost-sheets.json")
}
