//! Wire compatibility with the Scala codecs (`modules/json/OrderingCodecs.scala`): every golden fixture in
//! `rust/fixtures/ordering/` round-trips through its Rust type, `OrderError.messages.json` matches `message()`, and
//! the demo data (`rust/crates/demo-data/data/`) decodes into the types `memory::services` is seeded with.

use std::collections::BTreeMap;
use std::path::PathBuf;

use mp_ordering::*;
use mp_shared::testing::{assert_json_roundtrip_all, fixtures_dir, read_fixture, roundtrip_value};
use mp_shared::{Currency, EventBus};
use pretty_assertions::assert_eq;
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::Value;

fn check<T: Serialize + DeserializeOwned>(file: &str) {
    assert_json_roundtrip_all::<T>(format!("ordering/{file}"));
}

/// Round-trips `file` as `T`; returns `false` when the file name is not mapped.
fn roundtrip(file: &str) -> bool {
    match file {
        "AppliedPromoSnapshot.json" => check::<AppliedPromoSnapshot>(file),
        "BankAccountConfig.json" => check::<BankAccountConfig>(file),
        "CartLine.json" => check::<CartLine>(file),
        "CartView.json" => check::<CartView>(file),
        "ComponentSnapshot.json" => check::<ComponentSnapshot>(file),
        "CourierServiceOption.json" => check::<CourierServiceOption>(file),
        "DeliveryOptionChoice.json" => check::<DeliveryOptionChoice>(file),
        "DeliveryOptionId.json" => check::<DeliveryOptionId>(file),
        "DeliveryOptionQuote.json" => check::<DeliveryOptionQuote>(file),
        "DeliverySelection.json" => check::<DeliverySelection>(file),
        "EditOrderLineCmd.json" => check::<EditOrderLineCmd>(file),
        "FinishSnapshot.FoilColor.json" => check::<finish_snapshot::FoilColor>(file),
        "FinishSnapshot.Params.json" => check::<finish_snapshot::Params>(file),
        "FinishSnapshot.Side.json" => check::<finish_snapshot::Side>(file),
        "LinePriceSnapshot.json" => check::<LinePriceSnapshot>(file),
        "OrderAccessKey.json" => check::<OrderAccessKey>(file),
        "OrderActor.json" => check::<OrderActor>(file),
        "OrderCustomerSnapshot.json" => check::<OrderCustomerSnapshot>(file),
        "OrderError.json" => check::<OrderError>(file),
        "OrderFilter.json" => check::<OrderFilter>(file),
        "OrderInternalNote.json" => check::<OrderInternalNote>(file),
        "OrderLine.json" => check::<OrderLine>(file),
        "OrderLineId.json" => check::<OrderLineId>(file),
        "OrderNumber.json" => check::<OrderNumber>(file),
        "OrderPriority.json" => check::<OrderPriority>(file),
        "OrderStatus.json" => check::<OrderStatus>(file),
        "OrderStatusEvent.json" => check::<OrderStatusEvent>(file),
        "OrderStatusKind.json" => check::<OrderStatusKind>(file),
        "OrderTotals.json" => check::<OrderTotals>(file),
        "OrderView.json" => check::<OrderView>(file),
        "PaymentInstructions.json" => check::<PaymentInstructions>(file),
        "PaymentMethod.json" => check::<PaymentMethod>(file),
        "PaymentOption.json" => check::<PaymentOption>(file),
        "PaymentRecord.json" => check::<PaymentRecord>(file),
        "PaymentStatus.json" => check::<PaymentStatus>(file),
        "PlaceOrderCmd.json" => check::<PlaceOrderCmd>(file),
        "ProductSnapshot.json" => check::<ProductSnapshot>(file),
        "ProductSpecSnapshot.BindingMethod.json" => {
            check::<product_spec_snapshot::BindingMethod>(file)
        }
        "ProductSpecSnapshot.DeliveryFormat.json" => {
            check::<product_spec_snapshot::DeliveryFormat>(file)
        }
        "ProductSpecSnapshot.Dimensions.json" => check::<product_spec_snapshot::Dimensions>(file),
        "ProductSpecSnapshot.FoldType.json" => check::<product_spec_snapshot::FoldType>(file),
        "ProductSpecSnapshot.Orientation.json" => check::<product_spec_snapshot::Orientation>(file),
        "ShopPickupLocation.json" => check::<ShopPickupLocation>(file),
        "SideInkSnapshot.Process.json" => check::<side_ink_snapshot::Process>(file),
        "SideInkSnapshot.SpecialInk.json" => check::<side_ink_snapshot::SpecialInk>(file),
        "OrderError.messages.json" => check_messages(file),
        _ => return false,
    }
    true
}

