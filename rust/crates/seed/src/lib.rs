//! `mp-seed` — Rust port of `apps/runtime/seed`: the bootstrap catalog, compatibility rules, pricelists, customer
//! agreements, promo codes, production cost sheets and manufacturing speed policies shared by every runtime
//! (production included).
//!
//! The values are **not** rebuilt in Rust: they are the JSON the Scala exporter wrote from the Scala objects
//! (`rust/crates/seed/data/*.json`, see `rust/fixtures/README.md`), embedded with `include_str!` and decoded once
//! with the context crates' serde types. Every accessor returns an owned copy.

use std::sync::LazyLock;

use mp_catalog::{CompatibilityRuleset, ProductCatalog};
use mp_manufacturing::SpeedAvailabilityPolicy;
use mp_pricing::{CustomerPriceAgreement, Pricelist, ProductionCostSheet, PromoCode};
use mp_shared::Currency;
use serde::de::DeserializeOwned;

pub mod ids;

fn decode<T: DeserializeOwned>(file: &str, json: &str) -> T {
    serde_json::from_str(json).unwrap_or_else(|e| panic!("seed data {file} does not decode: {e}"))
}

macro_rules! seed_file {
    ($name:ident: $ty:ty = $file:literal) => {
        static $name: LazyLock<$ty> =
            LazyLock::new(|| decode($file, include_str!(concat!("../data/", $file))));
    };
}

seed_file!(CATALOG: ProductCatalog = "catalog.json");
seed_file!(RULESET: CompatibilityRuleset = "ruleset.json");
seed_file!(PRICELISTS_SHEET_CZK: Vec<Pricelist> = "pricelists-sheet-czk.json");
seed_file!(PRICELISTS_UNIT_CZK: Vec<Pricelist> = "pricelists-unit-czk.json");
seed_file!(AGREEMENTS: Vec<CustomerPriceAgreement> = "agreements.json");
seed_file!(PROMO_CODES: Vec<PromoCode> = "promo-codes.json");
seed_file!(COST_SHEETS: Vec<ProductionCostSheet> = "cost-sheets.json");
seed_file!(SPEED_POLICIES: Vec<SpeedAvailabilityPolicy> = "speed-policies.json");

/// `SampleCatalog.catalog`: 15 categories, 50 materials, 29 finishes, 9 printing methods, 15 showcases
/// (version `2026.1`).
pub fn catalog() -> ProductCatalog {
    CATALOG.clone()
}

/// `SampleRules.ruleset`: 40 compatibility rules.
pub fn ruleset() -> CompatibilityRuleset {
    RULESET.clone()
}

/// `SamplePricelist.defaultPricelists(useSheetCzk).values.toList`: the USD pricelist plus the CZK one — the SRA3
/// press-sheet pricelist (`pl-czk-sheet`, the default of production and the showcase) when `use_sheet_czk`, else
/// the unit/area one (`pl-czk-unit`). Order as Scala iterates the map (USD first).
pub fn default_pricelists(use_sheet_czk: bool) -> Vec<Pricelist> {
    if use_sheet_czk {
        PRICELISTS_SHEET_CZK.clone()
    } else {
        PRICELISTS_UNIT_CZK.clone()
    }
}

fn pricelist(id: &str) -> Pricelist {
    PRICELISTS_SHEET_CZK
        .iter()
        .chain(PRICELISTS_UNIT_CZK.iter())
        .find(|p| p.id.value() == id)
        .cloned()
        .unwrap_or_else(|| panic!("seed pricelist {id} missing"))
}

/// `SamplePricelist.pricelistUsd` (`pl-usd-standard`, USD, 0 % tax).
pub fn pricelist_usd() -> Pricelist {
    pricelist(ids::PRICELIST_USD)
}

/// `SamplePricelist.pricelistCzk` (`pl-czk-unit`, CZK unit/area pricing, 21 % VAT).
pub fn pricelist_czk() -> Pricelist {
    pricelist(ids::PRICELIST_CZK)
}

/// `SamplePricelist.pricelistCzkSheet` (`pl-czk-sheet`, CZK SRA3 press-sheet pricing, 21 % VAT).
pub fn pricelist_czk_sheet() -> Pricelist {
    pricelist(ids::PRICELIST_CZK_SHEET)
}

/// `SampleAgreements.all`: 20 B2B customer price agreements (CZK and USD for each customer / tier).
pub fn agreements() -> Vec<CustomerPriceAgreement> {
    AGREEMENTS.clone()
}

/// `SamplePromoCodes.all`: 21 promo codes (incl. the expired / future / exhausted / inactive / restricted ones the
/// specs use).
pub fn promo_codes() -> Vec<PromoCode> {
    PROMO_CODES.clone()
}

/// `List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk)`.
pub fn cost_sheets() -> Vec<ProductionCostSheet> {
    COST_SHEETS.clone()
}

fn cost_sheet(currency: Currency) -> ProductionCostSheet {
    COST_SHEETS
        .iter()
        .find(|s| s.currency == currency)
        .cloned()
        .unwrap_or_else(|| panic!("seed cost sheet {currency} missing"))
}

/// `SampleCostSheets.costSheetUsd`.
pub fn cost_sheet_usd() -> ProductionCostSheet {
    cost_sheet(Currency::USD)
}

/// `SampleCostSheets.costSheetCzk`.
pub fn cost_sheet_czk() -> ProductionCostSheet {
    cost_sheet(Currency::CZK)
}

/// `SampleSpeedPolicies.all`: Express availability per bootstrap category (→ `mp_manufacturing::memory::service`
/// / the Postgres manufacturing adapter).
pub fn speed_policies() -> Vec<SpeedAvailabilityPolicy> {
    SPEED_POLICIES.clone()
}
