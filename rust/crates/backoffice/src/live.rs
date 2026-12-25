//! Scala `BackofficeFacadeLive.scala` (`01-c-core`): the backoffice BFF over the bounded contexts' public inbound
//! ports, enforcing staff RBAC (see [`BackofficeFacade`]).

use std::collections::BTreeMap;
use std::sync::Arc;

use async_trait::async_trait;
use mp_artwork::{
    ArtworkOwner, ArtworkService, ArtworkSource, ArtworkStatus, ArtworkSubmissionView,
    BeginUploadCmd, PartNumber, PreflightRequirement, UploadArtworkCmd, UploadId, UploadOwner,
    UploadProgress, UploadPurpose, UploadRevisionCmd, UploadTicket, Uploader,
};
use mp_catalog::{
    CatalogService, CompatibilityRule, CompatibilityRuleset, ComponentSelection, ConfigurationId,
    ConfigureProductCmd, ConfiguredProduct, Finish, FinishParams, ImpositionResult, Material,
    PrintingMethod, ProductCatalog, ProductCategory, RuleId, ShowcaseListing,
};
use mp_customers::{
    CompanyRegistry, CustomerActor, CustomerFilter, CustomerService, CustomerView, PaymentTerms,
    RegisterCustomerCmd, RegisteredCompany, UpdateCustomerProfileCmd, company_registry,
};
use mp_design::{
    DesignError, DesignProductionService, DesignService, DesignSnapshot, GenerateProductionPdfCmd,
    ProductionFile, ProductionFileRole, ProductionOutput, ProductionOutputId, ProductionProfile,
    ProductionProfileId,
};
use mp_identity::{
    CreateStaffCmd, EmployeePrincipal, EmployeeRole, IdentityService, RoleSet, SessionToken,
    StaffMemberView,
};
use mp_ordering::{
    BankAccountConfig, CheckoutOptionsService, CourierServiceOption, DeliveryOptionId,
    EditOrderLineCmd, OrderError, OrderFilter, OrderLineId, OrderService, OrderStatus, OrderView,
    PaymentStatus, ShopPickupLocation, side_ink_snapshot::SpecialInk,
};
use mp_pricing::{
    AgreementTarget, CustomerPriceAgreement, DEFAULT_LOW_MARGIN_THRESHOLD, InkBillingKey,
    PriceQuoteCmd, Pricelist, PricingComponent, PricingFinish, PricingService, PricingSubject,
    ProductionCostSheet, PromoCode,
};
use mp_shared::{
    ArtworkId, BlobContent, ByteSize, ByteStream, CategoryId, ComponentKey, Currency, CustomerId,
    CustomerTier, DesignSnapshotId, Dimension2D, DiscountCodeId, EmailAddress, EmployeeId,
    FinishId, IdSequence, ManufacturingSpeed, MaterialId, NonEmptyString, NonEmptyVec,
    NonNegativeMm, OrderId, PrintingMethodId, QuoteId,
};
use rand::Rng;
use rust_decimal::Decimal;

use crate::facade::BackofficeFacade;
use crate::models::*;

type R<A> = Result<A, BackofficeError>;

/// The backoffice BFF implementation (Scala `BackofficeFacadeLive`). Build it with [`BackofficeFacadeLive::make`].
pub struct BackofficeFacadeLive {
    catalog: Arc<dyn CatalogService>,
    pricing: Arc<dyn PricingService>,
    customers: Arc<dyn CustomerService>,
    identity: Arc<dyn IdentityService>,
    orders: Arc<dyn OrderService>,
    checkout_options: Arc<dyn CheckoutOptionsService>,
    artwork: Arc<dyn ArtworkService>,
    designs: Arc<dyn DesignService>,
    production: Arc<dyn DesignProductionService>,
    id_sequence: Arc<dyn IdSequence>,
    company_registry: Arc<dyn CompanyRegistry>,
}

// Role sets in Scala `Set` iteration order (insertion order for ≤ 4 elements) — they appear in `Forbidden`.
fn any_staff_roles() -> RoleSet {
    EmployeeRole::ALL.iter().copied().collect()
}
fn intake_roles() -> RoleSet {
    [
        EmployeeRole::Operator,
        EmployeeRole::Manager,
        EmployeeRole::Admin,
    ]
    .into_iter()
    .collect()
}
fn intake_or_prepress_roles() -> RoleSet {
    let mut roles = intake_roles();
    roles.insert(EmployeeRole::Prepress);
    roles
}
fn manager_admin_roles() -> RoleSet {
    [EmployeeRole::Manager, EmployeeRole::Admin]
        .into_iter()
        .collect()
}
fn admin_only_roles() -> RoleSet {
    [EmployeeRole::Admin].into_iter().collect()
}

fn order_failure(error: OrderError) -> BackofficeError {
    BackofficeError::OrderFailure { error }
}
fn artwork_failure(error: mp_artwork::ArtworkError) -> BackofficeError {
    BackofficeError::ArtworkFailure { error }
}
fn catalog_failure(error: mp_catalog::CatalogError) -> BackofficeError {
    BackofficeError::CatalogFailure { error }
}
fn pricing_failure(error: mp_pricing::PricingError) -> BackofficeError {
    BackofficeError::PricingFailure { error }
}
fn customer_failure(error: mp_customers::CustomerError) -> BackofficeError {
    BackofficeError::CustomerFailure { error }
}
fn identity_failure(error: mp_identity::IdentityError) -> BackofficeError {
    BackofficeError::IdentityFailure { error }
}
fn design_failure(error: DesignError) -> BackofficeError {
    BackofficeError::DesignFailure { error }
}

fn employee_actor(emp: &EmployeePrincipal) -> CustomerActor {
    CustomerActor::Employee {
        employee_id: emp.employee_id.clone(),
        name: Some(emp.display_name.clone()),
    }
}

fn note_text(note: Option<NonEmptyString>) -> Option<String> {
    note.map(|n| n.value().to_string())
}

