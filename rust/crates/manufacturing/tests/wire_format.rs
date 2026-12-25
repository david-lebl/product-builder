//! Wire compatibility with `ManufacturingCodecs.scala` (golden fixtures) and the exporter-derived codecs of the
//! seed / demo data (`SpeedAvailabilityPolicy`, `Employee`, `Machine`, `WorkingHours`).

use std::path::PathBuf;

use chrono::NaiveTime;
use mp_manufacturing::*;
use mp_shared::testing::*;
use mp_shared::{CategoryId, ManufacturingSpeed, MaterialId};
use pretty_assertions::assert_eq;
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::{Value, json};

/// Round-trips the fixture named after a Scala type as the matching Rust type; `false` = no mapping.
fn roundtrip(name: &str, rel: &str) -> bool {
    match name {
        "FinishingOperation" => assert_json_roundtrip_all::<FinishingOperation>(rel),
        "MachineStatus" => assert_json_roundtrip_all::<MachineStatus>(rel),
        "ManufacturingError" => assert_json_roundtrip_all::<ManufacturingError>(rel),
        "ManufacturingError.messages" => check_messages::<ManufacturingError>(rel, |e| e.message()),
        "PackagingType" => assert_json_roundtrip_all::<PackagingType>(rel),
        "PrintStationKind" => assert_json_roundtrip_all::<PrintStationKind>(rel),
        "Priority" => assert_json_roundtrip_all::<Priority>(rel),
        "StationType" => assert_json_roundtrip_all::<StationType>(rel),
        "StepId" => assert_json_roundtrip_all::<StepId>(rel),
        "StepStatus" => assert_json_roundtrip_all::<StepStatus>(rel),
        "WorkflowId" => assert_json_roundtrip_all::<WorkflowId>(rel),
        "WorkflowStatus" => assert_json_roundtrip_all::<WorkflowStatus>(rel),
        _ => return false,
    }
    true
}

fn check_messages<T: Serialize + DeserializeOwned>(rel: &str, message: impl Fn(&T) -> String) {
    let Value::Array(items) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
    assert!(!items.is_empty());
    for (i, item) in items.iter().enumerate() {
        let value = &item["value"];
        let back = roundtrip_value::<T>(value);
        assert!(
            json_diff(value, &back, false).is_empty(),
            "{rel}[{i}] does not round-trip"
        );
        let decoded: T = serde_json::from_value(value.clone()).unwrap();
        assert_eq!(
            message(&decoded),
            item["message"].as_str().unwrap(),
            "{rel}[{i}] message"
        );
    }
}

#[test]
fn every_manufacturing_fixture_round_trips() {
    let dir = fixtures_dir().join("manufacturing");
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
        let rel = format!(
            "manufacturing/{}",
            path.file_name().unwrap().to_str().unwrap()
        );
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
    assert_eq!(checked, 12);
}

fn data_file(rel: &str) -> Value {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("..")
        .join(rel);
    serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap()
}

/// Decodes `json` as `T`, re-encodes it and compares (arrays order-insensitively: Scala sets are in hash order).
fn assert_data_roundtrip<T: Serialize + DeserializeOwned>(json: &Value) -> T {
    let back = roundtrip_value::<T>(json);
    let diffs = json_diff(json, &back, true);
    assert!(diffs.is_empty(), "{diffs:#?}");
    serde_json::from_value(json.clone()).unwrap()
}

#[test]
fn seed_speed_policies_decode() {
    let policies = assert_data_roundtrip::<Vec<SpeedAvailabilityPolicy>>(&data_file(
        "seed/data/speed-policies.json",
    ));
    assert!(!policies.is_empty());
    let bc = policies
        .iter()
        .find(|p| {
            p.category_id.value() == "cat-business-cards" && p.speed == ManufacturingSpeed::Express
        })
        .unwrap();
    assert!(bc.enabled);
    assert_eq!(bc.max_quantity, Some(2000));
    assert!(
        bc.blocked_finish_ops
            .contains(&FinishingOperation::EmbossingOrFoil)
    );
}

#[test]
fn demo_employees_machines_and_working_hours_decode() {
    let employees =
        assert_data_roundtrip::<Vec<Employee>>(&data_file("demo-data/data/employees.json"));
    let machines =
        assert_data_roundtrip::<Vec<Machine>>(&data_file("demo-data/data/machines.json"));
    let hours =
        assert_data_roundtrip::<WorkingHours>(&data_file("demo-data/data/working-hours.json"));
    assert!(employees.iter().any(
        |e| e.id.value() == "emp-1" && e.station_capabilities.contains(&StationType::Prepress)
    ));
    assert!(
        machines
            .iter()
            .any(|m| m.id.value() == "mach-xerox-iridesse"
                && m.station_type == StationType::DigitalPrinter)
    );
    assert_eq!(hours.working_days.len(), 5);
    assert!(hours.working_days.contains(&DayOfWeek::Monday));
    assert_eq!(hours.open_time, NaiveTime::from_hms_opt(8, 0, 0).unwrap());
    assert_eq!(hours.close_time, NaiveTime::from_hms_opt(17, 0, 0).unwrap());
}

#[test]
fn exporter_codec_defaults_and_shapes() {
    // Missing defaulted fields decode to the Scala defaults; `None` is left out; empty sets are written.
    let p: SpeedAvailabilityPolicy =
        serde_json::from_value(json!({"categoryId": "cat-x", "speed": "Economy"})).unwrap();
    assert_eq!(
        p,
        SpeedAvailabilityPolicy::new(CategoryId::unchecked("cat-x"), ManufacturingSpeed::Economy)
    );
    assert_encodes(
        &p,
        &json!({"categoryId": "cat-x", "speed": "Economy", "enabled": true, "blockedFinishOps": [],
                "blockedMaterialIds": [], "additionalLeadTimeDays": 0}),
    );
    let mut p2 = p.clone();
    p2.max_components = Some(3);
    p2.blocked_material_ids
        .insert(MaterialId::unchecked("mat-1"));
    assert_roundtrip_value::<SpeedAvailabilityPolicy>(&serde_json::to_value(&p2).unwrap());

    let m: Machine = serde_json::from_value(
        json!({"id": "m1", "name": "Press", "stationType": "Cutter", "status": "Maintenance"}),
    )
    .unwrap();
    assert_eq!(m.notes, "");

    // java.time.LocalTime.toString / parse
    for (raw, back) in [
        ("08:00", "08:00"),
        ("08:30:15", "08:30:15"),
        ("23:59:59.5", "23:59:59.500"),
        ("10:00:00.000001", "10:00:00.000001"),
        ("10:00:00", "10:00"),
    ] {
        let t = local_time::parse(raw).unwrap();
        assert_eq!(local_time::format(&t), back);
    }
    assert!(local_time::parse("8am").is_err());
    let bad = serde_json::from_value::<WorkingHours>(
        json!({"workingDays": ["Mon"], "openTime": "08:00", "closeTime": "17:00"}),
    );
    assert!(bad.is_err());
}

#[test]
fn speed_tier_unavailable_message_matches_the_wrapped_error() {
    let narrow = SpeedTierUnavailable {
        category_id: CategoryId::unchecked("cat-flyers"),
        speed: ManufacturingSpeed::Standard,
        reason: "plain text".to_string(),
    };
    assert_eq!(
        narrow.message(),
        "Speed Standard unavailable for 'cat-flyers': plain text"
    );
    assert_eq!(
        ManufacturingError::from(narrow.clone()).message(),
        narrow.message()
    );
}
