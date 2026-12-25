//! Wire compatibility: every golden fixture of `rust/fixtures/design/` (exported by the Scala codecs) decodes into
//! the Rust type and re-encodes to the same JSON; `DesignError.messages.json` is checked against `message()`.

use mp_design::*;
use mp_shared::testing::{json_diff, read_fixture, roundtrip_value};
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::Value;

fn check<T: Serialize + DeserializeOwned>(rel: &str) -> usize {
    let Value::Array(samples) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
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
    samples.len()
}

fn check_messages(rel: &str) -> usize {
    let Value::Array(items) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
    for (i, item) in items.iter().enumerate() {
        let value = &item["value"];
        let back = roundtrip_value::<DesignError>(value);
        assert!(
            json_diff(value, &back, false).is_empty(),
            "{rel}[{i}] does not round-trip"
        );
        let decoded: DesignError = serde_json::from_value(value.clone()).unwrap();
        pretty_assertions::assert_eq!(
            decoded.message(),
            item["message"].as_str().unwrap(),
            "{rel}[{i}] message"
        );
    }
    items.len()
}

fn roundtrip(name: &str, rel: &str) -> Option<usize> {
    Some(match name {
        "AssetId" => check::<AssetId>(rel),
        "AssetStorage" => check::<AssetStorage>(rel),
        "BindingEdge" => check::<BindingEdge>(rel),
        "BindingGuide" => check::<BindingGuide>(rel),
        "BorderFill" => check::<BorderFill>(rel),
        "CalendarSpec" => check::<CalendarSpec>(rel),
        "ClipartKind" => check::<ClipartKind>(rel),
        "CmykPreview" => check::<CmykPreview>(rel),
        "ColorProfile" => check::<ColorProfile>(rel),
        "ContourSource" => check::<ContourSource>(rel),
        "CutKind" => check::<CutKind>(rel),
        "CutRole" => check::<CutRole>(rel),
        "CutShape" => check::<CutShape>(rel),
        "CutSpec" => check::<CutSpec>(rel),
        "DesignAssetRecord" => check::<DesignAssetRecord>(rel),
        "DesignColor" => check::<DesignColor>(rel),
        "DesignDocument" => check::<DesignDocument>(rel),
        "DesignElement" => check::<DesignElement>(rel),
        "DesignError" => check::<DesignError>(rel),
        "DesignError.messages" => check_messages(rel),
        "DesignFormat" => check::<DesignFormat>(rel),
        "DesignPage" => check::<DesignPage>(rel),
        "DesignProductKind" => check::<DesignProductKind>(rel),
        "DesignProject" => check::<DesignProject>(rel),
        "DesignSnapshot" => check::<DesignSnapshot>(rel),
        "DesignStatus" => check::<DesignStatus>(rel),
        "DesignSummary" => check::<DesignSummary>(rel),
        "ElementContent" => check::<ElementContent>(rel),
        "ElementId" => check::<ElementId>(rel),
        "Fill" => check::<Fill>(rel),
        "HolidaySet" => check::<HolidaySet>(rel),
        "ImageAsset" => check::<ImageAsset>(rel),
        "ImageCrop" => check::<ImageCrop>(rel),
        "ImageFilter" => check::<ImageFilter>(rel),
        "ImageFit" => check::<ImageFit>(rel),
        "IssueKind" => check::<IssueKind>(rel),
        "IssueSeverity" => check::<IssueSeverity>(rel),
        "OutputPackaging" => check::<OutputPackaging>(rel),
        "PageId" => check::<PageId>(rel),
        "PagePolicy" => check::<PagePolicy>(rel),
        "PageRole" => check::<PageRole>(rel),
        "PathSegment" => check::<PathSegment>(rel),
        "PdfStandard" => check::<PdfStandard>(rel),
        "Placement" => check::<Placement>(rel),
        "Point" => check::<Point>(rel),
        "ProductBinding" => check::<ProductBinding>(rel),
        "ProductionFile" => check::<ProductionFile>(rel),
        "ProductionFileRole" => check::<ProductionFileRole>(rel),
        "ProductionMarks" => check::<ProductionMarks>(rel),
        "ProductionOutput" => check::<ProductionOutput>(rel),
        "ProductionOutputId" => check::<ProductionOutputId>(rel),
        "ProductionOutputStatus" => check::<ProductionOutputStatus>(rel),
        "ProductionProfile" => check::<ProductionProfile>(rel),
        "ProductionProfileId" => check::<ProductionProfileId>(rel),
        "RipProvider" => check::<RipProvider>(rel),
        "ShapeKind" => check::<ShapeKind>(rel),
        "SpecialInkRole" => check::<SpecialInkRole>(rel),
        "SpotLayerSpec" => check::<SpotLayerSpec>(rel),
        "Stroke" => check::<Stroke>(rel),
        "StrokeDash" => check::<StrokeDash>(rel),
        "TextHAlign" => check::<TextHAlign>(rel),
        "TextStyle" => check::<TextStyle>(rel),
        "TextVAlign" => check::<TextVAlign>(rel),
        "VectorContour" => check::<VectorContour>(rel),
        "VectorPath" => check::<VectorPath>(rel),
        "WeekStart" => check::<WeekStart>(rel),
        _ => return None,
    })
}

#[test]
fn every_design_fixture_round_trips() {
    let dir = mp_shared::testing::fixture_path("design");
    let mut entries: Vec<_> = std::fs::read_dir(&dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .collect();
    entries.sort();
    let mut files = 0;
    let mut unknown = Vec::new();
    for path in entries {
        if path.extension().and_then(|e| e.to_str()) != Some("json") {
            continue;
        }
        let name = path.file_stem().unwrap().to_str().unwrap().to_string();
        let rel = format!("design/{}", path.file_name().unwrap().to_str().unwrap());
        match roundtrip(&name, &rel) {
            Some(_) => files += 1,
            None => unknown.push(name),
        }
    }
    assert!(
        unknown.is_empty(),
        "fixtures without a Rust type: {unknown:?}"
    );
    assert_eq!(files, 66);
}

#[test]
fn production_profiles_match_the_scala_values() {
    let json = read_fixture("design/ProductionProfile.json");
    let expected: Vec<Value> = json.as_array().unwrap()[..6].to_vec();
    let actual: Vec<Value> = ProductionProfiles::all()
        .iter()
        .map(|p| serde_json::to_value(p).unwrap())
        .collect();
    for (e, a) in expected.iter().zip(&actual) {
        let diffs = json_diff(e, a, false);
        assert!(diffs.is_empty(), "{}:\n  {}", e["id"], diffs.join("\n  "));
    }
}

#[test]
fn doubles_are_written_with_a_fraction_and_colours_normalized() {
    let p = Placement::new(10.0, -3.0, 60.0, 0.25);
    assert_eq!(
        serde_json::to_string(&p).unwrap(),
        r#"{"x":10.0,"y":-3.0,"width":60.0,"height":0.25,"rotation":0.0}"#
    );
    let c: DesignColor = serde_json::from_str("\" #ABC \"").unwrap();
    assert_eq!(serde_json::to_string(&c).unwrap(), "\"#aabbcc\"");
    let err = serde_json::from_str::<DesignColor>("\"purple\"").unwrap_err();
    assert!(
        err.to_string()
            .starts_with("Invalid DesignColor: Invalid colour 'purple' (expected #rrggbb)")
    );
    assert_eq!(
        serde_json::to_string(&ProductionFileRole::Combined).unwrap(),
        "\"Combined\""
    );
    assert!(serde_json::from_str::<ElementId>("\"a b\"").is_err());
}
