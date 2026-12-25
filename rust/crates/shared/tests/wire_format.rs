//! The wire rules of `rust/CONVENTIONS.md` and the `SharedCodecs.scala` encodings.

use std::collections::{BTreeMap, BTreeSet};

use mp_shared::testing::{assert_encodes, assert_roundtrip_value, json_diff};
use mp_shared::*;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use rust_decimal_macros::dec;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

fn enc<T: Serialize>(v: &T) -> String {
    serde_json::to_string(v).unwrap()
}

fn dec_err<T: serde::de::DeserializeOwned + std::fmt::Debug>(json: &str) -> String {
    serde_json::from_str::<T>(json).unwrap_err().to_string()
}

#[test]
fn decimals_are_plain_strings_with_preserved_scale() {
    assert_eq!(enc(&dec!(12.50)), "\"12.50\"");
    assert_eq!(enc(&dec!(0.0010)), "\"0.0010\"");
    assert_eq!(enc(&dec!(-3)), "\"-3\"");
    assert_eq!(enc(&Money::lit("12.50")), "\"12.50\"");
    assert_eq!(enc(&Money::from(10).rounded()), "\"10.00\"");
    assert_eq!(enc(&Money::lit("1E+3")), "\"1000\"");
    let d: Decimal = serde_json::from_str("\"0.0010\"").unwrap();
    assert_eq!(d.scale(), 4);
    let m: Money = serde_json::from_str("\"12.50\"").unwrap();
    assert_eq!(enc(&m), "\"12.50\"");
    assert_eq!(
        dec_err::<Money>("\"abc\""),
        "Invalid Money: 'abc' is not a decimal"
    );
    assert_eq!(enc(&Percentage::unchecked(dec!(15))), "\"15\"");
    assert_eq!(enc(&TaxRate::CZ_STANDARD), "\"21\"");
    assert_eq!(
        dec_err::<TaxRate>("\"101\""),
        "Invalid TaxRate: TaxRate must be between 0 and 100, got 101"
    );
    assert_eq!(
        dec_err::<PositiveMm>("\"0\""),
        "Invalid PositiveMm: Measurement must be positive (> 0 mm), got 0"
    );
    assert!(
        serde_json::from_str::<Money>("12.5").is_err(),
        "decimals are strings, never JSON numbers"
    );
}

