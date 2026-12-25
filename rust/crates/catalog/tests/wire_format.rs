//! Wire compatibility with the Scala codecs (`modules/json/CatalogCodecs.scala`): every golden fixture in
//! `rust/fixtures/catalog/` round-trips (in order — sets keep their Scala order), every `CatalogError` message
//! matches, and the exported seed documents decode and re-encode identically.

use mp_catalog::*;
use mp_shared::testing::{json_diff, read_fixture, roundtrip_value};
use pretty_assertions::assert_eq;
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::Value;

/// Each element of the fixture array round-trips as `T` (order-sensitive comparison).
fn check<T: Serialize + DeserializeOwned>(rel: &str) {
    let Value::Array(samples) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
    assert!(!samples.is_empty(), "{rel} is empty");
    for (i, sample) in samples.iter().enumerate() {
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
        let back = roundtrip_value::<CatalogError>(value);
        assert!(
            json_diff(value, &back, false).is_empty(),
            "{rel}[{i}] does not round-trip"
        );
        let decoded: CatalogError = serde_json::from_value(value.clone()).unwrap();
        assert_eq!(
            decoded.message(),
            item["message"].as_str().unwrap(),
            "{rel}[{i}] message"
        );
        assert_eq!(decoded.to_string(), decoded.message());
    }
}

/// Round-trips the fixture named after a Scala type; `false` = no mapping.
fn roundtrip(name: &str, rel: &str) -> bool {
    match name {
        "BindingMethod" => check::<BindingMethod>(rel),
        "BindingPredicate" => check::<BindingPredicate>(rel),
        "CatalogError" => check::<CatalogError>(rel),
        "CatalogError.messages" => check_messages(rel),
        "CatalogGroup" => check::<CatalogGroup>(rel),
        "CompatibilityRule" => check::<CompatibilityRule>(rel),
        "CompatibilityRuleset" => check::<CompatibilityRuleset>(rel),
        "ComponentPredicate" => check::<ComponentPredicate>(rel),
        "ComponentPreset" => check::<ComponentPreset>(rel),
        "ComponentSelection" => check::<ComponentSelection>(rel),
        "ComponentTemplate" => check::<ComponentTemplate>(rel),
        "ComponentWeight" => check::<ComponentWeight>(rel),
        "ConfigPredicate" => check::<ConfigPredicate>(rel),
        "ConfigurationId" => check::<ConfigurationId>(rel),
        "ConfigurationResult" => check::<ConfigurationResult>(rel),
        "ConfigureProductCmd" => check::<ConfigureProductCmd>(rel),
        "ConfiguredComponent" => check::<ConfiguredComponent>(rel),
        "ConfiguredProduct" => check::<ConfiguredProduct>(rel),
        "DeliveryFormat" => check::<DeliveryFormat>(rel),
        "DimensionPredicate" => check::<DimensionPredicate>(rel),
        "Finish" => check::<Finish>(rel),
        "FinishCategory" => check::<FinishCategory>(rel),
        "FinishParamSchema" => check::<FinishParamSchema>(rel),
        "FinishParams" => check::<FinishParams>(rel),
        "FinishSide" => check::<FinishSide>(rel),
        "FinishSidePolicy" => check::<FinishSidePolicy>(rel),
        "FinishType" => check::<FinishType>(rel),
        "FoilColor" => check::<FoilColor>(rel),
        "FoldPredicate" => check::<FoldPredicate>(rel),
        "FoldType" => check::<FoldType>(rel),
        "ImpositionResult" => check::<ImpositionResult>(rel),
        "Material" => check::<Material>(rel),
        "MaterialFamily" => check::<MaterialFamily>(rel),
        "MaterialProperty" => check::<MaterialProperty>(rel),
        "MaterialWeight" => check::<MaterialWeight>(rel),
        "MediaFormat" => check::<MediaFormat>(rel),
        "Orientation" => check::<Orientation>(rel),
        "PresetId" => check::<PresetId>(rel),
        "PrintingMethod" => check::<PrintingMethod>(rel),
        "PrintingProcessType" => check::<PrintingProcessType>(rel),
        "ProcessInk" => check::<ProcessInk>(rel),
        "ProductCatalog" => check::<ProductCatalog>(rel),
        "ProductCategory" => check::<ProductCategory>(rel),
        "ProductDimensions" => check::<ProductDimensions>(rel),
        "ProductSpecs" => check::<ProductSpecs>(rel),
        "QuantityPredicate" => check::<QuantityPredicate>(rel),
        "RuleId" => check::<RuleId>(rel),
        "RuleScope" => check::<RuleScope>(rel),
        "RuleSeverity" => check::<RuleSeverity>(rel),
        "ShowcaseListing" => check::<ShowcaseListing>(rel),
        "SpecialInk" => check::<SpecialInk>(rel),
        "SurfaceCoating" => check::<SurfaceCoating>(rel),
        _ => return false,
    }
    true
}

#[test]
fn every_catalog_fixture_round_trips() {
    let dir = mp_shared::testing::fixture_path("catalog");
    let mut entries: Vec<_> = std::fs::read_dir(&dir)
        .unwrap_or_else(|e| panic!("{}: {e}", dir.display()))
        .map(|e| e.unwrap().path())
        .filter(|p| p.extension().and_then(|e| e.to_str()) == Some("json"))
        .collect();
    entries.sort();
    let mut unknown = Vec::new();
    let mut checked = 0;
    for path in entries {
        let name = path.file_stem().unwrap().to_str().unwrap().to_string();
        let rel = format!("catalog/{}", path.file_name().unwrap().to_str().unwrap());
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
    assert_eq!(checked, 52);
}

fn seed(file: &str) -> Value {
    let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../seed/data")
        .join(file);
    serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap()
}

#[test]
fn seed_catalog_and_ruleset_decode_and_re_encode_identically() {
    for (file, back) in [
        (
            "catalog.json",
            roundtrip_value::<ProductCatalog>(&seed("catalog.json")),
        ),
        (
            "ruleset.json",
            roundtrip_value::<CompatibilityRuleset>(&seed("ruleset.json")),
        ),
    ] {
        let original = seed(file);
        let diffs = json_diff(&original, &back, false);
        assert!(diffs.is_empty(), "{file}:\n  {}", diffs.join("\n  "));
        // Byte-level order is kept too (maps & sets in Scala's iteration order).
        assert_eq!(
            serde_json::to_string(&original).unwrap(),
            serde_json::to_string(&back).unwrap()
        );
    }
}

#[test]
fn finish_parameter_limits_map_is_a_json_object_keyed_by_finish_type() {
    let mut m = IndexMap::new();
    m.insert(FinishType::Scoring, rust_decimal::Decimal::from(4));
    assert_eq!(serde_json::to_string(&m).unwrap(), r#"{"Scoring":"4"}"#);
}
