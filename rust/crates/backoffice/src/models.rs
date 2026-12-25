//! Scala `BackofficeModels.scala` (`01-c-api`): the backoffice error, staff auth / dashboard / customer-detail /
//! margin-simulation / store-settings views. Serde = the Scala `BackofficeApiCodecs` JSON.

use std::collections::BTreeMap;

use mp_artwork::{ArtworkError, ArtworkSubmissionView, ColorSpace, ExtractedFileSpecs, FileUpload};
use mp_catalog::{CatalogError, PresetId};
use mp_customers::{CompanyLookupError, CustomerError, CustomerView};
use mp_design::DesignError;
use mp_identity::{AuthSession, EmployeePrincipal, IdentityError, RoleSet};
use mp_ordering::{
    BankAccountConfig, CourierServiceOption, OrderError, OrderNumber, OrderStatus, OrderView,
    ShopPickupLocation,
};
use mp_pricing::{CustomerPriceAgreement, MarginAnalysis, PriceQuote, PricingError};
use mp_shared::{
    CategoryId, Currency, CustomerId, CustomerTier, Dimension2D, LocalizedString,
    ManufacturingSpeed, NonNegativeMm, OrderId, Quantity,
};
use serde::{Deserialize, Serialize};

// ── Errors ───────────────────────────────────────────────────────────────────

/// Scala `BackofficeError`. Wire: wrapped `{"Case": {…}}`; `message()` = the Scala `message`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
#[error("{}", self.message())]
pub enum BackofficeError {
    /// Scala default reason `"Authentication required"` ([`BackofficeError::unauthenticated`]).
    Unauthenticated {
        #[serde(default = "default_unauthenticated_reason")]
        reason: String,
    },
    Forbidden {
        required_roles: RoleSet,
        actual_roles: RoleSet,
    },
    NotAnEmployeeSession {},
    CatalogFailure {
        error: CatalogError,
    },
    PricingFailure {
        error: PricingError,
    },
    CustomerFailure {
        error: CustomerError,
    },
    IdentityFailure {
        error: IdentityError,
    },
    OrderFailure {
        error: OrderError,
    },
    ArtworkFailure {
        error: ArtworkError,
    },
    DesignFailure {
        error: DesignError,
    },
    CompanyLookupFailure {
        error: CompanyLookupError,
    },
    PresetNotFound {
        category_id: CategoryId,
        preset_id: PresetId,
    },
}

/// Scala `Unauthenticated(reason: String = "Authentication required")`.
pub const AUTHENTICATION_REQUIRED: &str = "Authentication required";

fn default_unauthenticated_reason() -> String {
    AUTHENTICATION_REQUIRED.to_string()
}

fn roles_text(roles: &RoleSet) -> String {
    roles
        .iter()
        .map(|r| r.name())
        .collect::<Vec<_>>()
        .join(", ")
}

impl BackofficeError {
    /// `Unauthenticated()` — no (or a non-bearer) `Authorization` header.
    pub fn unauthenticated() -> BackofficeError {
        BackofficeError::Unauthenticated {
            reason: default_unauthenticated_reason(),
        }
    }

    /// The Scala `message` text.
    pub fn message(&self) -> String {
        match self {
            BackofficeError::Unauthenticated { reason } => reason.clone(),
            BackofficeError::Forbidden {
                required_roles,
                actual_roles,
            } => format!(
                "Access denied: requires one of [{}], but caller has [{}]",
                roles_text(required_roles),
                roles_text(actual_roles)
            ),
            BackofficeError::NotAnEmployeeSession {} => {
                "Backoffice requires an employee account".to_string()
            }
            BackofficeError::CatalogFailure { error } => error.message(),
            BackofficeError::PricingFailure { error } => error.message(),
            BackofficeError::CustomerFailure { error } => error.message(),
            BackofficeError::IdentityFailure { error } => error.message(),
            BackofficeError::OrderFailure { error } => error.message(),
            BackofficeError::ArtworkFailure { error } => error.message(),
            BackofficeError::DesignFailure { error } => error.message(),
            BackofficeError::CompanyLookupFailure { error } => error.message(),
            BackofficeError::PresetNotFound {
                category_id,
                preset_id,
            } => format!(
                "Preset '{}' not found in category '{}'",
                preset_id.value(),
                category_id.value()
            ),
        }
    }
}

// ── Staff Auth & Dashboard Models ────────────────────────────────────────────

