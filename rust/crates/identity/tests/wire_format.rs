//! Wire compatibility with the Scala codecs (`modules/json/IdentityCodecs.scala`): every golden fixture in
//! `rust/fixtures/identity/` round-trips, error messages / HTTP statuses match, and the exported demo credentials
//! decode.

use std::path::Path;

use pretty_assertions::assert_eq;
use serde::Deserialize;
use serde_json::{Value, json};

use mp_identity::*;
use mp_shared::testing::*;

type Check = (&'static str, fn(&str));

/// Fixture file → the round-trip check for its Rust type.
fn checks() -> Vec<Check> {
    vec![
        ("AuthMethod.json", |p| {
            assert_json_roundtrip_all::<AuthMethod>(p)
        }),
        ("AuthSession.json", |p| {
            assert_json_roundtrip_all::<AuthSession>(p)
        }),
        ("CreateStaffCmd.json", |p| {
            assert_json_roundtrip_all::<CreateStaffCmd>(p)
        }),
        ("EmployeeRole.json", |p| {
            assert_json_roundtrip_all::<EmployeeRole>(p)
        }),
        ("IdentityError.json", |p| {
            assert_json_roundtrip_all::<IdentityError>(p)
        }),
        ("IdentityError.messages.json", check_messages),
        ("LoginIdentifier.json", |p| {
            assert_json_roundtrip_all::<LoginIdentifier>(p)
        }),
        ("OtpChallengeId.json", |p| {
            assert_json_roundtrip_all::<OtpChallengeId>(p)
        }),
        ("OtpChallengeView.json", |p| {
            assert_json_roundtrip_all::<OtpChallengeView>(p)
        }),
        ("OtpCode.json", |p| assert_json_roundtrip_all::<OtpCode>(p)),
        ("Principal.json", |p| {
            assert_json_roundtrip_all::<Principal>(p)
        }),
        ("SessionSubject.json", |p| {
            assert_json_roundtrip_all::<SessionSubject>(p)
        }),
        ("SessionToken.json", |p| {
            assert_json_roundtrip_all::<SessionToken>(p)
        }),
        ("StaffMemberView.json", |p| {
            assert_json_roundtrip_all::<StaffMemberView>(p)
        }),
    ]
}

#[test]
fn every_identity_fixture_round_trips() {
    let checks = checks();
    let dir = fixtures_dir().join("identity");
    let mut unmapped = Vec::new();
    for entry in std::fs::read_dir(&dir).expect("fixtures/identity") {
        let name = entry.unwrap().file_name().to_string_lossy().to_string();
        if !name.ends_with(".json") {
            continue;
        }
        match checks.iter().find(|(file, _)| *file == name) {
            Some((file, check)) => check(&format!("identity/{file}")),
            None => unmapped.push(name),
        }
    }
    assert!(
        unmapped.is_empty(),
        "fixture files without a mapped Rust type: {unmapped:?}"
    );
    for (file, _) in &checks {
        assert!(
            Path::new(&dir.join(file)).exists(),
            "mapped fixture {file} is missing"
        );
    }
}

/// `ApiConventions.statusOf` for a non-wrapping error (name-based rule, copied from the Scala kernel).
fn status_of(case_name: &str) -> u16 {
    let any = |names: &[&str]| names.iter().any(|n| case_name.contains(n));
    if any(&[
        "Unauthenticated",
        "InvalidCredentials",
        "SessionExpired",
        "SessionNotFound",
        "SessionRevoked",
    ]) {
        401
    } else if any(&[
        "Forbidden",
        "AccessDenied",
        "NotOwned",
        "NotACustomerSession",
        "NotAShopperSession",
        "NotAnEmployeeSession",
        "AccountNotActive",
    ]) {
        403
    } else if case_name.contains("NotFound") {
        404
    } else if any(&[
        "Already",
        "InUse",
        "Conflict",
        "Exists",
        "Locked",
        "NotEditable",
    ]) {
        409
    } else {
        400
    }
}

#[derive(Deserialize)]
struct MessageCase {
    value: IdentityError,
    message: String,
    status: u16,
}

fn check_messages(path: &str) {
    let cases: Vec<MessageCase> = serde_json::from_value(read_fixture(path)).unwrap();
    assert!(!cases.is_empty());
    for case in cases {
        assert_eq!(case.value.message(), case.message);
        assert_eq!(case.value.to_string(), case.message);
        assert_eq!(
            status_of(case.value.case_name()),
            case.status,
            "{}",
            case.message
        );
    }
}

#[test]
fn every_identity_error_case_has_a_message_fixture() {
    let cases: Vec<Value> =
        serde_json::from_value(read_fixture("identity/IdentityError.messages.json")).unwrap();
    let mut names: Vec<String> = cases
        .iter()
        .map(|c| {
            serde_json::from_value::<IdentityError>(c["value"].clone())
                .unwrap()
                .case_name()
                .to_string()
        })
        .collect();
    names.sort();
    names.dedup();
    assert_eq!(names.len(), 12);
}

#[test]
fn demo_credentials_decode_as_register_password_cmds() {
    let path =
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../demo-data/data/demo-credentials.json");
    let raw = std::fs::read_to_string(&path).expect("demo-credentials.json");
    let json: Value = serde_json::from_str(&raw).unwrap();
    let cmds: Vec<RegisterPasswordCmd> = serde_json::from_value(json.clone()).unwrap();
    assert_eq!(cmds.len(), 7);
    assert_eq!(serde_json::to_value(&cmds).unwrap(), json);
    assert_eq!(cmds[0].email.value(), "jan@printshoppro.cz");
    assert_eq!(cmds[0].raw_password.value(), "demo1234");
    let admin = cmds[4].principal.as_employee().expect("staff");
    assert_eq!(admin.employee_id.value(), "emp-1");
    assert_eq!(
        admin.roles.iter().copied().collect::<Vec<_>>(),
        vec![
            EmployeeRole::Admin,
            EmployeeRole::Manager,
            EmployeeRole::Operator
        ]
    );
}

#[test]
fn opaque_values_are_validated_on_decode() {
    assert!(serde_json::from_value::<SessionToken>(json!("  ")).is_err());
    assert_eq!(
        serde_json::from_value::<SessionToken>(json!(" abc "))
            .unwrap()
            .value(),
        "abc"
    );
    assert_eq!(
        SessionToken::new(" ").unwrap_err(),
        "SessionToken must not be empty"
    );
    assert_eq!(
        OtpChallengeId::new("").unwrap_err(),
        "OtpChallengeId must not be empty"
    );
    assert_eq!(OtpCode::new(" 123456 ").unwrap().value(), "123456");
    assert_eq!(
        OtpCode::new("12345").unwrap_err(),
        "OtpCode must be exactly 6 digits, got '12345'"
    );
    // Java's `\d` is ASCII-only: Arabic-Indic digits are refused.
    assert!(OtpCode::new("١٢٣٤٥٦").is_err());
    assert!(serde_json::from_value::<OtpCode>(json!("12a456")).is_err());
    assert!(serde_json::from_value::<EmployeeRole>(json!("Boss")).is_err());
    // A bare string where a wrapped sum is expected is refused; singleton cases are `{"Case": {}}`.
    assert!(serde_json::from_value::<IdentityError>(json!("SessionNotFound")).is_err());
    assert_encodes(
        &IdentityError::SessionNotFound {},
        &json!({"SessionNotFound": {}}),
    );
}

#[test]
fn employee_roles_keep_their_order_and_missing_roles_decode_empty() {
    let p: Principal = serde_json::from_value(json!({"Employee": {
        "employeeId": "emp-1", "displayName": "A", "email": "a@b.cz", "roles": ["Prepress", "Admin"]}}))
    .unwrap();
    assert_encodes(
        &p,
        &json!({"Employee": {"employeeId": "emp-1", "displayName": "A", "email": "a@b.cz",
            "roles": ["Prepress", "Admin"]}}),
    );
    let reordered = Principal::employee(
        mp_shared::EmployeeId::unchecked("emp-1"),
        mp_shared::NonEmptyString::unchecked("A"),
        mp_shared::EmailAddress::unchecked("a@b.cz"),
        [EmployeeRole::Admin, EmployeeRole::Prepress],
    );
    assert_eq!(p, reordered, "set equality ignores order");
    let no_roles: Principal = serde_json::from_value(json!({"Employee": {
        "employeeId": "emp-1", "displayName": "A", "email": "a@b.cz"}}))
    .unwrap();
    assert!(no_roles.as_employee().unwrap().roles.is_empty());
}

#[test]
fn auth_session_derived_views() {
    let sessions: Vec<AuthSession> =
        serde_json::from_value(read_fixture("identity/AuthSession.json")).unwrap();
    let guest = &sessions[0];
    assert_eq!(
        guest.shopper(),
        Some(mp_shared::Shopper::guest(mp_shared::GuestId::unchecked(
            "guest-1008"
        )))
    );
    assert!(guest.principal().is_none() && guest.display_name().is_none());
    let customer = &sessions[2];
    assert_eq!(
        customer.customer_id().map(|c| c.value()),
        Some("cust-print-shop-pro")
    );
    assert_eq!(
        customer.shopper(),
        Some(mp_shared::Shopper::customer(
            mp_shared::CustomerId::unchecked("cust-print-shop-pro")
        ))
    );
    let staff = &sessions[6];
    assert_eq!(staff.shopper(), None);
    assert_eq!(
        staff.employee().map(|e| e.employee_id.value()),
        Some("emp-1")
    );
    assert_eq!(
        staff.display_name().map(|n| n.value()),
        Some("Admin Operator")
    );
}