fn line_at<T>(lines: &[T], index: i32) -> Option<&T> {
    usize::try_from(index).ok().and_then(|i| lines.get(i))
}

impl BackofficeFacadeLive {
    /// Scala `new BackofficeFacadeLive(...)` — same parameters, same order as [`BackofficeFacadeLive::make`].
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        catalog: Arc<dyn CatalogService>,
        pricing: Arc<dyn PricingService>,
        customers: Arc<dyn CustomerService>,
        identity: Arc<dyn IdentityService>,
        orders: Arc<dyn OrderService>,
        checkout_options: Arc<dyn CheckoutOptionsService>,
        artwork: Arc<dyn ArtworkService>,
        designs: Arc<dyn DesignService>,
        production: Arc<dyn DesignProductionService>,
        id_sequence: Arc<dyn IdSequence>,
        company_registry: Arc<dyn CompanyRegistry>,
    ) -> BackofficeFacadeLive {
        BackofficeFacadeLive {
            catalog,
            pricing,
            customers,
            identity,
            orders,
            checkout_options,
            artwork,
            designs,
            production,
            id_sequence,
            company_registry,
        }
    }

    /// Scala `BackofficeFacadeLive.make(catalog, pricing, customers, identity, orders, checkoutOptions, artwork,
    /// designs, production, idSequence, companyRegistry)`.
    #[allow(clippy::too_many_arguments)]
    pub fn make(
        catalog: Arc<dyn CatalogService>,
        pricing: Arc<dyn PricingService>,
        customers: Arc<dyn CustomerService>,
        identity: Arc<dyn IdentityService>,
        orders: Arc<dyn OrderService>,
        checkout_options: Arc<dyn CheckoutOptionsService>,
        artwork: Arc<dyn ArtworkService>,
        designs: Arc<dyn DesignService>,
        production: Arc<dyn DesignProductionService>,
        id_sequence: Arc<dyn IdSequence>,
        company_registry: Arc<dyn CompanyRegistry>,
    ) -> Arc<dyn BackofficeFacade> {
        Arc::new(BackofficeFacadeLive::new(
            catalog,
            pricing,
            customers,
            identity,
            orders,
            checkout_options,
            artwork,
            designs,
            production,
            id_sequence,
            company_registry,
        ))
    }

    /// Validates the session, requires an employee and one of `allowed` roles.
    async fn authorize(&self, token: &SessionToken, allowed: RoleSet) -> R<EmployeePrincipal> {
        let session = self.identity.validate_session(token).await.map_err(|e| {
            BackofficeError::Unauthenticated {
                reason: e.message(),
            }
        })?;
        let emp = session
            .employee()
            .cloned()
            .ok_or(BackofficeError::NotAnEmployeeSession {})?;
        if !emp.roles.iter().any(|r| allowed.contains(r)) {
            return Err(BackofficeError::Forbidden {
                required_roles: allowed,
                actual_roles: emp.roles.clone(),
            });
        }
        Ok(emp)
    }

    /// Preflight requirement for an order-line artwork; the bleed is the ordered one (3 mm when the artwork has no
    /// line).
    fn preflight_requirement_for(
        trim_size: Dimension2D,
        page_count: i32,
        ordered_bleed: Option<NonNegativeMm>,
    ) -> PreflightRequirement {
        let limit = Decimal::from(400);
        let is_large_format = trim_size.width.value() >= limit || trim_size.height.value() >= limit;
        let mut req = PreflightRequirement::new(
            trim_size,
            ordered_bleed.unwrap_or(NonNegativeMm::unchecked_int(3)),
        );
        req.min_resolution_dpi = if is_large_format { 150 } else { 300 };
        req.expected_page_count = Some(page_count);
        req
    }
}

/// Scala `toPricingSubject`: a configured product as the pricing ACL's subject.
pub fn to_pricing_subject(
    product: &ConfiguredProduct,
    speed: ManufacturingSpeed,
) -> PricingSubject {
    let components = product.components.iter().map(|comp| {
        let (stock_format_id, sheets_used, cuts_per_sheet) = match &comp.geometry.imposition {
            ImpositionResult::SheetImposition {
                stock_format_id,
                sheets_needed,
                guillotine_cuts_per_sheet,
                ..
            } => (
                Some(stock_format_id.clone()),
                *sheets_needed,
                *guillotine_cuts_per_sheet,
            ),
            ImpositionResult::RollImposition {
                stock_format_id, ..
            } => (Some(stock_format_id.clone()), 0, 0),
            ImpositionResult::DiscreteUnit { .. } => (None, 0, 0),
        };
        let finishes = comp
            .finishes
            .iter()
            .map(|sf| {
                let (discrete_param, linear_meters) = match &sf.params {
                    Some(FinishParams::Scoring { crease_count }) => (Some(*crease_count), None),
                    Some(FinishParams::Grommets { spacing_mm }) => (Some(*spacing_mm), None),
                    Some(FinishParams::Perforation { pitch_mm }) => (Some(*pitch_mm), None),
                    Some(FinishParams::RoundCorners { corner_count, .. }) => {
                        (Some(*corner_count), None)
                    }
                    Some(FinishParams::LinearLength { length_meters }) => {
                        (None, Some(*length_meters))
                    }
                    _ => (None, None),
                };
                PricingFinish {
                    finish_id: sf.id().clone(),
                    finish_type_key: sf.finish_type().to_string(),
                    side_multiplier: sf.side_multiplier(),
                    discrete_param,
                    linear_meters,
                }
            })
            .collect();
        PricingComponent {
            key: comp.key.clone(),
            material_id: comp.material.id.clone(),
            stock_format_id,
            printing_method_id: comp.print.as_ref().map(|p| p.printing_method.id.clone()),
            printing_process_key: comp
                .print
                .as_ref()
                .map(|p| p.printing_method.process_type.to_string()),
            ink_key: comp
                .print
                .as_ref()
                .map(|p| InkBillingKey::new(p.ink.front.notation(), p.ink.back.notation())),
            units_per_product: comp.geometry.units_per_product,
            total_flat_units: comp.geometry.total_flat_units,
            sheets_used,
            guillotine_cuts_per_sheet: cuts_per_sheet,
            area_per_unit_sq_m: comp.geometry.area_per_unit_sq_m,
            perimeter_per_unit_m: comp.geometry.perimeter_per_unit_m,
            finishes,
        }
    });
    PricingSubject {
        category_id: product.category_id.clone(),
        quantity: product.specs.quantity,
        version_count: product.specs.version_count,
        components: NonEmptyVec::from_vec(components.collect())
            .expect("a configured product has components"),
        fold_key: product
            .specs
            .dimensions
            .fold_type_opt()
            .map(|f| f.to_string()),
        binding_key: product.specs.binding.as_ref().map(|b| b.method.to_string()),
        speed,
    }
}

