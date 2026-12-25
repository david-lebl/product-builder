//! Round trips of every fixture in `rust/fixtures/backoffice/` (exported from the Scala `BackofficeApiCodecs`):
//! the API types, the error envelope, the `BackofficeError` messages + statuses, and every facade output in
//! `facade/*.json` (incl. `errors.json`). A fixture file without a mapping fails `every_fixture_is_covered`.

use std::collections::BTreeMap;

use mp_api_kernel::{ApiError, UploadInstruction, UploadReceipt, status_of};
use mp_artwork::ArtworkSubmissionView;
use mp_backoffice::api::*;
use mp_backoffice::*;
use mp_catalog::{CompatibilityRuleset, ProductCatalog};
use mp_customers::{CustomerView, RegisteredCompany};
use mp_design::{DesignSnapshot, ProductionOutput, ProductionProfile};
use mp_identity::StaffMemberView;
use mp_ordering::{BankAccountConfig, CourierServiceOption, OrderView, ShopPickupLocation};
use mp_pricing::{CustomerPriceAgreement, Pricelist, ProductionCostSheet, PromoCode};
use mp_shared::Currency;
use mp_shared::testing::*;
use pretty_assertions::assert_eq;
use serde_json::Value;

type Check = fn(&str);

fn all<T: serde::Serialize + serde::de::DeserializeOwned>(path: &str) {
    assert_json_roundtrip_all::<T>(path);
}

/// `fixtures/backoffice/<file>` → its round-trip check.
fn type_fixtures() -> Vec<(&'static str, Check)> {
    vec![
        ("ActiveRequest.json", all::<ActiveRequest>),
        ("AdvanceStageRequest.json", all::<AdvanceStageRequest>),
        ("ApiError-BackofficeError.json", api_errors),
        ("ApproveArtworkRequest.json", all::<ApproveArtworkRequest>),
        (
            "BackofficeDashboardSummary.json",
            all::<BackofficeDashboardSummary>,
        ),
        ("BackofficeError.json", all::<BackofficeError>),
        ("BackofficeError.messages.json", messages),
        ("CustomerDetailView.json", all::<CustomerDetailView>),
        ("DeleteAgreementRequest.json", all::<DeleteAgreementRequest>),
        (
            "GenerateProductionPdfRequest.json",
            all::<GenerateProductionPdfRequest>,
        ),
        (
            "List-ArtworkSubmissionView.json",
            all::<Vec<ArtworkSubmissionView>>,
        ),
        (
            "List-CourierServiceOption.json",
            all::<Vec<CourierServiceOption>>,
        ),
        (
            "List-CustomerPriceAgreement.json",
            all::<Vec<CustomerPriceAgreement>>,
        ),
        ("List-CustomerView.json", all::<Vec<CustomerView>>),
        ("List-DesignSnapshot.json", all::<Vec<DesignSnapshot>>),
        ("List-OrderView.json", all::<Vec<OrderView>>),
        ("List-Pricelist.json", all::<Vec<Pricelist>>),
        (
            "List-ProductionCostSheet.json",
            all::<Vec<ProductionCostSheet>>,
        ),
        ("List-ProductionOutput.json", all::<Vec<ProductionOutput>>),
        ("List-ProductionProfile.json", all::<Vec<ProductionProfile>>),
        ("List-PromoCode.json", all::<Vec<PromoCode>>),
        (
            "List-ShopPickupLocation.json",
            all::<Vec<ShopPickupLocation>>,
        ),
        ("List-StaffMemberView.json", all::<Vec<StaffMemberView>>),
        (
            "Map-Currency-BankAccountConfig.json",
            all::<BTreeMap<Currency, BankAccountConfig>>,
        ),
        ("MarginSimulationCmd.json", all::<MarginSimulationCmd>),
        ("MarginSimulationResult.json", all::<MarginSimulationResult>),
        ("NoteRequest.json", all::<NoteRequest>),
        ("PasswordResetRequest.json", all::<PasswordResetRequest>),
        ("PaymentStatusRequest.json", all::<PaymentStatusRequest>),
        ("ReasonRequest.json", all::<ReasonRequest>),
        ("RolesRequest.json", all::<RolesRequest>),
        (
            "StaffArtworkUploadPayload.json",
            all::<StaffArtworkUploadPayload>,
        ),
        ("StaffAuthResult.json", all::<StaffAuthResult>),
        ("StaffLoginRequest.json", all::<StaffLoginRequest>),
        (
            "StaffOrderLineArtworkRequest.json",
            all::<StaffOrderLineArtworkRequest>,
        ),
        (
            "StoreDeliverySettingsView.json",
            all::<StoreDeliverySettingsView>,
        ),
        ("TextRequest.json", all::<TextRequest>),
        ("TierRequest.json", all::<TierRequest>),
    ]
}

