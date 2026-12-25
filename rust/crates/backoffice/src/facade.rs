//! Scala `BackofficeFacade.scala` (`01-c-api`): the role-based Backoffice / Admin BFF contract.

use std::collections::BTreeMap;

use async_trait::async_trait;
use mp_artwork::{
    ArtworkSubmissionView, PartNumber, UploadId, UploadProgress, UploadPurpose, UploadTicket,
};
use mp_catalog::{
    CompatibilityRule, CompatibilityRuleset, Finish, Material, PrintingMethod, ProductCatalog,
    ProductCategory, RuleId, ShowcaseListing,
};
use mp_customers::{
    CustomerFilter, CustomerView, PaymentTerms, RegisterCustomerCmd, RegisteredCompany,
    UpdateCustomerProfileCmd,
};
use mp_design::{
    DesignSnapshot, ProductionFile, ProductionFileRole, ProductionOutput, ProductionOutputId,
    ProductionProfile, ProductionProfileId,
};
use mp_identity::{CreateStaffCmd, RoleSet, SessionToken, StaffMemberView};
use mp_ordering::{
    BankAccountConfig, CourierServiceOption, DeliveryOptionId, EditOrderLineCmd, OrderFilter,
    OrderStatus, OrderView, PaymentStatus, ShopPickupLocation,
};
use mp_pricing::{
    AgreementTarget, CustomerPriceAgreement, Pricelist, ProductionCostSheet, PromoCode,
};
use mp_shared::{
    ArtworkId, BlobContent, ByteSize, ByteStream, CategoryId, ComponentKey, Currency, CustomerId,
    CustomerTier, DesignSnapshotId, DiscountCodeId, EmailAddress, EmployeeId, FinishId, MaterialId,
    NonEmptyString, OrderId, PrintingMethodId,
};

use crate::models::*;

/// Role-based Backoffice / Admin BFF orchestrating all bounded contexts via public APIs only.
///
/// Every operation (except `login_staff`) validates the `SessionToken` via `IdentityService`, verifies the caller
/// is an employee, and enforces role permissions:
/// - any staff role (`Operator`, `Prepress`, `Manager`, `Admin`): read views, notes, artwork review;
/// - intake staff (`Operator`, `Manager`, `Admin`): order acceptance, hold/resume, manual stage progression,
///   payment confirmation, cancellation (line edits also `Prepress`);
/// - `Manager` | `Admin`: catalog CRUD, pricing/agreements/promo/cost-sheet CRUD, customer management, payment
///   status overrides, store delivery/bank settings, staff directory listing;
/// - `Admin`: staff accounts & roles.
///
/// Scala default arguments are explicit (`OrderFilter::default()`, `CustomerFilter::default()`, `None`, `false`).
#[async_trait]
pub trait BackofficeFacade: Send + Sync {
    // ── 1. Staff Authentication ────────────────────────────────────────────────
    async fn login_staff(
        &self,
        email: &EmailAddress,
        raw_password: &NonEmptyString,
    ) -> Result<StaffAuthResult, BackofficeError>;
    async fn validate_staff_session(
        &self,
        token: &SessionToken,
    ) -> Result<StaffAuthResult, BackofficeError>;
    async fn logout_staff(&self, token: &SessionToken);

    // ── 2. Dashboard Summary ───────────────────────────────────────────────────
    async fn get_dashboard_summary(
        &self,
        token: &SessionToken,
    ) -> Result<BackofficeDashboardSummary, BackofficeError>;

    // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────
    async fn list_orders(
        &self,
        token: &SessionToken,
        filter: &OrderFilter,
    ) -> Result<Vec<OrderView>, BackofficeError>;
    async fn get_order(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
    ) -> Result<OrderView, BackofficeError>;
    async fn accept_order(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        note: Option<NonEmptyString>,
    ) -> Result<OrderView, BackofficeError>;
    async fn put_order_on_hold(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        reason: NonEmptyString,
    ) -> Result<OrderView, BackofficeError>;
    async fn resume_order_from_hold(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        note: Option<NonEmptyString>,
    ) -> Result<OrderView, BackofficeError>;
    async fn advance_order_stage(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        target: OrderStatus,
        note: Option<NonEmptyString>,
    ) -> Result<OrderView, BackofficeError>;
    async fn confirm_order_payment(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        note: Option<NonEmptyString>,
    ) -> Result<OrderView, BackofficeError>;
    async fn mark_order_payment_status(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        status: PaymentStatus,
        note: Option<NonEmptyString>,
    ) -> Result<OrderView, BackofficeError>;
    async fn edit_order_line(
        &self,
        token: &SessionToken,
        cmd: EditOrderLineCmd,
    ) -> Result<OrderView, BackofficeError>;
    async fn cancel_order(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        reason: NonEmptyString,
    ) -> Result<OrderView, BackofficeError>;
    async fn add_order_internal_note(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        text: NonEmptyString,
    ) -> Result<OrderView, BackofficeError>;

    // ── 4. Artwork Review ──────────────────────────────────────────────────────
    async fn list_order_artwork(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
    ) -> Result<Vec<ArtworkSubmissionView>, BackofficeError>;
    async fn approve_artwork(
        &self,
        token: &SessionToken,
        artwork_id: &ArtworkId,
        override_failures: bool,
    ) -> Result<ArtworkSubmissionView, BackofficeError>;
    async fn request_artwork_changes(
        &self,
        token: &SessionToken,
        artwork_id: &ArtworkId,
        notes: NonEmptyString,
    ) -> Result<ArtworkSubmissionView, BackofficeError>;
    async fn reject_artwork(
        &self,
        token: &SessionToken,
        artwork_id: &ArtworkId,
        reason: NonEmptyString,
    ) -> Result<ArtworkSubmissionView, BackofficeError>;
    /// Stages an upload owned by the calling staff member (staff file limits) and says where to send its bytes.
    async fn begin_upload(
        &self,
        token: &SessionToken,
        purpose: UploadPurpose,
        file_name: NonEmptyString,
        size: ByteSize,
    ) -> Result<UploadTicket, BackofficeError>;
    /// Receives `part` of one of the calling staff member's staged uploads (see `ArtworkService::receive_upload`).
    async fn receive_upload(
        &self,
        token: &SessionToken,
        upload_id: &UploadId,
        part: PartNumber,
        body: ByteStream,
    ) -> Result<UploadProgress, BackofficeError>;
    /// Claims `payload.file`'s staged uploads (the caller's) as a corrected revision.
    async fn upload_staff_artwork_revision(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        artwork_id: &ArtworkId,
        payload: StaffArtworkUploadPayload,
    ) -> Result<ArtworkSubmissionView, BackofficeError>;
    /// Claims `payload.file`'s staged uploads (the caller's) for an order line (a new revision when it has artwork).
    async fn upload_staff_order_line_artwork(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        line_index: i32,
        component_key: ComponentKey,
        payload: StaffArtworkUploadPayload,
    ) -> Result<ArtworkSubmissionView, BackofficeError>;
    async fn rerun_artwork_preflight(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        artwork_id: &ArtworkId,
    ) -> Result<ArtworkSubmissionView, BackofficeError>;

    // ── 4b. Manufacturing PDFs (Design Studio → Multi-RIP, Backoffice-Only) ────
    async fn list_production_profiles(
        &self,
        token: &SessionToken,
    ) -> Result<Vec<ProductionProfile>, BackofficeError>;
    async fn list_order_design_snapshots(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
    ) -> Result<Vec<DesignSnapshot>, BackofficeError>;
    async fn list_order_production_outputs(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
    ) -> Result<Vec<ProductionOutput>, BackofficeError>;
    async fn generate_production_pdf(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        snapshot_id: &DesignSnapshotId,
        profile_id: &ProductionProfileId,
    ) -> Result<ProductionOutput, BackofficeError>;
    async fn download_production_file(
        &self,
        token: &SessionToken,
        output_id: &ProductionOutputId,
        role: ProductionFileRole,
    ) -> Result<(ProductionFile, BlobContent), BackofficeError>;

