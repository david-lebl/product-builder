//! Wire compatibility with the Scala codecs (`StorefrontApiCodecs`): every golden fixture in
//! `rust/fixtures/storefront/` (types, `ApiError-StorefrontError.json`, `StorefrontError.messages.json`, and the
//! facade results / typed errors of `facade/`) round-trips through its Rust type, messages and statuses included.
//! A fixture file without a mapping fails the test.

use std::path::Path;

use indexmap::IndexMap;
use rust_decimal::Decimal;
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::Value;

use mp_api_kernel::{ApiError, UploadInstruction, UploadReceipt, status_of};
use mp_artwork::ArtworkSubmissionView;
use mp_catalog::{Finish, FinishType, ProductCatalog, ShowcaseListing};
use mp_customers::{CustomerView, RegisteredCompany};
use mp_design::{DesignAssetRecord, DesignProject, DesignSummary};
use mp_identity::OtpChallengeView;
use mp_ordering::{CartView, OrderView, PaymentInstructions};
use mp_shared::testing::{fixtures_dir, json_diff, read_fixture, roundtrip_value};
use mp_storefront::http::api::*;
use mp_storefront::*;
use pretty_assertions::assert_eq;

/// JSON fields holding Scala `Set`s: written in Scala's (hash / insertion) order, sorted or insertion-ordered in
/// Rust, so they are compared as multisets.
const SET_FIELDS: [&str; 1] = ["allowed"];

/// `value` with the arrays of [`SET_FIELDS`] sorted.
fn normalize_sets(value: &Value) -> Value {
    match value {
        Value::Object(m) => Value::Object(
            m.iter()
                .map(|(k, v)| {
                    let v = normalize_sets(v);
                    let v = match v {
                        Value::Array(mut a) if SET_FIELDS.contains(&k.as_str()) => {
                            a.sort_by_key(|x| x.to_string());
                            Value::Array(a)
                        }
                        other => other,
                    };
                    (k.clone(), v)
                })
                .collect(),
        ),
        Value::Array(a) => Value::Array(a.iter().map(normalize_sets).collect()),
        other => other.clone(),
    }
}

/// Decode → encode of `json` as `T` gives `json` back (set fields compared as multisets).
fn assert_same<T: Serialize + DeserializeOwned>(json: &Value, what: &str) {
    let back = roundtrip_value::<T>(json);
    let diffs = json_diff(&normalize_sets(json), &normalize_sets(&back), false);
    assert!(
        diffs.is_empty(),
        "{what} ({}): {diffs:#?}",
        std::any::type_name::<T>()
    );
}

fn check<T: Serialize + DeserializeOwned>(file: &str) {
    for (i, v) in array(file).iter().enumerate() {
        assert_same::<T>(v, &format!("{file}[{i}]"));
    }
}