/// `fixtures/backoffice/facade/<method>.json` → the wire type of the method's HTTP answer.
fn facade_fixtures() -> Vec<(&'static str, Check)> {
    vec![
        ("acceptOrder.json", all::<OrderView>),
        ("addCustomerNote.json", all::<CustomerView>),
        ("addOrderInternalNote.json", all::<OrderView>),
        ("advanceOrderStage.json", all::<OrderView>),
        ("approveArtwork.json", all::<ArtworkSubmissionView>),
        ("approveCustomer.json", all::<CustomerView>),
        ("beginUpload.json", all::<UploadInstruction>),
        ("cancelOrder.json", all::<OrderView>),
        ("changeCustomerTier.json", all::<CustomerView>),
        ("confirmOrderPayment.json", all::<OrderView>),
        ("createStaffMember.json", all::<StaffMemberView>),
        ("deactivateCustomer.json", all::<CustomerView>),
        ("deleteCategory.json", all::<ProductCatalog>),
        ("deleteCourierOption.json", all::<Vec<CourierServiceOption>>),
        ("deleteFinish.json", all::<ProductCatalog>),
        ("deleteMaterial.json", all::<ProductCatalog>),
        ("deletePickupLocation.json", all::<Vec<ShopPickupLocation>>),
        ("deletePrintingMethod.json", all::<ProductCatalog>),
        ("deleteRule.json", all::<CompatibilityRuleset>),
        ("deleteShowcaseListing.json", all::<ProductCatalog>),
        ("editOrderLine.json", all::<OrderView>),
        ("errors.json", facade_errors),
        ("generateProductionPdf.json", all::<ProductionOutput>),
        ("getCatalog.json", all::<ProductCatalog>),
        ("getCustomerDetail.json", all::<CustomerDetailView>),
        (
            "getDashboardSummary.json",
            all::<BackofficeDashboardSummary>,
        ),
        ("getOrder.json", all::<OrderView>),
        ("getRuleset.json", all::<CompatibilityRuleset>),
        (
            "getStoreDeliverySettings.json",
            all::<StoreDeliverySettingsView>,
        ),
        ("grantCustomerPaymentTerms.json", all::<CustomerView>),
        ("listAgreements.json", all::<Vec<CustomerPriceAgreement>>),
        ("listCostSheets.json", all::<Vec<ProductionCostSheet>>),
        ("listCustomers.json", all::<Vec<CustomerView>>),
        ("listOrderArtwork.json", all::<Vec<ArtworkSubmissionView>>),
        ("listOrderDesignSnapshots.json", all::<Vec<DesignSnapshot>>),
        (
            "listOrderProductionOutputs.json",
            all::<Vec<ProductionOutput>>,
        ),
        ("listOrders.json", all::<Vec<OrderView>>),
        ("listPricelists.json", all::<Vec<Pricelist>>),
        ("listProductionProfiles.json", all::<Vec<ProductionProfile>>),
        ("listPromoCodes.json", all::<Vec<PromoCode>>),
        ("listStaffMembers.json", all::<Vec<StaffMemberView>>),
        ("loginStaff.json", all::<StaffAuthResult>),
        ("lookupCompany.json", all::<RegisteredCompany>),
        ("markOrderPaymentStatus.json", all::<OrderView>),
        ("putOrderOnHold.json", all::<OrderView>),
        ("receiveUpload.json", all::<UploadReceipt>),
        ("registerCustomer.json", all::<CustomerView>),
        ("rejectArtwork.json", all::<ArtworkSubmissionView>),
        ("requestArtworkChanges.json", all::<ArtworkSubmissionView>),
        ("rerunArtworkPreflight.json", all::<ArtworkSubmissionView>),
        ("resumeOrderFromHold.json", all::<OrderView>),
        ("saveAgreement.json", all::<CustomerPriceAgreement>),
        ("saveCostSheet.json", all::<ProductionCostSheet>),
        ("savePricelist.json", all::<Pricelist>),
        ("savePromoCode.json", all::<PromoCode>),
        ("setPromoCodeActive.json", all::<PromoCode>),
        ("setStaffActive.json", all::<StaffMemberView>),
        ("simulateMargin.json", all::<MarginSimulationResult>),
        ("suspendCustomer.json", all::<CustomerView>),
        ("updateCustomerProfile.json", all::<CustomerView>),
        ("updateStaffRoles.json", all::<StaffMemberView>),
        (
            "uploadStaffArtworkRevision.json",
            all::<ArtworkSubmissionView>,
        ),
        (
            "uploadStaffOrderLineArtwork.json",
            all::<ArtworkSubmissionView>,
        ),
        (
            "upsertBankAccount.json",
            all::<BTreeMap<Currency, BankAccountConfig>>,
        ),
        ("upsertCategory.json", all::<ProductCatalog>),
        ("upsertCourierOption.json", all::<Vec<CourierServiceOption>>),
        ("upsertFinish.json", all::<ProductCatalog>),
        ("upsertMaterial.json", all::<ProductCatalog>),
        ("upsertPickupLocation.json", all::<Vec<ShopPickupLocation>>),
        ("upsertPrintingMethod.json", all::<ProductCatalog>),
        ("upsertRule.json", all::<CompatibilityRuleset>),
        ("upsertShowcaseListing.json", all::<ProductCatalog>),
        ("validateStaffSession.json", all::<StaffAuthResult>),
    ]
}