#[async_trait]
impl BackofficeFacade for BackofficeFacadeLive {
    // ── 1. Staff Authentication ────────────────────────────────────────────────

    async fn login_staff(
        &self,
        email: &EmailAddress,
        raw_password: &NonEmptyString,
    ) -> R<StaffAuthResult> {
        let session = self
            .identity
            .login_with_password(email, raw_password)
            .await
            .map_err(identity_failure)?;
        match session.employee().cloned() {
            Some(employee) => Ok(StaffAuthResult { session, employee }),
            None => {
                self.identity.logout(&session.token).await;
                Err(BackofficeError::NotAnEmployeeSession {})
            }
        }
    }

    async fn validate_staff_session(&self, token: &SessionToken) -> R<StaffAuthResult> {
        let session = self.identity.validate_session(token).await.map_err(|e| {
            BackofficeError::Unauthenticated {
                reason: e.message(),
            }
        })?;
        let employee = session
            .employee()
            .cloned()
            .ok_or(BackofficeError::NotAnEmployeeSession {})?;
        Ok(StaffAuthResult { session, employee })
    }

    async fn logout_staff(&self, token: &SessionToken) {
        self.identity.logout(token).await
    }

    // ── 2. Dashboard Summary ───────────────────────────────────────────────────

    async fn get_dashboard_summary(&self, token: &SessionToken) -> R<BackofficeDashboardSummary> {
        self.authorize(token, any_staff_roles()).await?;
        let orders = self.orders.list_orders(&OrderFilter::default()).await;
        let customers = self
            .customers
            .list_customers(&CustomerFilter::default())
            .await;
        let promos = self.pricing.list_promo_codes().await;
        let catalog = self.catalog.get_catalog().await;
        let count = |p: &dyn Fn(&OrderStatus) -> bool| -> i32 {
            orders.iter().filter(|o| p(&o.status)).count() as i32
        };
        let pending_customers: Vec<CustomerView> = customers
            .iter()
            .filter(|c| c.status == mp_customers::CustomerStatus::PendingApproval)
            .cloned()
            .collect();
        Ok(BackofficeDashboardSummary {
            total_orders: orders.len() as i32,
            orders_awaiting_intake: count(&|s| {
                matches!(
                    s,
                    OrderStatus::Placed {}
                        | OrderStatus::AwaitingPayment {}
                        | OrderStatus::Confirmed {}
                )
            }),
            orders_awaiting_payment: count(&|s| matches!(s, OrderStatus::AwaitingPayment {})),
            orders_accepted: count(&|s| matches!(s, OrderStatus::Accepted {})),
            orders_in_production: count(&|s| matches!(s, OrderStatus::InProduction {})),
            orders_ready_for_dispatch: count(&|s| matches!(s, OrderStatus::ReadyForDispatch {})),
            orders_on_hold: count(&|s| matches!(s, OrderStatus::OnHold { .. })),
            orders_completed: count(&|s| matches!(s, OrderStatus::Completed {})),
            pending_b2b_customers: pending_customers.len() as i32,
            total_customers: customers.len() as i32,
            active_promo_codes: promos.iter().filter(|p| p.is_active).count() as i32,
            catalog_category_count: catalog.categories.len() as i32,
            catalog_material_count: catalog.materials.len() as i32,
            recent_orders: orders.iter().take(10).cloned().collect(),
            pending_customers,
        })
    }

    // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────

    async fn list_orders(&self, token: &SessionToken, filter: &OrderFilter) -> R<Vec<OrderView>> {
        self.authorize(token, any_staff_roles()).await?;
        Ok(self.orders.list_orders(filter).await)
    }

    async fn get_order(&self, token: &SessionToken, order_id: &OrderId) -> R<OrderView> {
        self.authorize(token, any_staff_roles()).await?;
        self.orders.get_order(order_id).await.map_err(order_failure)
    }

    async fn accept_order(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        note: Option<NonEmptyString>,
    ) -> R<OrderView> {
        let emp = self.authorize(token, intake_roles()).await?;
        self.orders
            .accept_order(
                order_id,
                &emp.employee_id,
                Some(emp.display_name.clone()),
                note_text(note),
            )
            .await
            .map_err(order_failure)
    }

    async fn put_order_on_hold(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        reason: NonEmptyString,
    ) -> R<OrderView> {
        let emp = self.authorize(token, intake_roles()).await?;
        self.orders
            .put_on_hold(
                order_id,
                &emp.employee_id,
                Some(emp.display_name.clone()),
                reason,
            )
            .await
            .map_err(order_failure)
    }

    async fn resume_order_from_hold(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        note: Option<NonEmptyString>,
    ) -> R<OrderView> {
        let emp = self.authorize(token, intake_roles()).await?;
        self.orders
            .resume_from_hold(
                order_id,
                &emp.employee_id,
                Some(emp.display_name.clone()),
                note_text(note),
            )
            .await
            .map_err(order_failure)
    }

    async fn advance_order_stage(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        target: OrderStatus,
        note: Option<NonEmptyString>,
    ) -> R<OrderView> {
        let emp = self.authorize(token, intake_roles()).await?;
        self.orders
            .advance_stage(
                order_id,
                target,
                &emp.employee_id,
                Some(emp.display_name.clone()),
                note_text(note),
            )
            .await
            .map_err(order_failure)
    }

