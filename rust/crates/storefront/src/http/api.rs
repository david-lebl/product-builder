//! Scala `modules/storefront/01-i-http-api`: the URL layout (`StorefrontApi`) and the wire DTOs
//! (`StorefrontApiModels`, encoded like `StorefrontApiCodecs`).

use std::collections::BTreeMap;

use indexmap::IndexSet;
use serde::{Deserialize, Serialize};

use mp_api_kernel::conventions;
use mp_artwork::{PartNumber, UploadId};
use mp_catalog::{ConfigureProductCmd, PresetId, ProductSpecs};
use mp_design::{AssetId, DesignAssetRecord, DesignDocument};
use mp_identity::{LoginIdentifier, OtpChallengeId, OtpCode};
use mp_ordering::{CartView, DeliveryOptionChoice};
use mp_shared::{
    Address, ArtworkId, CategoryId, ComponentKey, Currency, DesignId, Dimension2D, EmailAddress,
    FinishId, Language, ManufacturingSpeed, MaterialId, NonEmptyString, PrintingMethodId, Quantity,
    Sha256Digest,
};

use crate::models::{ArtworkUploadPayload, CheckoutSource};

/// Scala `object StorefrontApi`: URL layout of `/api/v1/storefront`, shared by the routes and the HTTP clients.
pub struct StorefrontApi;

impl StorefrontApi {
    pub const BASE: &'static str = "/api/v1/storefront";

    /// Header carrying a guest order link's secret on the `/order-link` routes (kept out of URLs).
    pub const ORDER_KEY_HEADER: &'static str = "X-Order-Key";

    /// One path segment, URL-encoded (Scala `StorefrontApi.seg`).
    pub fn seg(raw: &str) -> String {
        conventions::segment(raw)
    }

    /// `BASE` + `/` + the segments.
    pub fn path(segments: &[&str]) -> String {
        std::iter::once(Self::BASE)
            .chain(segments.iter().copied())
            .collect::<Vec<_>>()
            .join("/")
    }

    /// Prefix of the part URLs of a staged upload sent through the API: `PUT {upload_parts(id)}{n}`.
    pub fn upload_parts(id: &UploadId) -> String {
        Self::path(&["uploads", &Self::seg(id.value()), "parts"]) + "/"
    }

    /// Where part `part` of a staged upload is `PUT` when it travels through the API.
    pub fn upload_part(id: &UploadId, part: PartNumber) -> String {
        format!("{}{}", Self::upload_parts(id), part.value())
    }

    /// Authenticated download URL of an owned Design Studio photo asset.
    pub fn design_asset_download(asset_id: &AssetId) -> String {
        Self::path(&["designs", "assets", &Self::seg(asset_id.value())])
    }
}

fn standard() -> ManufacturingSpeed {
    ManufacturingSpeed::Standard
}
fn one() -> Quantity {
    Quantity::ONE
}
fn en() -> Language {
    Language::En
}

// ── Storefront request bodies ────────────────────────────────────────────────

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompatibleFinishesRequest {
    pub category_id: CategoryId,
    pub component_key: ComponentKey,
    pub material_id: MaterialId,
    pub printing_method_id: Option<PrintingMethodId>,
    #[serde(default)]
    pub already_selected_finish_ids: IndexSet<FinishId>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FinishLimitsRequest {
    pub category_id: CategoryId,
    pub component_key: ComponentKey,
    pub material_id: MaterialId,
    pub printing_method_id: Option<PrintingMethodId>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConfigureAndQuoteRequest {
    pub cmd: ConfigureProductCmd,
    pub currency: Currency,
    #[serde(default = "standard")]
    pub speed: ManufacturingSpeed,
    pub promo_code: Option<String>,
    #[serde(default = "en")]
    pub lang: Language,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PricePresetRequest {
    pub category_id: CategoryId,
    pub preset_id: PresetId,
    pub currency: Currency,
    #[serde(default = "standard")]
    pub speed: ManufacturingSpeed,
    pub specs_override: Option<ProductSpecs>,
    #[serde(default = "en")]
    pub lang: Language,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PriceMatrixRequest {
    pub cmd: ConfigureProductCmd,
    #[serde(default)]
    pub quantities: Vec<Quantity>,
    pub currency: Currency,
    pub promo_code: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PasswordLoginRequest {
    pub email: EmailAddress,
    pub password: NonEmptyString,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OtpRequest {
    pub identifier: LoginIdentifier,
    #[serde(default = "en")]
    pub language: Language,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OtpVerifyRequest {
    pub challenge_id: OtpChallengeId,
    pub code: OtpCode,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AddToCartRequest {
    pub cmd: ConfigureProductCmd,
    pub currency: Currency,
    #[serde(default = "standard")]
    pub speed: ManufacturingSpeed,
    #[serde(default = "one")]
    pub copies: Quantity,
    #[serde(default)]
    pub artwork_ids: BTreeMap<ComponentKey, ArtworkId>,
    pub production_note: Option<String>,
}

/// Re-configures a cart line in place (its copies stay).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateCartLineRequest {
    pub cmd: ConfigureProductCmd,
    pub currency: Currency,
    #[serde(default = "standard")]
    pub speed: ManufacturingSpeed,
    #[serde(default)]
    pub artwork_ids: BTreeMap<ComponentKey, ArtworkId>,
    pub production_note: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateCopiesRequest {
    pub copies: Quantity,
}

/// Sets (or clears, with `None` / blank) a cart or order line's production instructions.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductionNoteRequest {
    pub note: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ApplyPromoRequest {
    pub code: String,
}

/// The session's cart, absent while the shopper has none (`{}`).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CartResponse {
    pub cart: Option<CartView>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckoutOptionsRequest {
    pub source: CheckoutSource,
    pub currency: Currency,
    pub promo_code: Option<String>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckoutPreviewRequest {
    pub source: CheckoutSource,
    pub currency: Currency,
    pub delivery_choice: Option<DeliveryOptionChoice>,
    pub promo_code: Option<String>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateAddressesRequest {
    pub billing_address: Address,
    #[serde(default)]
    pub shipping_addresses: Vec<Address>,
    pub default_shipping_index: Option<i32>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DraftArtworkRequest {
    pub component_key: ComponentKey,
    pub expected_trim_size: Dimension2D,
    pub expected_page_count: Option<i32>,
    pub payload: ArtworkUploadPayload,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OrderLineArtworkRequest {
    pub line_index: i32,
    pub component_key: ComponentKey,
    pub payload: ArtworkUploadPayload,
}

// ── Design Studio request / response bodies ──────────────────────────────────

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateDesignRequest {
    pub id: DesignId,
    pub name: String,
    pub document: DesignDocument,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SaveDesignRequest {
    pub expected_revision: i64,
    pub name: String,
    pub document: DesignDocument,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenameDesignRequest {
    pub name: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateDesignRequest {
    pub name: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckDesignAssetsRequest {
    #[serde(default)]
    pub sha256s: Vec<Sha256Digest>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckDesignAssetsResponse {
    #[serde(default)]
    pub assets: Vec<DesignAssetRecord>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegisterDesignAssetRequest {
    pub upload_id: UploadId,
    pub pixel_width: i32,
    pub pixel_height: i32,
}
