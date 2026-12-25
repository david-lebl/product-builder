//! Wire compatibility with `modules/json/CustomerCodecs.scala`: every golden fixture in `rust/fixtures/customers/`
//! round-trips, every `*.messages.json` text equals our `message()`, and the demo data exported for
//! `mp-demo-data` decodes into our types.

use mp_customers::*;
use mp_shared::testing::{fixture_path, json_diff, read_fixture, roundtrip_value};
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::{Value, json};

/// Round-trips each sample of the fixture array as `T`.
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

/// `X.messages.json`: each value round-trips and its `message()` equals the Scala text.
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
        pretty_assertions::assert_eq!(
            message(&decoded),
            item["message"].as_str().unwrap(),
            "{rel}[{i}] message"
        );
    }
}

fn roundtrip(name: &str, rel: &str) -> bool {
    match name {
        "AccountNote" => check::<AccountNote>(rel),
        "CompanyLookupError" => check::<CompanyLookupError>(rel),
        "CompanyLookupError.messages" => {
            check_messages::<CompanyLookupError>(rel, CompanyLookupError::message)
        }
        "CompanyProfile" => check::<CompanyProfile>(rel),
        "ContactPerson" => check::<ContactPerson>(rel),
        "CustomerActor" => check::<CustomerActor>(rel),
        "CustomerAuditEntry" => check::<CustomerAuditEntry>(rel),
        "CustomerError" => check::<CustomerError>(rel),
        "CustomerError.messages" => check_messages::<CustomerError>(rel, CustomerError::message),
        "CustomerFilter" => check::<CustomerFilter>(rel),
        "CustomerIdentifier" => check::<CustomerIdentifier>(rel),
        "CustomerStatus" => check::<CustomerStatus>(rel),
        "CustomerView" => check::<CustomerView>(rel),
        "PaymentTerms" => check::<PaymentTerms>(rel),
        "RegisterCustomerCmd" => check::<RegisterCustomerCmd>(rel),
        "RegisteredCompany" => check::<RegisteredCompany>(rel),
        "UpdateCustomerAddressesCmd" => check::<UpdateCustomerAddressesCmd>(rel),
        "UpdateCustomerProfileCmd" => check::<UpdateCustomerProfileCmd>(rel),
        _ => return false,
    }
    true
}

#[test]
fn scala_golden_fixtures_round_trip() {
    let dir = fixture_path("customers");
    let mut entries: Vec<_> = std::fs::read_dir(&dir)
        .unwrap_or_else(|e| panic!("{}: {e}", dir.display()))
        .map(|e| e.unwrap().path())
        .collect();
    entries.sort();
    let mut unknown = Vec::new();
    let mut checked = 0;
    for path in entries {
        if path.extension().and_then(|e| e.to_str()) != Some("json") {
            continue;
        }
        let name = path.file_stem().unwrap().to_str().unwrap().to_string();
        let rel = format!("customers/{}", path.file_name().unwrap().to_str().unwrap());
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
    assert_eq!(checked, 18);
}

fn demo_data(file: &str) -> Value {
    let path = format!("{}/../demo-data/data/{file}", env!("CARGO_MANIFEST_DIR"));
    serde_json::from_str(&std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{path}: {e}")))
        .unwrap()
}

fn assert_roundtrips<T: Serialize + DeserializeOwned>(json: &Value, what: &str) {
    let back = roundtrip_value::<T>(json);
    let diffs = json_diff(json, &back, false);
    assert!(diffs.is_empty(), "{what}:\n  {}", diffs.join("\n  "));
}

#[test]
fn demo_data_decodes_into_customer_types() {
    let customers = demo_data("customers.json");
    assert_roundtrips::<Vec<Customer>>(&customers, "customers.json as Vec<Customer>");
    let views = demo_data("customer-views.json");
    assert_roundtrips::<Vec<CustomerView>>(&views, "customer-views.json as Vec<CustomerView>");
    // `SampleCustomers.allViews` = `all.map(_.toView)`.
    let decoded: Vec<Customer> = serde_json::from_value(customers).unwrap();
    let expected: Vec<CustomerView> = serde_json::from_value(views).unwrap();
    assert_eq!(
        decoded.iter().map(Customer::to_view).collect::<Vec<_>>(),
        expected
    );
    for file in ["company-registry.json", "company-registry-prospects.json"] {
        assert_roundtrips::<Vec<RegisteredCompany>>(&demo_data(file), file);
    }
}

#[test]
fn encodings_follow_the_jsoniter_conventions() {
    let actor: CustomerActor = serde_json::from_value(json!({"System": {}})).unwrap();
    assert_eq!(actor, CustomerActor::System {});
    assert_eq!(
        serde_json::to_value(CustomerActor::Employee {
            employee_id: mp_shared::EmployeeId::unchecked("emp-1"),
            name: None
        })
        .unwrap(),
        json!({"Employee": {"employeeId": "emp-1"}})
    );
    // Missing defaulted fields: actor → System, collections → empty.
    let cmd: UpdateCustomerAddressesCmd = serde_json::from_value(json!({
        "id": "c-1",
        "billingAddress": {"street": "A 1", "city": "Praha", "postalCode": "11000", "countryCode": "CZ"}
    }))
    .unwrap();
    assert_eq!(cmd.actor, CustomerActor::System {});
    assert!(cmd.shipping_addresses.is_empty());
    // Option[List] keeps the difference between "absent" and "empty".
    let base = json!({
        "id": "c-1",
        "contact": {"firstName": "A", "lastName": "B", "email": "a@b.cz"},
        "billingAddress": {"street": "A 1", "city": "Praha", "postalCode": "11000", "countryCode": "CZ"},
        "tags": []
    });
    let mut with_empty = base.clone();
    with_empty["additionalContacts"] = json!([]);
    let absent: UpdateCustomerProfileCmd = serde_json::from_value(base).unwrap();
    let empty: UpdateCustomerProfileCmd = serde_json::from_value(with_empty).unwrap();
    assert_eq!(absent.additional_contacts, None);
    assert_eq!(empty.additional_contacts, Some(Vec::new()));
    // Wrapped sums refuse bare strings; string enums refuse unknown names.
    assert!(serde_json::from_value::<PaymentTerms>(json!("PrepaidOnly")).is_err());
    assert!(serde_json::from_value::<CustomerStatus>(json!("Frozen")).is_err());
}