    async fn confirm_order_payment(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        note: Option<NonEmptyString>,
    ) -> R<OrderView> {
        let emp = self.authorize(token, intake_roles()).await?;
        self.orders
            .confirm_payment_by_staff(
                order_id,
                &emp.employee_id,
                Some(emp.display_name.clone()),
                note_text(note),
            )
            .await
            .map_err(order_failure)
    }

    async fn mark_order_payment_status(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        status: PaymentStatus,
        note: Option<NonEmptyString>,
    ) -> R<OrderView> {
        let emp = self.authorize(token, manager_admin_roles()).await?;
        self.orders
            .mark_payment_status(
                order_id,
                status,
                &emp.employee_id,
                Some(emp.display_name.clone()),
                note_text(note),
            )
            .await
            .map_err(order_failure)
    }

    async fn edit_order_line(&self, token: &SessionToken, cmd: EditOrderLineCmd) -> R<OrderView> {
        let emp = self.authorize(token, intake_or_prepress_roles()).await?;
        self.orders
            .edit_order_line(cmd, &emp.employee_id, Some(emp.display_name.clone()))
            .await
            .map_err(order_failure)
    }

    async fn cancel_order(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        reason: NonEmptyString,
    ) -> R<OrderView> {
        let emp = self.authorize(token, intake_roles()).await?;
        self.orders
            .cancel_by_staff(
                order_id,
                &emp.employee_id,
                Some(emp.display_name.clone()),
                reason,
            )
            .await
            .map_err(order_failure)
    }

    async fn add_order_internal_note(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        text: NonEmptyString,
    ) -> R<OrderView> {
        let emp = self.authorize(token, any_staff_roles()).await?;
        self.orders
            .add_internal_note(
                order_id,
                &emp.employee_id,
                Some(emp.display_name.clone()),
                text,
            )
            .await
            .map_err(order_failure)
    }

    // ── 4. Artwork Review ──────────────────────────────────────────────────────

    async fn list_order_artwork(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
    ) -> R<Vec<ArtworkSubmissionView>> {
        self.authorize(token, any_staff_roles()).await?;
        let order = self
            .orders
            .get_order(order_id)
            .await
            .map_err(order_failure)?;
        let mut all = Vec::new();
        for idx in 0..order.lines.len() {
            let owner = ArtworkOwner::order_line(order_id.clone(), idx as i32);
            all.extend(self.artwork.list_by_owner(&owner).await);
        }
        Ok(all)
    }

    async fn approve_artwork(
        &self,
        token: &SessionToken,
        artwork_id: &ArtworkId,
        override_failures: bool,
    ) -> R<ArtworkSubmissionView> {
        let emp = self.authorize(token, any_staff_roles()).await?;
        self.artwork
            .approve(artwork_id, &emp.employee_id, override_failures)
            .await
            .map_err(artwork_failure)
    }

    async fn request_artwork_changes(
        &self,
        token: &SessionToken,
        artwork_id: &ArtworkId,
        notes: NonEmptyString,
    ) -> R<ArtworkSubmissionView> {
        self.authorize(token, any_staff_roles()).await?;
        self.artwork
            .request_changes(artwork_id, notes)
            .await
            .map_err(artwork_failure)
    }

    async fn reject_artwork(
        &self,
        token: &SessionToken,
        artwork_id: &ArtworkId,
        reason: NonEmptyString,
    ) -> R<ArtworkSubmissionView> {
        let emp = self.authorize(token, any_staff_roles()).await?;
        self.artwork
            .reject(artwork_id, &emp.employee_id, reason)
            .await
            .map_err(artwork_failure)
    }

    async fn begin_upload(
        &self,
        token: &SessionToken,
        purpose: UploadPurpose,
        file_name: NonEmptyString,
        size: ByteSize,
    ) -> R<UploadTicket> {
        let emp = self.authorize(token, any_staff_roles()).await?;
        self.artwork
            .begin_upload(BeginUploadCmd {
                owner: UploadOwner::staff(emp.employee_id),
                purpose,
                file_name,
                size,
                uploader: Uploader::Staff,
            })
            .await
            .map_err(artwork_failure)
    }

    async fn receive_upload(
        &self,
        token: &SessionToken,
        upload_id: &UploadId,
        part: PartNumber,
        body: ByteStream,
    ) -> R<UploadProgress> {
        let emp = self.authorize(token, any_staff_roles()).await?;
        self.artwork
            .receive_upload(upload_id, &UploadOwner::staff(emp.employee_id), part, body)
            .await
            .map_err(artwork_failure)
    }

    async fn upload_staff_artwork_revision(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        artwork_id: &ArtworkId,
        payload: StaffArtworkUploadPayload,
    ) -> R<ArtworkSubmissionView> {
        let emp = self.authorize(token, any_staff_roles()).await?;
        let order = self
            .orders
            .get_order(order_id)
            .await
            .map_err(order_failure)?;
        let existing = self
            .artwork
            .get_by_id(artwork_id)
            .await
            .map_err(artwork_failure)?;
        let line = match &existing.owner {
            ArtworkOwner::OrderLineRef { line_index, .. } => line_at(&order.lines, *line_index),
            _ => None,
        };
        let trim_size = line
            .map(|l| l.product.component(&existing.component_key).finished_size)
            .unwrap_or(existing.latest_revision.extracted_specs.trim_size);
        let page_count = payload
            .page_count
            .unwrap_or(existing.latest_revision.extracted_specs.page_count);
        let req =
            Self::preflight_requirement_for(trim_size, page_count, line.map(|l| l.product.bleed()));
        self.artwork
            .upload_revision(UploadRevisionCmd {
                artwork_id: artwork_id.clone(),
                file: payload.file.clone(),
                extracted_specs: payload.extracted_specs(trim_size, page_count),
                requirement: Some(req),
                uploader: Uploader::Staff,
                uploaded_by: UploadOwner::staff(emp.employee_id),
            })
            .await
            .map_err(artwork_failure)
    }

