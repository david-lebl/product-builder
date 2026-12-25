//! Wire compatibility with `modules/json/NotificationCodecs.scala`: every golden fixture in
//! `rust/fixtures/notifications/` round-trips through its Rust type, and every `*.messages.json` text equals the
//! Rust `message()`.

use mp_notifications::*;
use mp_shared::testing::{json_diff, read_fixture, roundtrip_value};
use pretty_assertions::assert_eq;
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::{Value, json};

/// Round-trips each sample of the fixture array as `T`.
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

fn check_messages<T: Serialize + DeserializeOwned>(rel: &str, message: impl Fn(&T) -> String) {
    let Value::Array(items) = read_fixture(rel) else {
        panic!("{rel} is not an array")
    };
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

fn roundtrip(name: &str, rel: &str) -> bool {
    match name {
        "DeliveryInfo" => check::<DeliveryInfo>(rel),
        "DeliveryStatus" => check::<DeliveryStatus>(rel),
        "NotificationChannel" => check::<NotificationChannel>(rel),
        "NotificationContent" => check::<NotificationContent>(rel),
        "NotificationError" => check::<NotificationError>(rel),
        "NotificationError.messages" => check_messages::<NotificationError>(rel, |e| e.message()),
        "NotificationId" => check::<NotificationId>(rel),
        "NotificationKind" => check::<NotificationKind>(rel),
        "OrderPage" => check::<OrderPage>(rel),
        "PaymentInfo" => check::<PaymentInfo>(rel),
        "Recipient" => check::<Recipient>(rel),
        "RecipientAddress" => check::<RecipientAddress>(rel),
        "RenderedMessage" => check::<RenderedMessage>(rel),
        _ => return false,
    }
    true
}

#[test]
fn every_notifications_fixture_round_trips() {
    let dir = mp_shared::testing::fixture_path("notifications");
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
        let rel = format!(
            "notifications/{}",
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
        "fixtures without a Rust type: {unknown:?}"
    );
    assert_eq!(checked, 13);
}

#[test]
fn wire_shapes() {
    let content = NotificationContent::ReadyForPickup {
        order: OrderRef::new("ORD-1", OrderPage::Account {}),
        place: None,
    };
    assert_eq!(
        serde_json::to_value(&content).unwrap(),
        json!({"ReadyForPickup": {"order": {"number": "ORD-1", "page": {"Account": {}}}}})
    );
    assert_eq!(
        serde_json::to_value(PaymentInfo::OnAccount { due_days: None }).unwrap(),
        json!({"OnAccount": {}})
    );
    assert_eq!(
        serde_json::to_value(NotificationContent::LoginOtp {
            code: "1".into(),
            expires_in_minutes: 5
        })
        .unwrap(),
        json!({"LoginOtp": {"code": "1", "expiresInMinutes": 5}})
    );
    assert_eq!(
        serde_json::to_value(RenderedMessage::WhatsApp {
            template_name: "t".into(),
            language_code: "cs".into(),
            parameters: vec![]
        })
        .unwrap(),
        json!({"WhatsApp": {"templateName": "t", "languageCode": "cs", "parameters": []}})
    );
    // Refused values are decode errors.
    assert!(serde_json::from_value::<NotificationId>(json!("  ")).is_err());
    assert!(
        serde_json::from_value::<RecipientAddress>(json!({"Email": {"address": "nope"}})).is_err()
    );
    assert!(serde_json::from_value::<OrderPage>(json!("Account")).is_err());
}