/// Scala `StaffAuthResult(session, employee: Principal.Employee)`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StaffAuthResult {
    pub session: AuthSession,
    pub employee: EmployeePrincipal,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackofficeDashboardSummary {
    pub total_orders: i32,
    pub orders_awaiting_intake: i32,
    pub orders_awaiting_payment: i32,
    pub orders_accepted: i32,
    pub orders_in_production: i32,
    pub orders_ready_for_dispatch: i32,
    pub orders_on_hold: i32,
    pub orders_completed: i32,
    #[serde(rename = "pendingB2BCustomers")]
    pub pending_b2b_customers: i32,
    pub total_customers: i32,
    pub active_promo_codes: i32,
    pub catalog_category_count: i32,
    pub catalog_material_count: i32,
    #[serde(default)]
    pub recent_orders: Vec<OrderView>,
    #[serde(default)]
    pub pending_customers: Vec<CustomerView>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerArtworkEntry {
    pub artwork: ArtworkSubmissionView,
    pub order_id: OrderId,
    pub order_number: OrderNumber,
    pub order_status: OrderStatus,
    pub line_index: i32,
    pub product_name: LocalizedString,
}

/// Staff artwork submission: the staged uploads to claim (`file`, see `BackofficeFacade::begin_upload`) plus the
/// print specifications. Name, format and size come from the verified upload.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StaffArtworkUploadPayload {
    pub file: FileUpload,
    #[serde(default = "default_resolution_dpi")]
    pub resolution_dpi: i32,
    #[serde(default = "default_bleed_mm")]
    pub bleed_mm: i32,
    #[serde(default = "default_color_space")]
    pub color_space: ColorSpace,
    pub page_count: Option<i32>,
    #[serde(default = "default_true")]
    pub fonts_embedded: bool,
}

fn default_resolution_dpi() -> i32 {
    300
}
fn default_bleed_mm() -> i32 {
    3
}
fn default_color_space() -> ColorSpace {
    ColorSpace::CMYK
}
fn default_true() -> bool {
    true
}

impl StaffArtworkUploadPayload {
    /// The payload with the Scala defaults (300 DPI, 3 mm bleed, CMYK, no page count, fonts embedded).
    pub fn new(file: FileUpload) -> StaffArtworkUploadPayload {
        StaffArtworkUploadPayload {
            file,
            resolution_dpi: default_resolution_dpi(),
            bleed_mm: default_bleed_mm(),
            color_space: default_color_space(),
            page_count: None,
            fonts_embedded: true,
        }
    }

    /// Scala `extractedSpecs(trimSize, pageCount)`.
    pub fn extracted_specs(&self, trim_size: Dimension2D, page_count: i32) -> ExtractedFileSpecs {
        ExtractedFileSpecs {
            resolution_dpi: self.resolution_dpi,
            trim_size,
            bleed: NonNegativeMm::unchecked_int(self.bleed_mm.max(0)),
            color_space: self.color_space,
            page_count,
            fonts_embedded: self.fonts_embedded,
            has_unflattened_transparency: false,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerDetailView {
    pub customer: CustomerView,
    #[serde(default)]
    pub orders: Vec<OrderView>,
    #[serde(default)]
    pub agreements: Vec<CustomerPriceAgreement>,
    #[serde(default)]
    pub artworks: Vec<CustomerArtworkEntry>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MarginSimulationCmd {
    pub category_id: CategoryId,
    pub preset_id: PresetId,
    pub quantity: Quantity,
    pub currency: Currency,
    #[serde(default = "default_speed")]
    pub speed: ManufacturingSpeed,
    pub customer_id: Option<CustomerId>,
    pub customer_tier: Option<CustomerTier>,
    pub promo_code: Option<String>,
}

fn default_speed() -> ManufacturingSpeed {
    ManufacturingSpeed::Standard
}

impl MarginSimulationCmd {
    /// The command with the Scala defaults (`Standard` speed, no customer, tier or promo code).
    pub fn new(
        category_id: CategoryId,
        preset_id: PresetId,
        quantity: Quantity,
        currency: Currency,
    ) -> MarginSimulationCmd {
        MarginSimulationCmd {
            category_id,
            preset_id,
            quantity,
            currency,
            speed: default_speed(),
            customer_id: None,
            customer_tier: None,
            promo_code: None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MarginSimulationResult {
    pub quote: PriceQuote,
    pub margin: MarginAnalysis,
    pub sheets_used_total: i32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StoreDeliverySettingsView {
    #[serde(default)]
    pub pickup_locations: Vec<ShopPickupLocation>,
    #[serde(default)]
    pub couriers_by_currency: BTreeMap<Currency, Vec<CourierServiceOption>>,
    #[serde(default)]
    pub bank_accounts: BTreeMap<Currency, BankAccountConfig>,
}