    async fn upload_staff_order_line_artwork(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        line_index: i32,
        component_key: ComponentKey,
        payload: StaffArtworkUploadPayload,
    ) -> R<ArtworkSubmissionView> {
        let emp = self.authorize(token, any_staff_roles()).await?;
        let order = self
            .orders
            .get_order(order_id)
            .await
            .map_err(order_failure)?;
        let line = line_at(&order.lines, line_index).ok_or_else(|| {
            order_failure(OrderError::OrderLineNotFound {
                order_id: order_id.clone(),
                line_id: OrderLineId::unchecked(format!("index-{line_index}")),
            })
        })?;
        let existing = self
            .artwork
            .list_by_owner(&ArtworkOwner::order_line(order_id.clone(), line_index))
            .await
            .into_iter()
            .find(|a| a.component_key == component_key);
        match existing {
            Some(existing)
                if !matches!(existing.status, ArtworkStatus::OperatorApproved { .. }) =>
            {
                self.upload_staff_artwork_revision(token, order_id, &existing.id, payload)
                    .await
            }
            _ => {
                let comp = line.product.component(&component_key);
                let trim_size = comp.finished_size;
                let page_count = payload
                    .page_count
                    .unwrap_or_else(|| line.product.expected_artwork_pages(&component_key));
                let req = Self::preflight_requirement_for(
                    trim_size,
                    page_count,
                    Some(line.product.bleed()),
                );
                let now = mp_shared::time::now();
                let rnd: i32 = rand::thread_rng().gen_range(0..8999) + 1000;
                let art_id =
                    ArtworkId::unchecked(format!("art-staff-{}-{rnd}", now.timestamp_millis()));
                let view = self
                    .artwork
                    .upload(UploadArtworkCmd {
                        artwork_id: art_id.clone(),
                        owner: ArtworkOwner::order_line(order_id.clone(), line_index),
                        component_key: component_key.clone(),
                        file: payload.file.clone(),
                        extracted_specs: payload.extracted_specs(trim_size, page_count),
                        requirement: Some(req),
                        uploader: Uploader::Staff,
                        uploaded_by: UploadOwner::staff(emp.employee_id),
                        version_index: 1,
                        source: ArtworkSource::default(),
                    })
                    .await
                    .map_err(artwork_failure)?;
                self.orders
                    .attach_artwork(order_id, line_index, component_key, art_id)
                    .await
                    .map_err(order_failure)?;
                Ok(view)
            }
        }
    }

    async fn rerun_artwork_preflight(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        artwork_id: &ArtworkId,
    ) -> R<ArtworkSubmissionView> {
        self.authorize(token, any_staff_roles()).await?;
        let order = self
            .orders
            .get_order(order_id)
            .await
            .map_err(order_failure)?;
        let existing = self
            .artwork
            .get_by_id(artwork_id)
            .await
            .map_err(artwork_failure)?;
        let line = match &existing.owner {
            ArtworkOwner::OrderLineRef { line_index, .. } => line_at(&order.lines, *line_index),
            _ => None,
        };
        let trim_size = line
            .map(|l| l.product.component(&existing.component_key).finished_size)
            .unwrap_or(existing.latest_revision.extracted_specs.trim_size);
        let page_count = line
            .map(|l| l.product.expected_artwork_pages(&existing.component_key))
            .unwrap_or(existing.latest_revision.extracted_specs.page_count);
        let req =
            Self::preflight_requirement_for(trim_size, page_count, line.map(|l| l.product.bleed()));
        self.artwork
            .run_preflight(artwork_id, &req)
            .await
            .map_err(artwork_failure)
    }

    // ── 4b. Manufacturing PDFs (Backoffice-Only) ───────────────────────────────

    async fn list_production_profiles(&self, token: &SessionToken) -> R<Vec<ProductionProfile>> {
        self.authorize(token, any_staff_roles()).await?;
        Ok(self.production.list_profiles())
    }

    async fn list_order_design_snapshots(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
    ) -> R<Vec<DesignSnapshot>> {
        self.authorize(token, any_staff_roles()).await?;
        self.orders
            .get_order(order_id)
            .await
            .map_err(order_failure)?;
        Ok(self.designs.list_snapshots_by_order(order_id).await)
    }

    async fn list_order_production_outputs(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
    ) -> R<Vec<ProductionOutput>> {
        self.authorize(token, any_staff_roles()).await?;
        self.orders
            .get_order(order_id)
            .await
            .map_err(order_failure)?;
        Ok(self.production.list_by_order(order_id).await)
    }

    async fn generate_production_pdf(
        &self,
        token: &SessionToken,
        order_id: &OrderId,
        snapshot_id: &DesignSnapshotId,
        profile_id: &ProductionProfileId,
    ) -> R<ProductionOutput> {
        let emp = self.authorize(token, any_staff_roles()).await?;
        let order = self
            .orders
            .get_order(order_id)
            .await
            .map_err(order_failure)?;
        let snap = self
            .designs
            .get_snapshot(snapshot_id)
            .await
            .map_err(design_failure)?;
        if snap.order_id != order.id {
            return Err(design_failure(DesignError::SnapshotNotFound {
                snapshot_id: snapshot_id.clone(),
            }));
        }
        let n = self.id_sequence.next().await;
        let output_id = ProductionOutputId::unchecked(format!("pout-{n}"));
        let has_white = line_at(&order.lines, snap.line_index).is_some_and(|line| {
            line.product
                .component(&snap.component_key)
                .ink
                .as_ref()
                .is_some_and(|i| {
                    i.front.special_inks.contains(&SpecialInk::White)
                        || i.back.special_inks.contains(&SpecialInk::White)
                })
        });
        self.production
            .generate(GenerateProductionPdfCmd {
                output_id,
                snapshot_id: snap.id.clone(),
                profile_id: profile_id.clone(),
                requested_by: Some(emp.employee_id),
                include_white_underprint: has_white,
            })
            .await
            .map_err(design_failure)
    }

