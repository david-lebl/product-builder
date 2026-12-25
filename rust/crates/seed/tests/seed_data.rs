//! Every seed file decodes into the context types, re-encodes to the same JSON the Scala exporter wrote, and holds
//! what the Scala `apps/runtime/seed` sources declare.

use mp_manufacturing::FinishingOperation;
use mp_seed::ids;
use mp_shared::{Currency, ManufacturingSpeed};
use pretty_assertions::assert_eq;
use serde::Serialize;
use serde_json::Value;

fn file_json(file: &str) -> Value {
    let path = format!("{}/data/{file}", env!("CARGO_MANIFEST_DIR"));
    serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap()
}

fn assert_reencodes<T: Serialize>(value: &T, file: &str) {
    assert_eq!(
        serde_json::to_value(value).unwrap(),
        file_json(file),
        "{file}"
    );
}

#[test]
fn every_file_decodes_and_reencodes_identically() {
    assert_reencodes(&mp_seed::catalog(), "catalog.json");
    assert_reencodes(&mp_seed::ruleset(), "ruleset.json");
    assert_reencodes(
        &mp_seed::default_pricelists(true),
        "pricelists-sheet-czk.json",
    );
    assert_reencodes(
        &mp_seed::default_pricelists(false),
        "pricelists-unit-czk.json",
    );
    assert_reencodes(&mp_seed::agreements(), "agreements.json");
    assert_reencodes(&mp_seed::promo_codes(), "promo-codes.json");
    assert_reencodes(&mp_seed::cost_sheets(), "cost-sheets.json");
    assert_reencodes(&mp_seed::speed_policies(), "speed-policies.json");
}

#[test]
fn every_data_file_is_exposed() {
    let exposed = [
        "agreements.json",
        "catalog.json",
        "cost-sheets.json",
        "pricelists-sheet-czk.json",
        "pricelists-unit-czk.json",
        "promo-codes.json",
        "ruleset.json",
        "speed-policies.json",
    ];
    let dir = format!("{}/data", env!("CARGO_MANIFEST_DIR"));
    for entry in std::fs::read_dir(dir).unwrap() {
        let name = entry.unwrap().file_name().to_string_lossy().into_owned();
        assert!(
            exposed.contains(&name.as_str()),
            "seed file {name} is not exposed"
        );
    }
}

#[test]
fn catalog_matches_sample_catalog() {
    let catalog = mp_seed::catalog();
    assert_eq!(catalog.version.value(), "2026.1");
    assert_eq!(catalog.categories.len(), 15);
    assert_eq!(catalog.materials.len(), 50); // "Material IDs (50)"
    assert_eq!(catalog.finishes.len(), 29);
    assert_eq!(catalog.printing_methods.len(), 9);
    assert_eq!(catalog.showcases.len(), 15);
    let presets: usize = catalog.categories.values().map(|c| c.presets.len()).sum();
    assert!(presets >= 20, "{presets} presets");
    // every well-known id exists in the catalog
    for id in [
        ids::business_cards(),
        ids::flyers(),
        ids::brochures(),
        ids::banners(),
        ids::packaging(),
        ids::booklets(),
        ids::calendars(),
        ids::postcards(),
        ids::stickers(),
        ids::roll_ups(),
        ids::tshirts(),
        ids::eco_bags(),
        ids::pin_badges(),
        ids::cups(),
        ids::free(),
    ] {
        assert!(catalog.categories.contains_key(&id), "{id}");
    }
    for id in [
        ids::coated300gsm(),
        ids::coated_glossy170gsm(),
        ids::pvc510g(),
        ids::glass_mug(),
        ids::roll_up_stand_premium(),
    ] {
        assert!(catalog.materials.contains_key(&id), "{id}");
    }
    for id in [
        ids::digital(),
        ids::offset(),
        ids::solvent_inkjet(),
        ids::sublimation(),
    ] {
        assert!(catalog.printing_methods.contains_key(&id), "{id}");
    }
    for id in [
        ids::matte_lamination(),
        ids::grommets(),
        ids::gum_rope(),
        ids::reinforced_handles(),
    ] {
        assert!(catalog.finishes.contains_key(&id), "{id}");
    }
}

#[test]
fn ruleset_matches_sample_rules() {
    let ruleset = mp_seed::ruleset();
    assert_eq!(ruleset.rules.len(), 40);
    assert_eq!(
        ruleset.version.value(),
        file_json("ruleset.json")["version"]
    );
}

#[test]
fn pricelists_match_sample_pricelist() {
    let ids_of = |pls: Vec<mp_pricing::Pricelist>| {
        pls.into_iter()
            .map(|p| (p.id.value().to_string(), p.currency))
            .collect::<Vec<_>>()
    };
    assert_eq!(
        ids_of(mp_seed::default_pricelists(true)),
        vec![
            (ids::PRICELIST_USD.to_string(), Currency::USD),
            (ids::PRICELIST_CZK_SHEET.to_string(), Currency::CZK)
        ]
    );
    assert_eq!(
        ids_of(mp_seed::default_pricelists(false)),
        vec![
            (ids::PRICELIST_USD.to_string(), Currency::USD),
            (ids::PRICELIST_CZK.to_string(), Currency::CZK)
        ]
    );
    assert_eq!(mp_seed::pricelist_usd().currency, Currency::USD);
    assert_eq!(mp_seed::pricelist_czk().id.value(), ids::PRICELIST_CZK);
    assert_eq!(
        mp_seed::pricelist_czk_sheet().id.value(),
        ids::PRICELIST_CZK_SHEET
    );
    assert!(mp_seed::pricelist_czk_sheet().entries.len() > 50);
}

#[test]
fn pricing_data_matches_sample_pricing_data() {
    assert_eq!(mp_seed::agreements().len(), 20);
    let promos = mp_seed::promo_codes();
    assert_eq!(promos.len(), 21);
    for code in [
        "SAVE5",
        "SAVE10",
        "WELCOME20",
        "FLAT100",
        "VIP25",
        "OLDCODE",
        "UPCOMING",
        "USED100",
        "DISABLED",
        "CARDS10",
    ] {
        assert!(
            promos.iter().any(|p| p.code.value() == code),
            "promo {code} missing"
        );
    }
    let sheets = mp_seed::cost_sheets();
    assert_eq!(
        sheets.iter().map(|s| s.currency).collect::<Vec<_>>(),
        vec![Currency::USD, Currency::CZK]
    );
    assert_eq!(mp_seed::cost_sheet_usd().currency, Currency::USD);
    assert_eq!(mp_seed::cost_sheet_czk().currency, Currency::CZK);
}

#[test]
fn speed_policies_match_sample_speed_policies() {
    let policies = mp_seed::speed_policies();
    assert_eq!(policies.len(), 10);
    assert!(
        policies
            .iter()
            .all(|p| p.speed == ManufacturingSpeed::Express && p.enabled)
    );
    let cards = &policies[0];
    assert_eq!(cards.category_id, ids::business_cards());
    assert_eq!(cards.max_quantity, Some(2000));
    assert!(
        cards
            .blocked_finish_ops
            .contains(&FinishingOperation::EmbossingOrFoil)
    );
    let large: Vec<_> = policies
        .iter()
        .filter(|p| p.max_quantity == Some(500))
        .map(|p| p.category_id.clone())
        .collect();
    assert_eq!(
        large,
        vec![ids::banners(), ids::roll_ups(), ids::packaging()]
    );
}
