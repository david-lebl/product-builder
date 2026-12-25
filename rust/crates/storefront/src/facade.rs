//! Scala `StorefrontFacade` (`modules/storefront/01-c-api`): the storefront BFF port the HTTP routes and the
//! clients are written against.

use std::collections::BTreeMap;
use std::sync::Arc;

use async_trait::async_trait;
use indexmap::{IndexMap, IndexSet};
use rust_decimal::Decimal;

use mp_artwork::{
    ArtworkSubmissionView, PartNumber, UploadId, UploadProgress, UploadPurpose, UploadTicket,
};
use mp_catalog::{
    ConfigureProductCmd, Finish, FinishType, PresetId, ProductCatalog, ProductSpecs,
    ShowcaseListing,
};
use mp_customers::{CustomerView, RegisteredCompany};
use mp_design::{AssetId, DesignAssetRecord, DesignDocument, DesignProject, DesignSummary};
use mp_identity::{LoginIdentifier, OtpChallengeId, OtpChallengeView, OtpCode, SessionToken};
use mp_ordering::{
    CartView, DeliveryOptionChoice, OrderAccessKey, OrderLineId, OrderView, PaymentInstructions,
};
use mp_shared::{
    Address, ArtworkId, BlobContent, ByteSize, ByteStream, CategoryId, ComponentKey, Currency,
    DesignId, Dimension2D, EmailAddress, FinishId, Language, ManufacturingSpeed, MaterialId,
    NonEmptyString, PrintingMethodId, Quantity, Sha256Digest,
};

use crate::models::*;

/// Storefront BFF / application orchestration facade for the Product Builder frontend. Coordinates only the public
/// inbound ports of the bounded contexts (catalog, pricing, customers, identity, artwork, ordering, manufacturing
/// speed policy, design).
///
/// Scala default arguments are explicit parameters (`ManufacturingSpeed::Standard`, `Quantity::ONE`,
/// `Language::En`, empty maps, `None`).
#[async_trait]
pub trait StorefrontFacade: Send + Sync {
    // ── Catalog & Product Builder ──────────────────────────────────────────────

    async fn get_catalog(&self) -> Arc<ProductCatalog>;
    async fn list_showcase_listings(&self) -> Vec<ShowcaseListing>;
    async fn get_exchange_rate(
        &self,
        from: Currency,
        to: Currency,
    ) -> Result<ExchangeRateQuote, StorefrontError>;

    async fn compatible_finishes(
        &self,
        category_id: &CategoryId,
        component_key: &ComponentKey,
        material_id: &MaterialId,
        printing_method_id: Option<&PrintingMethodId>,
        already_selected_finish_ids: &IndexSet<FinishId>,
    ) -> Result<Vec<Finish>, StorefrontError>;

    async fn finish_parameter_limits(
        &self,
        category_id: &CategoryId,
        component_key: &ComponentKey,
        material_id: &MaterialId,
        printing_method_id: Option<&PrintingMethodId>,
    ) -> Result<IndexMap<FinishType, Decimal>, StorefrontError>;

    async fn configure_and_quote(
        &self,
        cmd: &ConfigureProductCmd,
        currency: Currency,
        speed: ManufacturingSpeed,
        session_token: Option<&SessionToken>,
        promo_code: Option<&str>,
        lang: Language,
    ) -> Result<ProductBuilderQuoteResult, StorefrontError>;

    #[allow(clippy::too_many_arguments)]
    async fn price_preset(
        &self,
        category_id: &CategoryId,
        preset_id: &PresetId,
        currency: Currency,
        speed: ManufacturingSpeed,
        specs_override: Option<ProductSpecs>,
        session_token: Option<&SessionToken>,
        lang: Language,
    ) -> Result<ProductBuilderQuoteResult, StorefrontError>;

    async fn quote_price_matrix(
        &self,
        cmd: &ConfigureProductCmd,
        quantities: &[Quantity],
        currency: Currency,
        session_token: Option<&SessionToken>,
        promo_code: Option<&str>,
    ) -> Result<PriceMatrix, StorefrontError>;

    // ── Authentication & Session ───────────────────────────────────────────────

    /// Starts a guest session. Every storefront client holds exactly one session; signing in upgrades it.
    async fn start_session(&self) -> ShopperSession;

    /// The caller's session and account. Fails when the session expired or was revoked.
    async fn current_session(
        &self,
        session_token: &SessionToken,
    ) -> Result<ShopperSession, StorefrontError>;

    /// Signs the session in: issues a customer session, moves the guest's cart, drafts and designs to the customer
    /// and revokes the previous session.
    async fn login_with_password(
        &self,
        session_token: &SessionToken,
        email: &EmailAddress,
        raw_password: &NonEmptyString,
    ) -> Result<SignedIn, StorefrontError>;

