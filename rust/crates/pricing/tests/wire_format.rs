//! Wire compatibility with `modules/json/PricingCodecs.scala`: every golden fixture in `rust/fixtures/pricing/`
//! and the pricing seed files in `rust/crates/seed/data/` decode and re-encode to the same JSON.

use mp_pricing::*;
use mp_shared::testing::{json_diff, read_fixture, roundtrip_value};
use pretty_assertions::assert_eq;
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::{Value, json};

/// Round-trips the fixture (an array of samples) as the type its file name names.
fn check<T: Serialize + DeserializeOwned>(rel: &str) {
    let Value::Array(items) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
    assert!(!items.is_empty(), "{rel} is empty");
    for (i, sample) in items.iter().enumerate() {
        let back = roundtrip_value::<T>(sample);
        let diffs = json_diff(sample, &back, false);
        assert!(
            diffs.is_empty(),
            "{rel}[{i}] as {}:\n  {}",
            std::any::type_name::<T>(),
            diffs.join("\n  ")
        );
    }
}

fn check_messages(rel: &str) {
    let Value::Array(items) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
    for (i, item) in items.iter().enumerate() {
        let value = &item["value"];
        let back = roundtrip_value::<PricingError>(value);
        assert!(
            json_diff(value, &back, false).is_empty(),
            "{rel}[{i}] round-trip"
        );
        let decoded: PricingError = serde_json::from_value(value.clone()).unwrap();
        assert_eq!(
            decoded.message(),
            item["message"].as_str().unwrap(),
            "{rel}[{i}]"
        );
        assert_eq!(decoded.to_string(), decoded.message());
    }
}

fn roundtrip(name: &str, rel: &str) -> bool {
    match name {
        "AgreementTarget" => check::<AgreementTarget>(rel),
        "AreaTier" => check::<AreaTier>(rel),
        "AreaTierBasis" => check::<AreaTierBasis>(rel),
        "ChargeKind" => check::<ChargeKind>(rel),
        "ChargePhase" => check::<ChargePhase>(rel),
        "ComponentQuote" => check::<ComponentQuote>(rel),
        "CustomerPriceAgreement" => check::<CustomerPriceAgreement>(rel),
        "DynamicPricingContext" => check::<DynamicPricingContext>(rel),
        "MarginAnalysis" => check::<MarginAnalysis>(rel),
        "MarginWarning" => check::<MarginWarning>(rel),
        "PriceEntryId" => check::<PriceEntryId>(rel),
        "PriceQuote" => check::<PriceQuote>(rel),
        "Pricelist" => check::<Pricelist>(rel),
        "PricingComponent" => check::<PricingComponent>(rel),
        "PricingError" => check::<PricingError>(rel),
        "PricingError.messages" => check_messages(rel),
        "PricingSubject" => check::<PricingSubject>(rel),
        "PricingTarget" => check::<PricingTarget>(rel),
        "ProductionCostSheet" => check::<ProductionCostSheet>(rel),
        "PromoBenefit" => check::<PromoBenefit>(rel),
        "PromoCode" => check::<PromoCode>(rel),
        "PromoLifecycleStatus" => check::<PromoLifecycleStatus>(rel),
        "RateModel" => check::<RateModel>(rel),
        "VolumeBasis" => check::<VolumeBasis>(rel),
        "VolumeTier" => check::<VolumeTier>(rel),
        _ => return false,
    }
    true
}

#[test]
fn every_pricing_fixture_round_trips() {
    let dir = mp_shared::testing::fixture_path("pricing");
    let mut entries: Vec<_> = std::fs::read_dir(&dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .collect();
    entries.sort();
    let mut checked = 0;
    let mut unknown = Vec::new();
    for path in entries {
        if path.extension().and_then(|e| e.to_str()) != Some("json") {
            continue;
        }
        let name = path.file_stem().unwrap().to_str().unwrap().to_string();
        let rel = format!("pricing/{}", path.file_name().unwrap().to_str().unwrap());
        if roundtrip(&name, &rel) {
            checked += 1;
        } else {
            unknown.push(name);
        }
    }
    assert!(
        unknown.is_empty(),
        "fixtures without a Rust type mapping: {unknown:?}"
    );
    assert_eq!(checked, 25);
}

fn seed_file(file: &str) -> Value {
    let path = format!("{}/../seed/data/{file}", env!("CARGO_MANIFEST_DIR"));
    serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap()
}

fn check_seed<T: Serialize + DeserializeOwned>(file: &str) {
    let json = seed_file(file);
    let back = roundtrip_value::<T>(&json);
    let diffs = json_diff(&json, &back, false);
    assert!(diffs.is_empty(), "{file}:\n  {}", diffs.join("\n  "));
}

#[test]
fn pricing_seed_files_decode_and_re_encode_identically() {
    check_seed::<Vec<Pricelist>>("pricelists-sheet-czk.json");
    check_seed::<Vec<Pricelist>>("pricelists-unit-czk.json");
    check_seed::<Vec<CustomerPriceAgreement>>("agreements.json");
    check_seed::<Vec<PromoCode>>("promo-codes.json");
    check_seed::<Vec<ProductionCostSheet>>("cost-sheets.json");
}

#[test]
fn defaults_apply_to_missing_fields_and_are_always_written() {
    let entry: PriceEntry = serde_json::from_value(json!({
        "id": "e1",
        "target": {"FinishRate": {"finishId": "fin-x"}},
        "rate": {"TieredArea": {"tiers": [{"minArea": "0", "ratePerSqM": "10"}]}}
    }))
    .unwrap();
    assert_eq!(
        serde_json::to_value(&entry).unwrap(),
        json!({
            "id": "e1",
            "target": {"FinishRate": {"finishId": "fin-x", "multiplyBySides": false}},
            "scope": {},
            "phase": "VariableDiscountable",
            "rate": {"TieredArea": {"tiers": [{"minArea": "0", "ratePerSqM": "10"}], "basis": "TotalJobArea"}}
        })
    );
    let ctx: DynamicPricingContext = serde_json::from_value(json!({})).unwrap();
    assert_eq!(ctx, DynamicPricingContext::default());
    assert_eq!(
        serde_json::to_value(&ctx).unwrap(),
        json!({"globalUtilisation": "0", "busyPeriods": [], "expressMultiplierCap": "2"})
    );
    let empty_tiers = serde_json::from_value::<RateModel>(json!({"TieredArea": {"tiers": []}}));
    assert!(empty_tiers.is_err(), "NonEmptyChunk refuses an empty array");
    let bare = serde_json::from_value::<PricingTarget>(json!("GuillotineCutting"));
    assert!(bare.is_err(), "wrapped sums refuse bare strings");
    assert_eq!(
        serde_json::to_value(PricingTarget::GuillotineCutting {}).unwrap(),
        json!({"GuillotineCutting": {}})
    );
}

#[test]
fn pricing_target_display_is_the_scala_to_string() {
    let t: PricingTarget = serde_json::from_value(json!(
        {"InkRate": {"printingMethodId": "pm-digital", "inkKey": {"frontNotation": "4", "backNotation": "0"}}}
    ))
    .unwrap();
    assert_eq!(t.to_string(), "InkRate(pm-digital,InkBillingKey(4,0))");
    assert_eq!(PricingTarget::VersionChange {}.to_string(), "VersionChange");
}