fn check_dir(dir: &str, table: Vec<(&'static str, Check)>) {
    let names: Vec<&str> = table.iter().map(|(n, _)| *n).collect();
    for entry in std::fs::read_dir(fixtures_dir().join(dir)).unwrap() {
        let entry = entry.unwrap();
        if entry.file_type().unwrap().is_dir() {
            continue;
        }
        let name = entry.file_name().to_string_lossy().into_owned();
        assert!(
            names.contains(&name.as_str()),
            "fixture {dir}/{name} has no round-trip test"
        );
    }
    for (name, check) in table {
        check(&format!("{dir}/{name}"));
    }
}

#[test]
fn every_type_fixture_round_trips() {
    check_dir("backoffice", type_fixtures());
}

#[test]
fn every_facade_fixture_round_trips() {
    check_dir("backoffice/facade", facade_fixtures());
}

fn samples(path: &str) -> Vec<Value> {
    match read_fixture(path) {
        Value::Array(items) => items,
        other => panic!("{path}: expected an array, got {other}"),
    }
}

/// `ApiError-BackofficeError.json`: the envelope round-trips and its message is the error's `message()`.
fn api_errors(path: &str) {
    assert_json_roundtrip_all::<ApiError<BackofficeError>>(path);
    for item in samples(path) {
        let env: ApiError<BackofficeError> = serde_json::from_value(item).unwrap();
        assert_eq!(env.message, env.error.message());
    }
}

/// `BackofficeError.messages.json`: `{value, message, status}` — Scala `message` and `ApiConventions.statusOf`.
fn messages(path: &str) {
    for item in samples(path) {
        assert_roundtrip_value::<BackofficeError>(&item["value"]);
        let e: BackofficeError = serde_json::from_value(item["value"].clone()).unwrap();
        assert_eq!(
            Value::String(e.message()),
            item["message"],
            "message of {}",
            item["value"]
        );
        assert_eq!(Value::String(e.to_string()), item["message"]);
        assert_eq!(
            status_of(&e).as_u16() as u64,
            item["status"].as_u64().unwrap(),
            "status of {}",
            item["value"]
        );
    }
}

/// `facade/errors.json`: `{method, status, envelope}` per typed error the scenario provoked.
fn facade_errors(path: &str) {
    for item in samples(path) {
        assert_roundtrip_value::<ApiError<BackofficeError>>(&item["envelope"]);
        let env: ApiError<BackofficeError> =
            serde_json::from_value(item["envelope"].clone()).unwrap();
        assert_eq!(env.message, env.error.message(), "{}", item["method"]);
        assert_eq!(
            status_of(&env.error).as_u16() as u64,
            item["status"].as_u64().unwrap(),
            "{}",
            item["method"]
        );
    }
}

#[test]
fn unauthenticated_reason_defaults() {
    let e: BackofficeError = serde_json::from_str(r#"{"Unauthenticated":{}}"#).unwrap();
    assert_eq!(e, BackofficeError::unauthenticated());
    assert_eq!(e.message(), "Authentication required");
}

#[test]
fn request_defaults() {
    let p: StaffArtworkUploadPayload =
        serde_json::from_str(r#"{"file":{"original":"upl_0123456789abcdef0123456789abcdef"}}"#)
            .unwrap();
    assert_eq!(p.resolution_dpi, 300);
    assert_eq!(p.bleed_mm, 3);
    assert_eq!(p.page_count, None);
    assert!(p.fonts_embedded);
    let n: NoteRequest = serde_json::from_str("{}").unwrap();
    assert_eq!(n.note, None);
    let a: ApproveArtworkRequest = serde_json::from_str("{}").unwrap();
    assert!(!a.override_failures);
    let m: MarginSimulationCmd = serde_json::from_str(
        r#"{"categoryId":"cat-flyers","presetId":"p","quantity":10,"currency":"CZK"}"#,
    )
    .unwrap();
    assert_eq!(m.speed, mp_shared::ManufacturingSpeed::Standard);
}

#[test]
fn api_paths() {
    use mp_artwork::{PartNumber, UploadId};
    let id = UploadId::unchecked("upl_0123456789abcdef0123456789abcdef");
    assert_eq!(
        BackofficeApi::upload_parts(&id),
        "/api/v1/admin/uploads/upl_0123456789abcdef0123456789abcdef/parts/"
    );
    assert_eq!(
        BackofficeApi::upload_part(&id, PartNumber::unchecked(2)),
        "/api/v1/admin/uploads/upl_0123456789abcdef0123456789abcdef/parts/2"
    );
    assert_eq!(
        BackofficeApi::production_file_download(
            &mp_design::ProductionOutputId::unchecked("pout-61"),
            mp_design::ProductionFileRole::Print
        ),
        "/api/v1/admin/production-outputs/pout-61/files/Print"
    );
}