/// Round-trips a top-level fixture file; `false` when the file name is not mapped.
fn roundtrip(file: &str) -> bool {
    match file {
        "AddToCartRequest.json" => check::<AddToCartRequest>(file),
        "ApiError-StorefrontError.json" => check_envelopes(file),
        "ApplyPromoRequest.json" => check::<ApplyPromoRequest>(file),
        "ArtworkUploadPayload.json" => check::<ArtworkUploadPayload>(file),
        "CartLineConfiguration.json" => check::<CartLineConfiguration>(file),
        "CartResponse.json" => check::<CartResponse>(file),
        "CheckDesignAssetsRequest.json" => check::<CheckDesignAssetsRequest>(file),
        "CheckDesignAssetsResponse.json" => check::<CheckDesignAssetsResponse>(file),
        "CheckoutConfirmation.json" => check::<CheckoutConfirmation>(file),
        "CheckoutOptionsRequest.json" => check::<CheckoutOptionsRequest>(file),
        "CheckoutOptionsView.json" => check::<CheckoutOptionsView>(file),
        "CheckoutPreview.json" => check::<CheckoutPreview>(file),
        "CheckoutPreviewRequest.json" => check::<CheckoutPreviewRequest>(file),
        "CheckoutSource.json" => check::<CheckoutSource>(file),
        "CompatibleFinishesRequest.json" => check::<CompatibleFinishesRequest>(file),
        "ConfigureAndQuoteRequest.json" => check::<ConfigureAndQuoteRequest>(file),
        "CreateDesignRequest.json" => check::<CreateDesignRequest>(file),
        "DraftArtworkRequest.json" => check::<DraftArtworkRequest>(file),
        "DuplicateDesignRequest.json" => check::<DuplicateDesignRequest>(file),
        "ExchangeRateQuote.json" => check::<ExchangeRateQuote>(file),
        "FinishLimitsRequest.json" => check::<FinishLimitsRequest>(file),
        "List-ArtworkSubmissionView.json" => check::<Vec<ArtworkSubmissionView>>(file),
        "List-DesignSummary.json" => check::<Vec<DesignSummary>>(file),
        "List-Finish.json" => check::<Vec<Finish>>(file),
        "List-OrderView.json" => check::<Vec<OrderView>>(file),
        "List-ShowcaseListing.json" => check::<Vec<ShowcaseListing>>(file),
        "Map-FinishType-BigDecimal.json" => check::<IndexMap<FinishType, Decimal>>(file),
        "OrderLineArtworkRequest.json" => check::<OrderLineArtworkRequest>(file),
        "OtpRequest.json" => check::<OtpRequest>(file),
        "OtpVerifyRequest.json" => check::<OtpVerifyRequest>(file),
        "PasswordLoginRequest.json" => check::<PasswordLoginRequest>(file),
        "PriceMatrix.json" => check::<PriceMatrix>(file),
        "PriceMatrixRequest.json" => check::<PriceMatrixRequest>(file),
        "PricePresetRequest.json" => check::<PricePresetRequest>(file),
        "ProductBuilderQuoteResult.json" => check::<ProductBuilderQuoteResult>(file),
        "ProductionNoteRequest.json" => check::<ProductionNoteRequest>(file),
        "RegisterDesignAssetRequest.json" => check::<RegisterDesignAssetRequest>(file),
        "RenameDesignRequest.json" => check::<RenameDesignRequest>(file),
        "SaveDesignRequest.json" => check::<SaveDesignRequest>(file),
        "ShopperSession.json" => check::<ShopperSession>(file),
        "SignedIn.json" => check::<SignedIn>(file),
        "StorefrontError.json" => check::<StorefrontError>(file),
        "StorefrontError.messages.json" => check_messages(file),
        "SubmitCheckoutCmd.json" => check::<SubmitCheckoutCmd>(file),
        "UpdateAddressesRequest.json" => check::<UpdateAddressesRequest>(file),
        "UpdateCartLineRequest.json" => check::<UpdateCartLineRequest>(file),
        "UpdateCopiesRequest.json" => check::<UpdateCopiesRequest>(file),
        _ => return false,
    }
    true
}

/// Round-trips a `facade/<method>.json` file as the type its HTTP route answers; `false` when not mapped.
fn roundtrip_facade(file: &str) -> bool {
    let f = format!("facade/{file}");
    let f = f.as_str();
    match file {
        "addConfiguredProductToCart.json"
        | "applyCartPromo.json"
        | "updateCartLineConfiguration.json"
        | "updateCartLineCopies.json" => check::<CartView>(f),
        "beginUpload.json" => check::<UploadInstruction>(f),
        "receiveUpload.json" => check::<UploadReceipt>(f),
        "checkDesignAssets.json" => check::<CheckDesignAssetsResponse>(f),
        "compatibleFinishes.json" => check::<Vec<Finish>>(f),
        "configureAndQuote.json" | "pricePreset.json" => check::<ProductBuilderQuoteResult>(f),
        "createDesign.json"
        | "duplicateDesign.json"
        | "getDesign.json"
        | "renameDesign.json"
        | "saveDesign.json" => check::<DesignProject>(f),
        "currentSession.json" | "logout.json" | "startSession.json" => check::<ShopperSession>(f),
        "finishParameterLimits.json" => check::<IndexMap<FinishType, Decimal>>(f),
        "getCart.json" | "removeCartLine.json" | "removeCartPromo.json" => check::<CartResponse>(f),
        "getCartLineConfiguration.json" => check::<CartLineConfiguration>(f),
        "getCatalog.json" => check::<ProductCatalog>(f),
        "getCheckoutOptions.json" => check::<CheckoutOptionsView>(f),
        "getExchangeRate.json" => check::<ExchangeRateQuote>(f),
        "getOrder.json" | "linkGuestOrderToAccount.json" | "updateOrderLineProductionNote.json" => {
            check::<OrderView>(f)
        }
        "getOrderPaymentInstructions.json" => check::<PaymentInstructions>(f),
        "listMyDesigns.json" => check::<Vec<DesignSummary>>(f),
        "listMyOrders.json" => check::<Vec<OrderView>>(f),
        "listOrderArtworks.json" => check::<Vec<ArtworkSubmissionView>>(f),
        "listShowcaseListings.json" => check::<Vec<ShowcaseListing>>(f),
        "loginWithPassword.json" | "verifyOtp.json" => check::<SignedIn>(f),
        "lookupCompany.json" => check::<RegisteredCompany>(f),
        "previewCheckout.json" => check::<CheckoutPreview>(f),
        "quotePriceMatrix.json" => check::<PriceMatrix>(f),
        "registerDesignAsset.json" => check::<DesignAssetRecord>(f),
        "requestCustomerOtp.json" => check::<OtpChallengeView>(f),
        "reuploadOrderArtwork.json" | "uploadDraftArtwork.json" | "uploadOrderLineArtwork.json" => {
            check::<ArtworkSubmissionView>(f)
        }
        "submitCheckout.json" => check::<CheckoutConfirmation>(f),
        "updateMyAddresses.json" => check::<CustomerView>(f),
        "errors.json" => check_facade_errors(f),
        _ => return false,
    }
    true
}