#[test]
fn instants_format_like_java_instant_to_string() {
    let cases = [
        ("2025-06-15T12:00:00Z", "2025-06-15T12:00:00Z"),
        ("2025-06-15T12:00:00.120Z", "2025-06-15T12:00:00.120Z"),
        ("2025-06-15T12:00:00.123456Z", "2025-06-15T12:00:00.123456Z"),
        (
            "2025-06-15T12:00:00.123456789Z",
            "2025-06-15T12:00:00.123456789Z",
        ),
        ("2025-06-15T12:00:00.1Z", "2025-06-15T12:00:00.100Z"),
        ("2025-06-15T12:00:00.1234Z", "2025-06-15T12:00:00.123400Z"),
        ("2025-06-15T14:00:00+02:00", "2025-06-15T12:00:00Z"),
    ];
    for (input, java) in cases {
        let i: Instant = serde_json::from_value(json!(input)).unwrap();
        assert_eq!(enc(&i), format!("\"{java}\""), "{input}");
    }
    let date: chrono::NaiveDate = serde_json::from_str("\"2025-06-15\"").unwrap();
    assert_eq!(enc(&date), "\"2025-06-15\"");
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct Sample {
    order_id: OrderId,
    note: Option<String>,
    #[serde(default)]
    tags: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
enum Mixed {
    Cmyk {},
    ExtendedGamut { channel_count: i32 },
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
enum Singletons {
    Matte,
    Gloss,
}

#[test]
fn case_classes_omit_none_and_write_empty_collections() {
    let s = Sample {
        order_id: OrderId::unchecked("ord-1"),
        note: None,
        tags: vec![],
    };
    assert_encodes(&s, &json!({"orderId": "ord-1", "tags": []}));
    let back: Sample = serde_json::from_value(json!({"orderId": "ord-1"})).unwrap();
    assert_eq!(back, s);
    let err = dec_err::<Sample>(r#"{"orderId": "  "}"#);
    assert!(
        err.starts_with("Invalid OrderId: OrderId must not be empty"),
        "{err}"
    );
}

#[test]
fn sum_types_singletons_as_strings_others_wrapped() {
    assert_eq!(enc(&Singletons::Matte), "\"Matte\"");
    assert_eq!(enc(&Mixed::Cmyk {}), r#"{"Cmyk":{}}"#);
    assert_eq!(
        enc(&Mixed::ExtendedGamut { channel_count: 6 }),
        r#"{"ExtendedGamut":{"channelCount":6}}"#
    );
    assert_roundtrip_value::<Mixed>(&json!({"Cmyk": {}}));
    assert_eq!(enc(&ContentRejection::Empty {}), r#"{"Empty":{}}"#);
    assert_encodes(
        &ContentRejection::UnsupportedFormat {
            detected: None,
            allowed: BTreeSet::from([FileFormat::Svg, FileFormat::Pdf]),
        },
        &json!({"UnsupportedFormat": {"allowed": ["pdf", "svg"]}}),
    );
    assert_encodes(
        &ContentRejection::SizeMismatch {
            declared: ByteSize::bytes(10),
            received: ByteSize::bytes(11),
        },
        &json!({"SizeMismatch": {"declared": 10, "received": 11}}),
    );
    assert_encodes(
        &Shopper::guest(GuestId::unchecked("g-1")),
        &json!({"Guest": {"guestId": "g-1"}}),
    );
    assert_encodes(
        &Shopper::customer(CustomerId::unchecked("c-1")),
        &json!({"Customer": {"customerId": "c-1"}}),
    );
}

#[test]
fn maps_keyed_by_ids_and_enums_are_objects() {
    let by_id = BTreeMap::from([
        (MaterialId::unchecked("m-1"), 1),
        (MaterialId::unchecked("m-2"), 2),
    ]);
    assert_encodes(&by_id, &json!({"m-1": 1, "m-2": 2}));
    let back: BTreeMap<MaterialId, i32> =
        serde_json::from_value(json!({"m-1": 1, "m-2": 2})).unwrap();
    assert_eq!(back, by_id);
    assert!(serde_json::from_value::<BTreeMap<MaterialId, i32>>(json!({" ": 1})).is_err());
    let by_enum = BTreeMap::from([(Currency::EUR, 1), (Currency::CZK, 2)]);
    assert_eq!(enc(&by_enum), r#"{"CZK":2,"EUR":1}"#);
    let back: BTreeMap<Currency, i32> = serde_json::from_str(r#"{"EUR":1,"CZK":2}"#).unwrap();
    assert_eq!(back, by_enum);
    let speeds: BTreeMap<ManufacturingSpeed, i32> =
        serde_json::from_str(r#"{"Express":1}"#).unwrap();
    assert_eq!(speeds[&ManufacturingSpeed::Express], 1);
    let tiers: BTreeMap<CustomerTier, i32> = serde_json::from_str(r#"{"Gold":1}"#).unwrap();
    assert_eq!(tiers[&CustomerTier::Gold], 1);
}

#[test]
fn localized_string_encoding() {
    assert_eq!(
        enc(&LocalizedString::new("Hello", "Ahoj")),
        r#"{"En":"Hello","Cs":"Ahoj"}"#
    );
    let only_cs: LocalizedString = serde_json::from_str(r#"{"Cs":"Ahoj"}"#).unwrap();
    assert_eq!(only_cs.get(Language::En), "Ahoj");
    assert_eq!(
        dec_err::<LocalizedString>(r#"{"En":" "}"#),
        "Invalid LocalizedString: LocalizedString must contain at least one non-empty translation"
    );
    assert!(serde_json::from_str::<LocalizedString>(r#"{"De":"x"}"#).is_err());
    assert_eq!(enc(&Language::Cs), "\"Cs\"");
}

#[test]
fn shared_value_codecs() {
    assert_eq!(enc(&Quantity::unchecked(5)), "5");
    assert_eq!(
        dec_err::<Quantity>("0"),
        "Invalid Quantity: Quantity must be positive, got 0"
    );
    assert_eq!(enc(&PaperWeight::unchecked(350)), "350");
    assert_eq!(enc(&ByteSize::kib(1)), "1024");
    assert_eq!(
        dec_err::<ByteSize>("-1"),
        "Invalid ByteSize: Negative byte size: -1"
    );
    assert_eq!(enc(&FileFormat::Jpeg), "\"jpeg\"");
    assert_eq!(
        serde_json::from_str::<FileFormat>("\"JPG\"").unwrap(),
        FileFormat::Jpeg
    );
    assert_eq!(
        dec_err::<FileFormat>("\"zip\""),
        "Invalid FileFormat: Unknown file format 'zip'"
    );
    assert_eq!(enc(&TransferMethod::Put), "\"PUT\"");
    assert_eq!(
        serde_json::from_str::<TransferMethod>("\"POST\"").unwrap(),
        TransferMethod::Post
    );
    assert_eq!(enc(&EmailAddress::unchecked("a@b.cz")), "\"a@b.cz\"");
    assert_eq!(
        serde_json::from_str::<EmailAddress>("\" A@B.CZ \"")
            .unwrap()
            .value(),
        "a@b.cz"
    );
    assert_eq!(
        dec_err::<MediaType>("\"x\""),
        "Invalid MediaType: Invalid media type: 'x'"
    );
    assert_eq!(
        dec_err::<BlobKey>("\"../x\""),
        "Invalid BlobKey: Invalid blob storage key: '../x'"
    );
    assert_eq!(
        dec_err::<Sha256Digest>("\"x\""),
        "Invalid Sha256Digest: Invalid SHA-256 digest: 'x'"
    );
    assert_encodes(
        &Dimension2D::a4(),
        &json!({"width": "210", "height": "297"}),
    );
    assert_encodes(
        &Price::new(Money::lit("12.50"), Currency::CZK),
        &json!({"amount": "12.50", "currency": "CZK"}),
    );
    assert_encodes(
        &Address {
            street: NonEmptyString::unchecked("Main 1"),
            city: NonEmptyString::unchecked("Praha"),
            postal_code: NonEmptyString::unchecked("11000"),
            country_code: NonEmptyString::unchecked("CZ"),
        },
        &json!({"street": "Main 1", "city": "Praha", "postalCode": "11000", "countryCode": "CZ"}),
    );
    assert_encodes(
        &VerifiedContent {
            format: FileFormat::Pdf,
            size: ByteSize::bytes(3),
            sha256: Sha256::digest(b"abc"),
        },
        &json!({"format": "pdf", "size": 3, "sha256": Sha256::hex(b"abc")}),
    );
    assert_roundtrip_value::<PresignedRequest>(&json!({
        "method": "PUT", "url": "https://x", "headers": {"x-goog-if-generation-match": "0"},
        "expiresAt": "2025-06-15T12:00:00Z"
    }));
}

#[test]
fn non_empty_vec_is_a_non_empty_array() {
    assert_eq!(enc(&nonempty![1, 2]), "[1,2]");
    assert_eq!(
        serde_json::from_str::<NonEmptyVec<i32>>("[3]").unwrap(),
        nonempty![3]
    );
    assert_eq!(
        dec_err::<NonEmptyVec<i32>>("[]"),
        "expected a non-empty array"
    );
}

#[test]
fn json_diff_reports_paths() {
    let d = json_diff(
        &json!({"a": [1, {"b": 2}], "c": 1}),
        &json!({"a": [1, {"b": 3}], "d": 1}),
        false,
    );
    assert_eq!(
        d,
        vec![
            "$.a[1].b: expected 2, got 3",
            "$.c: missing (expected 1)",
            "$.d: unexpected 1"
        ]
    );
    assert!(json_diff(&json!([1, 2]), &json!([2, 1]), true).is_empty());
    assert!(!json_diff(&json!([1, 2]), &json!([2, 1]), false).is_empty());
}

/// Golden fixtures exported by the Scala codecs (`rust/fixtures/shared/`). Every file there must round-trip;
/// the files are mapped to Rust types by name. Skipped only while the directory does not exist yet.
#[test]
fn scala_golden_fixtures_round_trip() {
    let dir = mp_shared::testing::fixture_path("shared");
    if !dir.exists() {
        eprintln!("skipping: {} does not exist yet", dir.display());
        return;
    }
    let mut checked = 0;
    let mut unknown = Vec::new();
    let mut entries: Vec<_> = std::fs::read_dir(&dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .collect();
    entries.sort();
    for path in entries {
        if path.extension().and_then(|e| e.to_str()) != Some("json") {
            continue;
        }
        let name = path.file_stem().unwrap().to_str().unwrap().to_string();
        let rel = format!("shared/{}", path.file_name().unwrap().to_str().unwrap());
        if fixtures::roundtrip(&name, &rel) {
            checked += 1;
        } else {
            unknown.push(name);
        }
    }
    assert!(
        unknown.is_empty(),
        "fixtures without a Rust type mapping in wire_format.rs: {unknown:?}"
    );
    eprintln!("{checked} shared fixture file(s) round-tripped");
}

#[test]
fn testing_helpers_over_a_fixture() {
    if !mp_shared::testing::fixture_exists("shared/Shopper.json") {
        return;
    }
    mp_shared::testing::assert_json_roundtrip_all::<Shopper>("shared/Shopper.json");
    mp_shared::testing::assert_json_roundtrip::<Vec<Shopper>>("shared/Shopper.json");
    mp_shared::testing::assert_json_roundtrip_unordered::<Vec<ContentRejection>>(
        "shared/ContentRejection.json",
    );
}

mod fixtures {
    use super::*;
    use mp_shared::testing::{read_fixture, roundtrip_value};

    /// Round-trips the fixture (a single value or an array of samples) as the type its file name names.
    fn check<T: Serialize + serde::de::DeserializeOwned>(rel: &str) {
        check_with::<T>(rel, false)
    }

    /// [`check`] comparing arrays as multisets: for types holding Scala `Set`s (e.g. `ContentRejection.allowed`),
    /// whose fixture order is Scala's hash order and changes when the fixtures are regenerated.
    fn check_unordered<T: Serialize + serde::de::DeserializeOwned>(rel: &str) {
        check_with::<T>(rel, true)
    }

    fn check_with<T: Serialize + serde::de::DeserializeOwned>(rel: &str, unordered: bool) {
        let json = read_fixture(rel);
        let samples: Vec<Value> = match &json {
            Value::Array(items) if serde_json::from_value::<T>(json.clone()).is_err() => {
                items.clone()
            }
            other => vec![other.clone()],
        };
        for (i, sample) in samples.iter().enumerate() {
            let back = roundtrip_value::<T>(sample);
            let diffs = json_diff(sample, &back, unordered);
            assert!(
                diffs.is_empty(),
                "{rel}[{i}] as {}:\n  {}",
                std::any::type_name::<T>(),
                diffs.join("\n  ")
            );
        }
    }

    /// `X.messages.json`: `[{"value": …, "message": "…", "status": …}]` — the value round-trips and its Rust
    /// `message()` equals the Scala one (`status` is the HTTP mapping, checked by `mp-api-kernel`).
    fn check_messages<T: Serialize + serde::de::DeserializeOwned>(
        rel: &str,
        message: impl Fn(&T) -> String,
    ) {
        let Value::Array(items) = read_fixture(rel) else {
            panic!("{rel} is not an array")
        };
        for (i, item) in items.iter().enumerate() {
            let value = &item["value"];
            let back = roundtrip_value::<T>(value);
            // arrays as multisets: error values may hold Scala `Set`s (hash order)
            assert!(
                json_diff(value, &back, true).is_empty(),
                "{rel}[{i}] does not round-trip"
            );
            let decoded: T = serde_json::from_value(value.clone()).unwrap();
            pretty_assertions::assert_eq!(
                message(&decoded),
                item["message"].as_str().unwrap(),
                "{rel}[{i}] message"
            );
        }
    }

    /// Round-trips the fixture named after a Scala type as the matching Rust type; `false` = no mapping.
    pub fn roundtrip(name: &str, rel: &str) -> bool {
        match name {
            "CategoryId" => check::<CategoryId>(rel),
            "MaterialId" => check::<MaterialId>(rel),
            "FinishId" => check::<FinishId>(rel),
            "PrintingMethodId" => check::<PrintingMethodId>(rel),
            "StockFormatId" => check::<StockFormatId>(rel),
            "PricelistId" => check::<PricelistId>(rel),
            "QuoteId" => check::<QuoteId>(rel),
            "CustomerId" => check::<CustomerId>(rel),
            "GuestId" => check::<GuestId>(rel),
            "OrderId" => check::<OrderId>(rel),
            "ArtworkId" => check::<ArtworkId>(rel),
            "DesignId" => check::<DesignId>(rel),
            "DesignSnapshotId" => check::<DesignSnapshotId>(rel),
            "DiscountCodeId" => check::<DiscountCodeId>(rel),
            "JobId" => check::<JobId>(rel),
            "EmployeeId" => check::<EmployeeId>(rel),
            "MachineId" => check::<MachineId>(rel),
            "ComponentKey" => check::<ComponentKey>(rel),
            "NonEmptyString" => check::<NonEmptyString>(rel),
            "EmailAddress" => check::<EmailAddress>(rel),
            "Version" => check::<Version>(rel),
            "Language" => check::<Language>(rel),
            "LocalizedString" => check::<LocalizedString>(rel),
            "BigDecimal" => check::<Decimal>(rel),
            "Money" => check::<Money>(rel),
            "Percentage" => check::<Percentage>(rel),
            "TaxRate" => check::<TaxRate>(rel),
            "Currency" => check::<Currency>(rel),
            "Price" => check::<Price>(rel),
            "PositiveMm" => check::<PositiveMm>(rel),
            "NonNegativeMm" => check::<NonNegativeMm>(rel),
            "SquareMeters" => check::<SquareMeters>(rel),
            "Grams" => check::<Grams>(rel),
            "PaperWeight" => check::<PaperWeight>(rel),
            "Quantity" => check::<Quantity>(rel),
            "VersionCount" => check::<VersionCount>(rel),
            "ManufacturingSpeed" => check::<ManufacturingSpeed>(rel),
            "CustomerTier" => check::<CustomerTier>(rel),
            "CustomerSegment" => check::<CustomerSegment>(rel),
            "Shopper" => check::<Shopper>(rel),
            "Address" => check::<Address>(rel),
            "Dimension2D" => check::<Dimension2D>(rel),
            "Dimension3D" => check::<Dimension3D>(rel),
            "BlobKey" => check::<BlobKey>(rel),
            "MediaType" => check::<MediaType>(rel),
            "Sha256Digest" => check::<Sha256Digest>(rel),
            "ByteSize" => check::<ByteSize>(rel),
            "FileFormat" => check::<FileFormat>(rel),
            "TransferMethod" => check::<TransferMethod>(rel),
            "PresignedRequest" => check::<PresignedRequest>(rel),
            "ContentRejection" => check_unordered::<ContentRejection>(rel),
            "ContentRejection.messages" => check_messages::<ContentRejection>(rel, |r| r.message()),
            "VerifiedContent" => check::<VerifiedContent>(rel),
            "Instant" => check::<Instant>(rel),
            _ => return false,
        }
        true
    }
}