    async fn download_production_file(
        &self,
        token: &SessionToken,
        output_id: &ProductionOutputId,
        role: ProductionFileRole,
    ) -> R<(ProductionFile, BlobContent)> {
        self.authorize(token, any_staff_roles()).await?;
        self.production
            .open_file(output_id, role)
            .await
            .map_err(design_failure)
    }

    // ── 5. Catalog Management ──────────────────────────────────────────────────

    async fn get_catalog(&self, token: &SessionToken) -> R<ProductCatalog> {
        self.authorize(token, any_staff_roles()).await?;
        Ok((*self.catalog.get_catalog().await).clone())
    }

    async fn get_ruleset(&self, token: &SessionToken) -> R<CompatibilityRuleset> {
        self.authorize(token, any_staff_roles()).await?;
        Ok((*self.catalog.get_ruleset().await).clone())
    }

    async fn upsert_category(
        &self,
        token: &SessionToken,
        category: ProductCategory,
    ) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .upsert_category(category)
            .await
            .map_err(catalog_failure)
    }

    async fn delete_category(&self, token: &SessionToken, id: &CategoryId) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .delete_category(id)
            .await
            .map_err(catalog_failure)
    }

    async fn upsert_material(&self, token: &SessionToken, material: Material) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .upsert_material(material)
            .await
            .map_err(catalog_failure)
    }

    async fn delete_material(&self, token: &SessionToken, id: &MaterialId) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .delete_material(id)
            .await
            .map_err(catalog_failure)
    }

    async fn upsert_finish(&self, token: &SessionToken, finish: Finish) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .upsert_finish(finish)
            .await
            .map_err(catalog_failure)
    }

    async fn delete_finish(&self, token: &SessionToken, id: &FinishId) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .delete_finish(id)
            .await
            .map_err(catalog_failure)
    }

    async fn upsert_printing_method(
        &self,
        token: &SessionToken,
        method: PrintingMethod,
    ) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .upsert_printing_method(method)
            .await
            .map_err(catalog_failure)
    }

    async fn delete_printing_method(
        &self,
        token: &SessionToken,
        id: &PrintingMethodId,
    ) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .delete_printing_method(id)
            .await
            .map_err(catalog_failure)
    }

    async fn upsert_showcase_listing(
        &self,
        token: &SessionToken,
        listing: ShowcaseListing,
    ) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .upsert_showcase_listing(listing)
            .await
            .map_err(catalog_failure)
    }

    async fn delete_showcase_listing(
        &self,
        token: &SessionToken,
        category_id: &CategoryId,
    ) -> R<ProductCatalog> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .delete_showcase_listing(category_id)
            .await
            .map_err(catalog_failure)
    }

    async fn upsert_rule(
        &self,
        token: &SessionToken,
        rule: CompatibilityRule,
    ) -> R<CompatibilityRuleset> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog
            .upsert_rule(rule)
            .await
            .map_err(catalog_failure)
    }

    async fn delete_rule(&self, token: &SessionToken, id: &RuleId) -> R<CompatibilityRuleset> {
        self.authorize(token, manager_admin_roles()).await?;
        self.catalog.delete_rule(id).await.map_err(catalog_failure)
    }

    // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────

    async fn list_pricelists(&self, token: &SessionToken) -> R<Vec<Pricelist>> {
        self.authorize(token, any_staff_roles()).await?;
        Ok(self.pricing.list_pricelists().await)
    }

    async fn save_pricelist(&self, token: &SessionToken, pricelist: Pricelist) -> R<Pricelist> {
        self.authorize(token, manager_admin_roles()).await?;
        self.pricing
            .save_pricelist(pricelist)
            .await
            .map_err(pricing_failure)
    }

    async fn list_agreements(&self, token: &SessionToken) -> R<Vec<CustomerPriceAgreement>> {
        self.authorize(token, any_staff_roles()).await?;
        Ok(self.pricing.list_agreements().await)
    }

    async fn save_agreement(
        &self,
        token: &SessionToken,
        agreement: CustomerPriceAgreement,
    ) -> R<CustomerPriceAgreement> {
        self.authorize(token, manager_admin_roles()).await?;
        self.pricing
            .save_agreement(agreement)
            .await
            .map_err(pricing_failure)
    }

    async fn delete_agreement(
        &self,
        token: &SessionToken,
        target: &AgreementTarget,
        currency: Currency,
    ) -> R<()> {
        self.authorize(token, manager_admin_roles()).await?;
        self.pricing.delete_agreement(target, currency).await;
        Ok(())
    }

    async fn list_promo_codes(&self, token: &SessionToken) -> R<Vec<PromoCode>> {
        self.authorize(token, any_staff_roles()).await?;
        Ok(self.pricing.list_promo_codes().await)
    }

    async fn save_promo_code(&self, token: &SessionToken, promo: PromoCode) -> R<PromoCode> {
        self.authorize(token, manager_admin_roles()).await?;
        self.pricing
            .save_promo_code(promo)
            .await
            .map_err(pricing_failure)
    }

    async fn set_promo_code_active(
        &self,
        token: &SessionToken,
        id: &DiscountCodeId,
        active: bool,
    ) -> R<PromoCode> {
        self.authorize(token, manager_admin_roles()).await?;
        self.pricing
            .set_promo_code_active(id, active)
            .await
            .map_err(pricing_failure)
    }

    async fn delete_promo_code(&self, token: &SessionToken, id: &DiscountCodeId) -> R<()> {
        self.authorize(token, manager_admin_roles()).await?;
        self.pricing.delete_promo_code(id).await;
        Ok(())
    }

    async fn list_cost_sheets(&self, token: &SessionToken) -> R<Vec<ProductionCostSheet>> {
        self.authorize(token, any_staff_roles()).await?;
        Ok(self.pricing.list_cost_sheets().await)
    }

    async fn save_cost_sheet(
        &self,
        token: &SessionToken,
        sheet: ProductionCostSheet,
    ) -> R<ProductionCostSheet> {
        self.authorize(token, manager_admin_roles()).await?;
        self.pricing
            .save_cost_sheet(sheet)
            .await
            .map_err(pricing_failure)
    }

    async fn simulate_margin(
        &self,
        token: &SessionToken,
        cmd: MarginSimulationCmd,
    ) -> R<MarginSimulationResult> {
        self.authorize(token, any_staff_roles()).await?;
        let cat = self
            .catalog
            .get_category(&cmd.category_id)
            .await
            .map_err(catalog_failure)?;
        let preset = cat
            .presets
            .iter()
            .find(|p| p.id == cmd.preset_id)
            .ok_or_else(|| BackofficeError::PresetNotFound {
                category_id: cmd.category_id.clone(),
                preset_id: cmd.preset_id.clone(),
            })?;
        let mut specs = preset.default_specs.clone();
        specs.quantity = cmd.quantity;
        let cfg_cmd = ConfigureProductCmd {
            configuration_id: ConfigurationId::unchecked(format!(
                "sim-{}-{}",
                cmd.preset_id.value(),
                cmd.quantity.value()
            )),
            category_id: cmd.category_id.clone(),
            components: preset.components.clone().map(|cp| ComponentSelection {
                key: cp.key,
                material_id: cp.material_id,
                printing_method_id: cp.printing_method_id,
                ink_configuration: cp.ink_configuration,
                finishes: cp.finishes,
            }),
            specs,
        };
        let cfg_res = self
            .catalog
            .configure(&cfg_cmd)
            .await
            .map_err(catalog_failure)?;
        let subject = to_pricing_subject(&cfg_res.product, cmd.speed);
        let sheets: i32 = subject.components.iter().map(|c| c.sheets_used).sum();
        let q_cmd = PriceQuoteCmd {
            quote_id: QuoteId::unchecked(format!("sim-q-{}", cmd.preset_id.value())),
            subject,
            currency: cmd.currency,
            customer_id: cmd.customer_id.clone(),
            customer_tier: cmd.customer_tier,
            customer_segment: None,
            promo_code: cmd.promo_code.clone(),
        };
        let quote = self.pricing.quote(&q_cmd).await.map_err(pricing_failure)?;
        let margin = self
            .pricing
            .analyze_margin(&q_cmd, DEFAULT_LOW_MARGIN_THRESHOLD)
            .await
            .map_err(pricing_failure)?;
        Ok(MarginSimulationResult {
            quote,
            margin,
            sheets_used_total: sheets,
        })
    }

    // ── 7. Customer Management ─────────────────────────────────────────────────

    async fn list_customers(
        &self,
        token: &SessionToken,
        filter: &CustomerFilter,
    ) -> R<Vec<CustomerView>> {
        self.authorize(token, any_staff_roles()).await?;
        Ok(self.customers.list_customers(filter).await)
    }

    async fn get_customer_detail(
        &self,
        token: &SessionToken,
        id: &CustomerId,
    ) -> R<CustomerDetailView> {
        self.authorize(token, any_staff_roles()).await?;
        let customer = self
            .customers
            .get_by_id(id)
            .await
            .map_err(customer_failure)?;
        let orders = self.orders.list_orders_by_customer(id).await;
        let target = AgreementTarget::SpecificCustomer {
            customer_id: id.clone(),
        };
        let agreements: Vec<CustomerPriceAgreement> = self
            .pricing
            .list_agreements()
            .await
            .into_iter()
            .filter(|a| a.target == target)
            .collect();
        let mut artworks = Vec::new();
        for ord in &orders {
            for (idx, line) in ord.lines.iter().enumerate() {
                let owner = ArtworkOwner::order_line(ord.id.clone(), idx as i32);
                for art in self.artwork.list_by_owner(&owner).await {
                    artworks.push(CustomerArtworkEntry {
                        artwork: art,
                        order_id: ord.id.clone(),
                        order_number: ord.order_number.clone(),
                        order_status: ord.status.clone(),
                        line_index: idx as i32,
                        product_name: line.product.category_name.clone(),
                    });
                }
            }
        }
        // Stable, newest first (Scala `sortBy(_.artwork.createdAt)(reverse)`).
        artworks.sort_by_key(|e| std::cmp::Reverse(e.artwork.created_at));
        Ok(CustomerDetailView {
            customer,
            orders,
            agreements,
            artworks,
        })
    }

    async fn register_customer(
        &self,
        token: &SessionToken,
        cmd: RegisterCustomerCmd,
    ) -> R<CustomerView> {
        self.authorize(token, manager_admin_roles()).await?;
        self.customers.register(cmd).await.map_err(customer_failure)
    }

    async fn approve_customer(&self, token: &SessionToken, id: &CustomerId) -> R<CustomerView> {
        let emp = self.authorize(token, manager_admin_roles()).await?;
        self.customers
            .approve(id, employee_actor(&emp))
            .await
            .map_err(customer_failure)
    }

    async fn suspend_customer(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        reason: NonEmptyString,
    ) -> R<CustomerView> {
        let emp = self.authorize(token, manager_admin_roles()).await?;
        self.customers
            .suspend(
                id,
                reason,
                Some(emp.employee_id.clone()),
                Some(emp.display_name.clone()),
            )
            .await
            .map_err(customer_failure)
    }

    async fn deactivate_customer(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        reason: NonEmptyString,
    ) -> R<CustomerView> {
        let emp = self.authorize(token, manager_admin_roles()).await?;
        self.customers
            .deactivate(
                id,
                reason,
                Some(emp.employee_id.clone()),
                Some(emp.display_name.clone()),
            )
            .await
            .map_err(customer_failure)
    }

    async fn change_customer_tier(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        tier: CustomerTier,
    ) -> R<CustomerView> {
        let emp = self.authorize(token, manager_admin_roles()).await?;
        self.customers
            .change_tier(id, tier, employee_actor(&emp))
            .await
            .map_err(customer_failure)
    }

    async fn grant_customer_payment_terms(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        terms: PaymentTerms,
    ) -> R<CustomerView> {
        let emp = self.authorize(token, manager_admin_roles()).await?;
        self.customers
            .grant_payment_terms(id, terms, employee_actor(&emp))
            .await
            .map_err(customer_failure)
    }

    async fn update_customer_profile(
        &self,
        token: &SessionToken,
        cmd: UpdateCustomerProfileCmd,
    ) -> R<CustomerView> {
        let emp = self.authorize(token, manager_admin_roles()).await?;
        self.customers
            .update_profile(UpdateCustomerProfileCmd {
                actor: employee_actor(&emp),
                ..cmd
            })
            .await
            .map_err(customer_failure)
    }

    async fn add_customer_note(
        &self,
        token: &SessionToken,
        id: &CustomerId,
        text: NonEmptyString,
    ) -> R<CustomerView> {
        let emp = self.authorize(token, any_staff_roles()).await?;
        self.customers
            .add_note(
                id,
                text,
                Some(emp.employee_id.clone()),
                Some(emp.display_name.clone()),
            )
            .await
            .map_err(customer_failure)
    }

    async fn lookup_company(&self, token: &SessionToken, query: &str) -> R<RegisteredCompany> {
        self.authorize(token, any_staff_roles()).await?;
        company_registry::lookup_query(self.company_registry.as_ref(), query)
            .await
            .map_err(|error| BackofficeError::CompanyLookupFailure { error })
    }

    // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────

    async fn list_staff_members(&self, token: &SessionToken) -> R<Vec<StaffMemberView>> {
        self.authorize(token, manager_admin_roles()).await?;
        Ok(self.identity.list_staff_members().await)
    }

    async fn create_staff_member(
        &self,
        token: &SessionToken,
        cmd: CreateStaffCmd,
    ) -> R<StaffMemberView> {
        self.authorize(token, admin_only_roles()).await?;
        self.identity
            .create_staff_member(cmd)
            .await
            .map_err(identity_failure)
    }

    async fn update_staff_roles(
        &self,
        token: &SessionToken,
        employee_id: &EmployeeId,
        roles: RoleSet,
    ) -> R<StaffMemberView> {
        self.authorize(token, admin_only_roles()).await?;
        self.identity
            .update_staff_roles(employee_id, roles)
            .await
            .map_err(identity_failure)
    }

    async fn set_staff_active(
        &self,
        token: &SessionToken,
        employee_id: &EmployeeId,
        is_active: bool,
    ) -> R<StaffMemberView> {
        self.authorize(token, admin_only_roles()).await?;
        self.identity
            .set_staff_active(employee_id, is_active)
            .await
            .map_err(identity_failure)
    }

    async fn reset_staff_password(
        &self,
        token: &SessionToken,
        email: &EmailAddress,
        new_raw_password: &NonEmptyString,
    ) -> R<()> {
        self.authorize(token, admin_only_roles()).await?;
        self.identity
            .reset_password(email, new_raw_password)
            .await
            .map_err(identity_failure)
    }

    async fn get_store_delivery_settings(
        &self,
        token: &SessionToken,
    ) -> R<StoreDeliverySettingsView> {
        self.authorize(token, any_staff_roles()).await?;
        let pickups = self.checkout_options.list_all_pickup_locations().await;
        let couriers = self.checkout_options.list_all_courier_options().await;
        let banks = self.checkout_options.list_bank_accounts().await;
        let mut by_currency: BTreeMap<Currency, Vec<CourierServiceOption>> = BTreeMap::new();
        for c in couriers {
            by_currency.entry(c.currency).or_default().push(c);
        }
        Ok(StoreDeliverySettingsView {
            pickup_locations: pickups,
            couriers_by_currency: by_currency,
            bank_accounts: banks,
        })
    }

    async fn upsert_pickup_location(
        &self,
        token: &SessionToken,
        loc: ShopPickupLocation,
    ) -> R<Vec<ShopPickupLocation>> {
        self.authorize(token, manager_admin_roles()).await?;
        self.checkout_options.upsert_pickup_location(loc).await;
        Ok(self.checkout_options.list_all_pickup_locations().await)
    }

    async fn delete_pickup_location(
        &self,
        token: &SessionToken,
        id: &DeliveryOptionId,
    ) -> R<Vec<ShopPickupLocation>> {
        self.authorize(token, manager_admin_roles()).await?;
        self.checkout_options.delete_pickup_location(id).await;
        Ok(self.checkout_options.list_all_pickup_locations().await)
    }

    async fn upsert_courier_option(
        &self,
        token: &SessionToken,
        opt: CourierServiceOption,
    ) -> R<Vec<CourierServiceOption>> {
        self.authorize(token, manager_admin_roles()).await?;
        let currency = opt.currency;
        self.checkout_options.upsert_courier_option(opt).await;
        Ok(self
            .checkout_options
            .list_all_courier_options()
            .await
            .into_iter()
            .filter(|c| c.currency == currency)
            .collect())
    }

    async fn delete_courier_option(
        &self,
        token: &SessionToken,
        currency: Currency,
        id: &DeliveryOptionId,
    ) -> R<Vec<CourierServiceOption>> {
        self.authorize(token, manager_admin_roles()).await?;
        self.checkout_options
            .delete_courier_option(id, currency)
            .await;
        Ok(self
            .checkout_options
            .list_all_courier_options()
            .await
            .into_iter()
            .filter(|c| c.currency == currency)
            .collect())
    }

    async fn upsert_bank_account(
        &self,
        token: &SessionToken,
        currency: Currency,
        account: BankAccountConfig,
    ) -> R<BTreeMap<Currency, BankAccountConfig>> {
        self.authorize(token, manager_admin_roles()).await?;
        self.checkout_options
            .upsert_bank_account(currency, account)
            .await;
        Ok(self.checkout_options.list_bank_accounts().await)
    }
}