/// `{value, message, status}` per error: the value round-trips and `message()` is the Scala text.
fn check_messages(file: &str) {
    let Value::Array(entries) = read_fixture(format!("ordering/{file}")) else {
        panic!("{file} is not an array");
    };
    for entry in entries {
        let value = &entry["value"];
        assert_eq!(&roundtrip_value::<OrderError>(value), value);
        let err: OrderError = serde_json::from_value(value.clone()).unwrap();
        assert_eq!(err.message(), entry["message"].as_str().unwrap(), "{value}");
        assert_eq!(err.to_string(), err.message());
    }
}

#[test]
fn every_ordering_fixture_round_trips() {
    let dir = fixtures_dir().join("ordering");
    let mut files: Vec<String> = std::fs::read_dir(&dir)
        .unwrap_or_else(|e| panic!("{}: {e}", dir.display()))
        .map(|e| e.unwrap().file_name().to_string_lossy().into_owned())
        .filter(|f| f.ends_with(".json"))
        .collect();
    files.sort();
    assert!(!files.is_empty());
    let unmapped: Vec<&String> = files.iter().filter(|f| !roundtrip(f)).collect();
    assert!(
        unmapped.is_empty(),
        "fixtures without a Rust type: {unmapped:?}"
    );
}

#[test]
fn edit_order_line_spec_note_is_a_wrapped_option() {
    let set: EditOrderLineCmd =
        serde_json::from_str(r#"{"orderId":"o","lineId":"l","specNote":{"Some":{"value":"x"}}}"#)
            .unwrap();
    assert_eq!(set.spec_note, Some(Some("x".to_string())));
    let clear: EditOrderLineCmd =
        serde_json::from_str(r#"{"orderId":"o","lineId":"l","specNote":{"None":{}}}"#).unwrap();
    assert_eq!(clear.spec_note, Some(None));
    let keep: EditOrderLineCmd = serde_json::from_str(r#"{"orderId":"o","lineId":"l"}"#).unwrap();
    assert_eq!(keep.spec_note, None);
    assert_eq!(
        serde_json::to_string(&keep).unwrap(),
        r#"{"orderId":"o","lineId":"l"}"#
    );
}

#[test]
fn defaults_apply_to_missing_fields_and_bad_values_are_refused() {
    let loc: ShopPickupLocation =
        serde_json::from_str(r#"{"id":"p","name":{"En":"P"},"address":{"En":"A"}}"#).unwrap();
    assert!(loc.is_active);
    let snap: OrderCustomerSnapshot =
        serde_json::from_str(r#"{"segment":"Individual","fullName":"A","email":"a@b.cz"}"#)
            .unwrap();
    assert_eq!(snap.language, mp_shared::Language::Cs);
    assert!(serde_json::from_str::<OrderAccessKey>(r#""too-short""#).is_err());
    assert!(serde_json::from_str::<OrderStatus>(r#""Accepted""#).is_err());
    assert!(serde_json::from_str::<OrderLineId>(r#""  ""#).is_err());
}

fn demo_data(file: &str) -> Value {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../demo-data/data")
        .join(file);
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
    serde_json::from_str(&text).unwrap()
}

#[tokio::test]
async fn demo_data_decodes_and_seeds_the_in_memory_services() {
    let orders_json = demo_data("orders.json");
    let orders: Vec<Order> = serde_json::from_value(orders_json.clone()).unwrap();
    assert_eq!(roundtrip_value::<Vec<Order>>(&orders_json), orders_json);
    let pickups: Vec<ShopPickupLocation> =
        serde_json::from_value(demo_data("pickup-locations.json")).unwrap();
    let couriers: BTreeMap<Currency, Vec<CourierServiceOption>> =
        serde_json::from_value(demo_data("couriers-by-currency.json")).unwrap();
    let banks: BTreeMap<Currency, BankAccountConfig> =
        serde_json::from_value(demo_data("bank-accounts.json")).unwrap();
    assert_eq!(orders.len(), 4);

    let services = memory::services(
        EventBus::new(),
        orders.clone(),
        pickups.clone(),
        couriers,
        banks.clone(),
    );
    let listed = services.orders.list_orders(&OrderFilter::default()).await;
    assert_eq!(listed.len(), 4);
    let guest = services
        .orders
        .get_order_by_access_key(&OrderAccessKey::new("demo-guest-order-0901").unwrap())
        .await
        .unwrap();
    assert_eq!(guest.id.value(), "ord-seed-0901");
    assert_eq!(
        services.checkout_options.list_all_pickup_locations().await,
        pickups
    );
    assert_eq!(services.checkout_options.list_bank_accounts().await, banks);
}