    async fn request_customer_otp(
        &self,
        identifier: LoginIdentifier,
        language: Language,
    ) -> Result<OtpChallengeView, StorefrontError>;

    /// OTP variant of [`StorefrontFacade::login_with_password`].
    async fn verify_otp(
        &self,
        session_token: &SessionToken,
        challenge_id: &OtpChallengeId,
        code: &OtpCode,
    ) -> Result<SignedIn, StorefrontError>;

    /// Ends the session and returns a fresh guest session.
    async fn logout(&self, session_token: &SessionToken) -> ShopperSession;

    // ── Company Registry (ARES) ────────────────────────────────────────────────

    /// Looks a company up by IČO or legal-entity DIČ; needs a valid storefront session (guest or customer).
    async fn lookup_company(
        &self,
        session_token: &SessionToken,
        query: &str,
    ) -> Result<RegisteredCompany, StorefrontError>;

    // ── Shopping Cart ──────────────────────────────────────────────────────────

    /// The session shopper's cart; `None` while they have none.
    async fn get_cart(
        &self,
        session_token: &SessionToken,
    ) -> Result<Option<CartView>, StorefrontError>;

    #[allow(clippy::too_many_arguments)]
    async fn add_configured_product_to_cart(
        &self,
        session_token: &SessionToken,
        cmd: &ConfigureProductCmd,
        currency: Currency,
        speed: ManufacturingSpeed,
        copies: Quantity,
        artwork_ids: &BTreeMap<ComponentKey, ArtworkId>,
        production_note: Option<&str>,
    ) -> Result<CartView, StorefrontError>;

    async fn get_cart_line_configuration(
        &self,
        session_token: &SessionToken,
        line_id: &OrderLineId,
    ) -> Result<CartLineConfiguration, StorefrontError>;

    #[allow(clippy::too_many_arguments)]
    async fn update_cart_line_configuration(
        &self,
        session_token: &SessionToken,
        line_id: &OrderLineId,
        cmd: &ConfigureProductCmd,
        currency: Currency,
        speed: ManufacturingSpeed,
        artwork_ids: &BTreeMap<ComponentKey, ArtworkId>,
        production_note: Option<&str>,
    ) -> Result<CartView, StorefrontError>;

    async fn update_cart_line_copies(
        &self,
        session_token: &SessionToken,
        line_id: &OrderLineId,
        copies: Quantity,
    ) -> Result<CartView, StorefrontError>;

    /// `None` when the removed line was the last one.
    async fn remove_cart_line(
        &self,
        session_token: &SessionToken,
        line_id: &OrderLineId,
    ) -> Result<Option<CartView>, StorefrontError>;
    async fn clear_cart(&self, session_token: &SessionToken) -> Result<(), StorefrontError>;
    async fn apply_cart_promo(
        &self,
        session_token: &SessionToken,
        promo_code: &str,
    ) -> Result<CartView, StorefrontError>;
    async fn remove_cart_promo(
        &self,
        session_token: &SessionToken,
    ) -> Result<Option<CartView>, StorefrontError>;

    // ── Checkout & Order History ───────────────────────────────────────────────

    async fn get_checkout_options(
        &self,
        session_token: &SessionToken,
        source: &CheckoutSource,
        currency: Currency,
        promo_code: Option<&str>,
    ) -> Result<CheckoutOptionsView, StorefrontError>;

    async fn preview_checkout(
        &self,
        session_token: &SessionToken,
        source: &CheckoutSource,
        currency: Currency,
        delivery_choice: Option<&DeliveryOptionChoice>,
        promo_code: Option<&str>,
    ) -> Result<CheckoutPreview, StorefrontError>;

    async fn submit_checkout(
        &self,
        session_token: &SessionToken,
        cmd: SubmitCheckoutCmd,
    ) -> Result<CheckoutConfirmation, StorefrontError>;

    async fn list_my_orders(
        &self,
        session_token: &SessionToken,
    ) -> Result<Vec<OrderView>, StorefrontError>;

    // ── Customer Self-Service (Addresses) ──────────────────────────────────────

    async fn update_my_addresses(
        &self,
        session_token: &SessionToken,
        billing_address: Address,
        shipping_addresses: Vec<Address>,
        default_shipping_index: Option<i32>,
    ) -> Result<CustomerView, StorefrontError>;

    // ── Order Self-Service ─────────────────────────────────────────────────────

    /// One order the caller can open (see [`OrderAccess`]); an unknown link fails with `OrderLinkNotFound`.
    async fn get_order(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
    ) -> Result<OrderView, StorefrontError>;