fn array(file: &str) -> Vec<Value> {
    match read_fixture(format!("storefront/{file}")) {
        Value::Array(v) => v,
        other => panic!("{file}: expected an array, got {other}"),
    }
}

/// `{value, message, status}` per error: the value round-trips, `message()` is the Scala text, `status_of` the
/// Scala `ApiConventions.statusOf`.
fn check_messages(file: &str) {
    for entry in array(file) {
        let value = &entry["value"];
        assert_same::<StorefrontError>(value, file);
        let e: StorefrontError = serde_json::from_value(value.clone()).unwrap();
        assert_eq!(e.message(), entry["message"].as_str().unwrap(), "{value}");
        assert_eq!(
            status_of(&e).as_u16() as u64,
            entry["status"].as_u64().unwrap(),
            "{value}"
        );
    }
}

/// `{"message", "error"}` envelopes: round trip, and the message is the error's.
fn check_envelopes(file: &str) {
    for envelope in array(file) {
        assert_same::<ApiError<StorefrontError>>(&envelope, file);
        let e: ApiError<StorefrontError> = serde_json::from_value(envelope.clone()).unwrap();
        assert_eq!(e.message, e.error.message());
    }
}

/// `{method, status, envelope}` per typed error the scenario provoked.
fn check_facade_errors(file: &str) {
    for entry in array(file) {
        let envelope = &entry["envelope"];
        assert_same::<ApiError<StorefrontError>>(envelope, file);
        let e: ApiError<StorefrontError> = serde_json::from_value(envelope.clone()).unwrap();
        assert_eq!(e.message, e.error.message(), "{}", entry["method"]);
        assert_eq!(
            status_of(&e.error).as_u16() as u64,
            entry["status"].as_u64().unwrap(),
            "{}",
            entry["method"]
        );
    }
}

fn json_files(dir: &Path) -> Vec<String> {
    let mut names: Vec<String> = std::fs::read_dir(dir)
        .unwrap()
        .filter_map(|e| {
            let e = e.unwrap();
            let name = e.file_name().into_string().unwrap();
            (e.file_type().unwrap().is_file() && name.ends_with(".json")).then_some(name)
        })
        .collect();
    names.sort();
    names
}

#[test]
fn every_storefront_fixture_round_trips() {
    let unmapped: Vec<String> = json_files(&fixtures_dir().join("storefront"))
        .into_iter()
        .filter(|f| !roundtrip(f))
        .collect();
    assert!(
        unmapped.is_empty(),
        "fixture files without a Rust type: {unmapped:?}"
    );
}

#[test]
fn every_facade_fixture_round_trips() {
    let unmapped: Vec<String> = json_files(&fixtures_dir().join("storefront/facade"))
        .into_iter()
        .filter(|f| !roundtrip_facade(f))
        .collect();
    assert!(
        unmapped.is_empty(),
        "facade fixture files without a Rust type: {unmapped:?}"
    );
}