    // ── 5. Catalog Management ──────────────────────────────────────────────────
    async fn get_catalog(&self, token: &SessionToken) -> Result<ProductCatalog, BackofficeError>;
    async fn get_ruleset(
        &self,
        token: &SessionToken,
    ) -> Result<CompatibilityRuleset, BackofficeError>;
    async fn upsert_category(
        &self,
        token: &SessionToken,
        category: ProductCategory,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn delete_category(
        &self,
        token: &SessionToken,
        id: &CategoryId,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn upsert_material(
        &self,
        token: &SessionToken,
        material: Material,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn delete_material(
        &self,
        token: &SessionToken,
        id: &MaterialId,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn upsert_finish(
        &self,
        token: &SessionToken,
        finish: Finish,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn delete_finish(
        &self,
        token: &SessionToken,
        id: &FinishId,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn upsert_printing_method(
        &self,
        token: &SessionToken,
        method: PrintingMethod,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn delete_printing_method(
        &self,
        token: &SessionToken,
        id: &PrintingMethodId,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn upsert_showcase_listing(
        &self,
        token: &SessionToken,
        listing: ShowcaseListing,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn delete_showcase_listing(
        &self,
        token: &SessionToken,
        category_id: &CategoryId,
    ) -> Result<ProductCatalog, BackofficeError>;
    async fn upsert_rule(
        &self,
        token: &SessionToken,
        rule: CompatibilityRule,
    ) -> Result<CompatibilityRuleset, BackofficeError>;
    async fn delete_rule(
        &self,
        token: &SessionToken,
        id: &RuleId,
    ) -> Result<CompatibilityRuleset, BackofficeError>;

    // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────
    async fn list_pricelists(
        &self,
        token: &SessionToken,
    ) -> Result<Vec<Pricelist>, BackofficeError>;
    async fn save_pricelist(
        &self,
        token: &SessionToken,
        pricelist: Pricelist,
    ) -> Result<Pricelist, BackofficeError>;
    async fn list_agreements(
        &self,
        token: &SessionToken,
    ) -> Result<Vec<CustomerPriceAgreement>, BackofficeError>;
    async fn save_agreement(
        &self,
        token: &SessionToken,
        agreement: CustomerPriceAgreement,
    ) -> Result<CustomerPriceAgreement, BackofficeError>;
    async fn delete_agreement(
        &self,
        token: &SessionToken,
        target: &AgreementTarget,
        currency: Currency,
    ) -> Result<(), BackofficeError>;
    async fn list_promo_codes(
        &self,
        token: &SessionToken,
    ) -> Result<Vec<PromoCode>, BackofficeError>;
    async fn save_promo_code(
        &self,
        token: &SessionToken,
        promo: PromoCode,
    ) -> Result<PromoCode, BackofficeError>;
    async fn set_promo_code_active(
        &self,
        token: &SessionToken,
        id: &DiscountCodeId,
        active: bool,
    ) -> Result<PromoCode, BackofficeError>;
    async fn delete_promo_code(
        &self,
        token: &SessionToken,
        id: &DiscountCodeId,
    ) -> Result<(), BackofficeError>;
    async fn list_cost_sheets(
        &self,
        token: &SessionToken,
    ) -> Result<Vec<ProductionCostSheet>, BackofficeError>;
    async fn save_cost_sheet(
        &self,
        token: &SessionToken,
        sheet: ProductionCostSheet,
    ) -> Result<ProductionCostSheet, BackofficeError>;
    async fn simulate_margin(
        &self,
        token: &SessionToken,
        cmd: MarginSimulationCmd,
    ) -> Result<MarginSimulationResult, BackofficeError>;

    // ── 7. Customer Management ─────────────────────────────────────────────────
    async fn list_customers(
        &self,
        token: &SessionToken,
        filter: &CustomerFilter,
    ) -> Result<Vec<CustomerView>, BackofficeError>;
    async fn get_customer_detail(
        &self,
        token: &SessionToken,
        id: &CustomerId,
    ) -> Result<CustomerDetailView, BackofficeError>;
    async fn register_customer(
        &self,
        token: &SessionToken,
        cmd: RegisterCustomerCmd,
    ) -> Result<CustomerView, BackofficeError>;
    async fn approve_customer(
        &self,
        token: &SessionToken,
        id: &CustomerId,
    ) -> Result<CustomerView, BackofficeError>;
    async fn suspend_customer(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        reason: NonEmptyString,
    ) -> Result<CustomerView, BackofficeError>;
    async fn deactivate_customer(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        reason: NonEmptyString,
    ) -> Result<CustomerView, BackofficeError>;
    async fn change_customer_tier(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        tier: CustomerTier,
    ) -> Result<CustomerView, BackofficeError>;
    async fn grant_customer_payment_terms(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        terms: PaymentTerms,
    ) -> Result<CustomerView, BackofficeError>;
    async fn update_customer_profile(
        &self,
        token: &SessionToken,
        cmd: UpdateCustomerProfileCmd,
    ) -> Result<CustomerView, BackofficeError>;
    async fn add_customer_note(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        text: NonEmptyString,
    ) -> Result<CustomerView, BackofficeError>;
    /// Looks a company up in the public business registry (ARES) by IČO or legal-entity DIČ — any staff role.
    async fn lookup_company(
        &self,
        token: &SessionToken,
        query: &str,
    ) -> Result<RegisteredCompany, BackofficeError>;

    // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────
    async fn list_staff_members(
        &self,
        token: &SessionToken,
    ) -> Result<Vec<StaffMemberView>, BackofficeError>;
    async fn create_staff_member(
        &self,
        token: &SessionToken,
        cmd: CreateStaffCmd,
    ) -> Result<StaffMemberView, BackofficeError>;
    async fn update_staff_roles(
        &self,
        token: &SessionToken,
        employee_id: &EmployeeId,
        roles: RoleSet,
    ) -> Result<StaffMemberView, BackofficeError>;
    async fn set_staff_active(
        &self,
        token: &SessionToken,
        employee_id: &EmployeeId,
        is_active: bool,
    ) -> Result<StaffMemberView, BackofficeError>;
    async fn reset_staff_password(
        &self,
        token: &SessionToken,
        email: &EmailAddress,
        new_raw_password: &NonEmptyString,
    ) -> Result<(), BackofficeError>;

    async fn get_store_delivery_settings(
        &self,
        token: &SessionToken,
    ) -> Result<StoreDeliverySettingsView, BackofficeError>;
    async fn upsert_pickup_location(
        &self,
        token: &SessionToken,
        loc: ShopPickupLocation,
    ) -> Result<Vec<ShopPickupLocation>, BackofficeError>;
    async fn delete_pickup_location(
        &self,
        token: &SessionToken,
        id: &DeliveryOptionId,
    ) -> Result<Vec<ShopPickupLocation>, BackofficeError>;
    async fn upsert_courier_option(
        &self,
        token: &SessionToken,
        opt: CourierServiceOption,
    ) -> Result<Vec<CourierServiceOption>, BackofficeError>;
    async fn delete_courier_option(
        &self,
        token: &SessionToken,
        currency: Currency,
        id: &DeliveryOptionId,
    ) -> Result<Vec<CourierServiceOption>, BackofficeError>;
    async fn upsert_bank_account(
        &self,
        token: &SessionToken,
        currency: Currency,
        account: BankAccountConfig,
    ) -> Result<BTreeMap<Currency, BankAccountConfig>, BackofficeError>;
}