    /// Links the guest order opened by `key` to the signed-in customer's account, revoking its bearer link.
    async fn link_guest_order_to_account(
        &self,
        session_token: &SessionToken,
        key: &OrderAccessKey,
    ) -> Result<OrderView, StorefrontError>;

    async fn get_order_payment_instructions(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
    ) -> Result<PaymentInstructions, StorefrontError>;

    /// Stages an upload of exactly `size` bytes owned by the session's shopper.
    async fn begin_upload(
        &self,
        session_token: &SessionToken,
        purpose: UploadPurpose,
        file_name: NonEmptyString,
        size: ByteSize,
    ) -> Result<UploadTicket, StorefrontError>;

    /// Receives `part` of one of the session shopper's staged uploads.
    async fn receive_upload(
        &self,
        session_token: &SessionToken,
        upload_id: &UploadId,
        part: PartNumber,
        body: ByteStream,
    ) -> Result<UploadProgress, StorefrontError>;

    /// Claims `payload.file`'s staged uploads as a draft artwork of the session's shopper.
    async fn upload_draft_artwork(
        &self,
        session_token: &SessionToken,
        component_key: &ComponentKey,
        expected_trim_size: Dimension2D,
        expected_page_count: Option<i32>,
        payload: ArtworkUploadPayload,
    ) -> Result<ArtworkSubmissionView, StorefrontError>;

    /// Discards one of the session shopper's drafts (kept while a cart line still uses it).
    async fn delete_draft_artwork(
        &self,
        session_token: &SessionToken,
        artwork_id: &ArtworkId,
    ) -> Result<(), StorefrontError>;

    async fn list_order_artworks(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
    ) -> Result<Vec<ArtworkSubmissionView>, StorefrontError>;

    /// Claims `payload.file`'s staged uploads as an order line's artwork — a new revision when the component already
    /// has one.
    async fn upload_order_line_artwork(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
        line_index: i32,
        component_key: &ComponentKey,
        payload: ArtworkUploadPayload,
    ) -> Result<ArtworkSubmissionView, StorefrontError>;

    /// Sets or clears the production instructions of one of the order's lines (until the order is accepted).
    async fn update_order_line_production_note(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
        line_id: &OrderLineId,
        note: Option<String>,
    ) -> Result<OrderView, StorefrontError>;

    /// Claims `payload.file`'s staged uploads as a new revision of one of the order's artworks.
    async fn reupload_order_artwork(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
        artwork_id: &ArtworkId,
        payload: ArtworkUploadPayload,
    ) -> Result<ArtworkSubmissionView, StorefrontError>;

    // ── Design Studio ──────────────────────────────────────────────────────────

    async fn list_my_designs(
        &self,
        session_token: &SessionToken,
    ) -> Result<Vec<DesignSummary>, StorefrontError>;

    async fn get_design(
        &self,
        session_token: &SessionToken,
        id: &DesignId,
    ) -> Result<DesignProject, StorefrontError>;

    async fn create_design(
        &self,
        session_token: &SessionToken,
        id: DesignId,
        name: String,
        document: DesignDocument,
    ) -> Result<DesignProject, StorefrontError>;

    async fn save_design(
        &self,
        session_token: &SessionToken,
        id: DesignId,
        expected_revision: i64,
        name: String,
        document: DesignDocument,
    ) -> Result<DesignProject, StorefrontError>;

    async fn rename_design(
        &self,
        session_token: &SessionToken,
        id: &DesignId,
        name: &str,
    ) -> Result<DesignProject, StorefrontError>;

    async fn duplicate_design(
        &self,
        session_token: &SessionToken,
        id: &DesignId,
        name: &str,
    ) -> Result<DesignProject, StorefrontError>;

    async fn delete_design(
        &self,
        session_token: &SessionToken,
        id: &DesignId,
    ) -> Result<(), StorefrontError>;

    /// Which SHA-256 digests are already uploaded for this shopper (content-addressed dedup).
    async fn check_design_assets(
        &self,
        session_token: &SessionToken,
        sha256s: &[Sha256Digest],
    ) -> Result<BTreeMap<Sha256Digest, DesignAssetRecord>, StorefrontError>;

    /// Claims a staged `DesignAsset` upload into `designs/assets/<sha256>` and records its metadata.
    async fn register_design_asset(
        &self,
        session_token: &SessionToken,
        upload_id: &UploadId,
        pixel_width: i32,
        pixel_height: i32,
    ) -> Result<DesignAssetRecord, StorefrontError>;

    /// Opens an owned Design Studio photo original (never exposed via the public `/api/v1/blobs/`).
    async fn open_design_asset(
        &self,
        session_token: &SessionToken,
        asset_id: &AssetId,
    ) -> Result<(DesignAssetRecord, BlobContent), StorefrontError>;
}
