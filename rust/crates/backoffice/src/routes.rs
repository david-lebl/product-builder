//! Scala `02-i-http` `BackofficeRoutes`: axum routes for `/api/v1/admin`, bound to [`BackofficeFacade`].
//! Every route except login requires `Authorization: Bearer <staff SessionToken>` (401 `Unauthenticated` with
//! the default reason when absent); role checks are enforced by the facade.

use std::collections::BTreeMap;
use std::sync::Arc;

use axum::Json;
use axum::Router;
use axum::body::Body;
use axum::extract::State;
use axum::response::{IntoResponse, Response};
use axum::routing::{MethodRouter, delete, get, post, put};
use mp_api_kernel::server::*;
use mp_api_kernel::{BeginUploadRequest, UploadInstruction, UploadReceipt};
use mp_artwork::{ArtworkSubmissionView, PartNumber, UploadId};
use mp_catalog::{
    CompatibilityRule, CompatibilityRuleset, Finish, Material, PrintingMethod, ProductCatalog,
    ProductCategory, RuleId, ShowcaseListing,
};
use mp_customers::{
    CustomerFilter, CustomerView, PaymentTerms, RegisterCustomerCmd, RegisteredCompany,
    UpdateCustomerProfileCmd,
};
use mp_design::{
    DesignSnapshot, ProductionFileRole, ProductionOutput, ProductionOutputId, ProductionProfile,
};
use mp_identity::{CreateStaffCmd, SessionToken, StaffMemberView};
use mp_ordering::{
    BankAccountConfig, CourierServiceOption, DeliveryOptionId, EditOrderLineCmd, OrderFilter,
    OrderView, ShopPickupLocation,
};
use mp_pricing::{CustomerPriceAgreement, Pricelist, ProductionCostSheet, PromoCode};
use mp_shared::{
    ArtworkId, ByteSize, CategoryId, Currency, CustomerId, DiscountCodeId, EmployeeId, FinishId,
    MaterialId, OrderId, PrintingMethodId,
};

use crate::api::*;
use crate::facade::BackofficeFacade;
use crate::models::*;

impl ApiErrorMessage for BackofficeError {
    fn api_message(&self) -> String {
        self.message()
    }
}

type Failure = ApiFailure<BackofficeError>;
type JsonResult<T> = Result<Json<T>, Failure>;

#[derive(Clone)]
struct Ctx {
    f: Arc<dyn BackofficeFacade>,
    upload_part_size: ByteSize,
}

type St = State<Ctx>;

/// Scala `authed`: the bearer token, or 401 `Unauthenticated("Authentication required")`.
fn authed(token: Option<SessionToken>) -> Result<SessionToken, Failure> {
    token.ok_or_else(|| Failure::from(BackofficeError::unauthenticated()))
}

/// Segment decoder for upload part numbers (Scala `PartNumber.parse`).
pub struct PartNo;
impl SegmentCodec for PartNo {
    type Output = PartNumber;
    fn decode(raw: &str) -> Result<PartNumber, String> {
        PartNumber::parse(raw)
    }
}

/// Every backoffice route under `/api/v1/admin` (Scala `BackofficeRoutes(facade, uploadLimit, uploadPartSize)`).
///
/// - `upload_limit`: the rate limiter guarding the upload routes (announcement + parts; Scala `uploadLimit`
///   aspect) — the server passes the **same** `Arc` it gives the storefront routes; `None` = no throttling.
/// - `upload_part_size`: `ArtworkStoragePolicy::upload_part_size`, the most of a refused part's body read to drop.
///
/// The router is not finished: the server merges it with the storefront / system routes, then applies
/// [`api_fallbacks`] and [`request_body_limit`]`(upload_part_size + 1 MiB)` (and CORS) on the result.
pub fn routes(
    facade: Arc<dyn BackofficeFacade>,
    upload_limit: Option<Arc<RateLimiter>>,
    upload_part_size: ByteSize,
) -> Router {
    let limited = |mr: MethodRouter<Ctx>| -> MethodRouter<Ctx> {
        match &upload_limit {
            Some(l) => mr.layer(l.layer()),
            None => mr,
        }
    };
    let inner: Router<Ctx> = Router::new()
        // auth
        .route("/auth/login", post(login_staff))
        .route("/auth/session", get(validate_staff_session))
        .route("/auth/logout", post(logout_staff))
        // dashboard
        .route("/dashboard", get(get_dashboard_summary))
        // orders
        .route("/orders/search", post(list_orders))
        .route("/orders/line-edits", post(edit_order_line))
        .route("/orders/{orderId}", get(get_order))
        .route("/orders/{orderId}/accept", post(accept_order))
        .route("/orders/{orderId}/hold", post(put_order_on_hold))
        .route("/orders/{orderId}/resume", post(resume_order_from_hold))
        .route("/orders/{orderId}/advance", post(advance_order_stage))
        .route(
            "/orders/{orderId}/payment/confirm",
            post(confirm_order_payment),
        )
        .route(
            "/orders/{orderId}/payment/status",
            post(mark_order_payment_status),
        )
        .route("/orders/{orderId}/cancel", post(cancel_order))
        .route("/orders/{orderId}/notes", post(add_order_internal_note))
        // uploads
        .route("/uploads", limited(post(begin_upload)))
        .route(
            "/uploads/{uploadId}/parts/{part}",
            limited(put(receive_upload)),
        )
        // artwork
        .route(
            "/orders/{orderId}/artwork",
            get(list_order_artwork).post(upload_staff_order_line_artwork),
        )
        .route("/artwork/{artworkId}/approve", post(approve_artwork))
        .route(
            "/artwork/{artworkId}/request-changes",
            post(request_artwork_changes),
        )
        .route("/artwork/{artworkId}/reject", post(reject_artwork))
        .route(
            "/orders/{orderId}/artwork/{artworkId}/revisions",
            post(upload_staff_artwork_revision),
        )
        .route(
            "/orders/{orderId}/artwork/{artworkId}/preflight",
            post(rerun_artwork_preflight),
        )
        // production
        .route("/production-profiles", get(list_production_profiles))
        .route(
            "/orders/{orderId}/design-snapshots",
            get(list_order_design_snapshots),
        )
        .route(
            "/orders/{orderId}/production-outputs",
            get(list_order_production_outputs).post(generate_production_pdf),
        )
        .route(
            "/production-outputs/{outputId}/files/{role}",
            get(download_production_file),
        )
        // catalog
        .route("/catalog", get(get_catalog))
        .route("/catalog/ruleset", get(get_ruleset))
        .route("/catalog/categories", put(upsert_category))
        .route("/catalog/categories/{id}", delete(delete_category))
        .route("/catalog/materials", put(upsert_material))
        .route("/catalog/materials/{id}", delete(delete_material))
        .route("/catalog/finishes", put(upsert_finish))
        .route("/catalog/finishes/{id}", delete(delete_finish))
        .route("/catalog/printing-methods", put(upsert_printing_method))
        .route(
            "/catalog/printing-methods/{id}",
            delete(delete_printing_method),
        )
        .route("/catalog/showcases", put(upsert_showcase_listing))
        .route(
            "/catalog/showcases/{categoryId}",
            delete(delete_showcase_listing),
        )
        .route("/catalog/rules", put(upsert_rule))
        .route("/catalog/rules/{id}", delete(delete_rule))
        // pricing
        .route(
            "/pricing/pricelists",
            get(list_pricelists).put(save_pricelist),
        )
        .route(
            "/pricing/agreements",
            get(list_agreements).put(save_agreement),
        )
        .route("/pricing/agreements/delete", post(delete_agreement))
        .route(
            "/pricing/promo-codes",
            get(list_promo_codes).put(save_promo_code),
        )
        .route(
            "/pricing/promo-codes/{id}/active",
            post(set_promo_code_active),
        )
        .route("/pricing/promo-codes/{id}", delete(delete_promo_code))
        .route(
            "/pricing/cost-sheets",
            get(list_cost_sheets).put(save_cost_sheet),
        )
        .route("/pricing/margin-simulation", post(simulate_margin))
        // customers
        .route("/customers/search", post(list_customers))
        .route("/customers/profile", put(update_customer_profile))
        .route("/customers", post(register_customer))
        .route("/customers/{customerId}", get(get_customer_detail))
        .route("/customers/{customerId}/approve", post(approve_customer))
        .route("/customers/{customerId}/suspend", post(suspend_customer))
        .route(
            "/customers/{customerId}/deactivate",
            post(deactivate_customer),
        )
        .route("/customers/{customerId}/tier", post(change_customer_tier))
        .route(
            "/customers/{customerId}/payment-terms",
            post(grant_customer_payment_terms),
        )
        .route("/customers/{customerId}/notes", post(add_customer_note))
        .route("/company-registry/{query}", get(lookup_company))
        // staff
        .route("/staff", get(list_staff_members).post(create_staff_member))
        .route("/staff/password-reset", post(reset_staff_password))
        .route("/staff/{employeeId}/roles", put(update_staff_roles))
        .route("/staff/{employeeId}/active", post(set_staff_active))
        // settings
        .route("/settings/delivery", get(get_store_delivery_settings))
        .route("/settings/pickup-locations", put(upsert_pickup_location))
        .route(
            "/settings/pickup-locations/{id}",
            delete(delete_pickup_location),
        )
        .route("/settings/couriers", put(upsert_courier_option))
        .route(
            "/settings/couriers/{currency}/{id}",
            delete(delete_courier_option),
        )
        .route(
            "/settings/bank-accounts/{currency}",
            put(upsert_bank_account),
        );
    Router::new()
        .nest(BackofficeApi::BASE, inner)
        .with_state(Ctx {
            f: facade,
            upload_part_size,
        })
}

// ── Auth ─────────────────────────────────────────────────────────────────────

async fn login_staff(
    State(c): St,
    JsonBody(b): JsonBody<StaffLoginRequest>,
) -> JsonResult<StaffAuthResult> {
    Ok(Json(c.f.login_staff(&b.email, &b.password).await?))
}

async fn validate_staff_session(State(c): St, Bearer(t): Bearer) -> JsonResult<StaffAuthResult> {
    let t = authed(t)?;
    Ok(Json(c.f.validate_staff_session(&t).await?))
}

async fn logout_staff(State(c): St, Bearer(t): Bearer) -> Result<Response, Failure> {
    let t = authed(t)?;
    c.f.logout_staff(&t).await;
    Ok(no_content())
}

// ── Dashboard ────────────────────────────────────────────────────────────────

async fn get_dashboard_summary(
    State(c): St,
    Bearer(t): Bearer,
) -> JsonResult<BackofficeDashboardSummary> {
    let t = authed(t)?;
    Ok(Json(c.f.get_dashboard_summary(&t).await?))
}

// ── Orders ───────────────────────────────────────────────────────────────────

type OrderSeg = Seg<Parsed<OrderId>>;

async fn list_orders(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<OrderFilter>,
) -> JsonResult<Vec<OrderView>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_orders(&t, &b).await?))
}

async fn get_order(State(c): St, Seg(id): OrderSeg, Bearer(t): Bearer) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(c.f.get_order(&t, &id).await?))
}

async fn accept_order(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<NoteRequest>,
) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(c.f.accept_order(&t, &id, b.note).await?))
}

async fn put_order_on_hold(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ReasonRequest>,
) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(c.f.put_order_on_hold(&t, &id, b.reason).await?))
}

async fn resume_order_from_hold(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<NoteRequest>,
) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(c.f.resume_order_from_hold(&t, &id, b.note).await?))
}

async fn advance_order_stage(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<AdvanceStageRequest>,
) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(
        c.f.advance_order_stage(&t, &id, b.target, b.note).await?,
    ))
}

async fn confirm_order_payment(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<NoteRequest>,
) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(c.f.confirm_order_payment(&t, &id, b.note).await?))
}

async fn mark_order_payment_status(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<PaymentStatusRequest>,
) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(
        c.f.mark_order_payment_status(&t, &id, b.status, b.note)
            .await?,
    ))
}

async fn edit_order_line(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<EditOrderLineCmd>,
) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(c.f.edit_order_line(&t, b).await?))
}

async fn cancel_order(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ReasonRequest>,
) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(c.f.cancel_order(&t, &id, b.reason).await?))
}

async fn add_order_internal_note(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<TextRequest>,
) -> JsonResult<OrderView> {
    let t = authed(t)?;
    Ok(Json(c.f.add_order_internal_note(&t, &id, b.text).await?))
}

// ── Uploads ──────────────────────────────────────────────────────────────────

async fn begin_upload(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(r): JsonBody<BeginUploadRequest>,
) -> Result<Response, Failure> {
    let t = authed(t)?;
    let ticket =
        c.f.begin_upload(&t, r.purpose, r.file_name, r.size_bytes)
            .await?;
    Ok(created(&UploadInstruction::of(
        &ticket,
        BackofficeApi::upload_parts,
    )))
}

async fn receive_upload(
    State(c): St,
    Segs((upload_id, part)): Segs<(Parsed<UploadId>, PartNo)>,
    Bearer(t): Bearer,
    body: Body,
) -> JsonResult<UploadReceipt> {
    let f = c.f.clone();
    consuming_body(body, c.upload_part_size, |bytes| async move {
        let t = authed(t)?;
        let progress = f.receive_upload(&t, &upload_id, part, bytes).await?;
        Ok(Json(UploadReceipt::of(&progress)))
    })
    .await
}

// ── Artwork ──────────────────────────────────────────────────────────────────

type ArtworkSeg = Seg<Parsed<ArtworkId>>;

async fn list_order_artwork(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
) -> JsonResult<Vec<ArtworkSubmissionView>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_order_artwork(&t, &id).await?))
}

async fn approve_artwork(
    State(c): St,
    Seg(id): ArtworkSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ApproveArtworkRequest>,
) -> JsonResult<ArtworkSubmissionView> {
    let t = authed(t)?;
    Ok(Json(
        c.f.approve_artwork(&t, &id, b.override_failures).await?,
    ))
}

async fn request_artwork_changes(
    State(c): St,
    Seg(id): ArtworkSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<TextRequest>,
) -> JsonResult<ArtworkSubmissionView> {
    let t = authed(t)?;
    Ok(Json(c.f.request_artwork_changes(&t, &id, b.text).await?))
}

async fn reject_artwork(
    State(c): St,
    Seg(id): ArtworkSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ReasonRequest>,
) -> JsonResult<ArtworkSubmissionView> {
    let t = authed(t)?;
    Ok(Json(c.f.reject_artwork(&t, &id, b.reason).await?))
}

async fn upload_staff_artwork_revision(
    State(c): St,
    Segs((order_id, artwork_id)): Segs<(Parsed<OrderId>, Parsed<ArtworkId>)>,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<StaffArtworkUploadPayload>,
) -> JsonResult<ArtworkSubmissionView> {
    let t = authed(t)?;
    Ok(Json(
        c.f.upload_staff_artwork_revision(&t, &order_id, &artwork_id, b)
            .await?,
    ))
}

async fn upload_staff_order_line_artwork(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<StaffOrderLineArtworkRequest>,
) -> JsonResult<ArtworkSubmissionView> {
    let t = authed(t)?;
    Ok(Json(
        c.f.upload_staff_order_line_artwork(&t, &id, b.line_index, b.component_key, b.payload)
            .await?,
    ))
}

async fn rerun_artwork_preflight(
    State(c): St,
    Segs((order_id, artwork_id)): Segs<(Parsed<OrderId>, Parsed<ArtworkId>)>,
    Bearer(t): Bearer,
) -> JsonResult<ArtworkSubmissionView> {
    let t = authed(t)?;
    Ok(Json(
        c.f.rerun_artwork_preflight(&t, &order_id, &artwork_id)
            .await?,
    ))
}

// ── Manufacturing PDFs ───────────────────────────────────────────────────────

async fn list_production_profiles(
    State(c): St,
    Bearer(t): Bearer,
) -> JsonResult<Vec<ProductionProfile>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_production_profiles(&t).await?))
}

async fn list_order_design_snapshots(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
) -> JsonResult<Vec<DesignSnapshot>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_order_design_snapshots(&t, &id).await?))
}

async fn list_order_production_outputs(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
) -> JsonResult<Vec<ProductionOutput>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_order_production_outputs(&t, &id).await?))
}

async fn generate_production_pdf(
    State(c): St,
    Seg(id): OrderSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<GenerateProductionPdfRequest>,
) -> JsonResult<ProductionOutput> {
    let t = authed(t)?;
    Ok(Json(
        c.f.generate_production_pdf(&t, &id, &b.snapshot_id, &b.profile_id)
            .await?,
    ))
}

/// Streamed download with per-file headers: a plain route (Scala: not part of the OpenAPI document), so a bad
/// segment is a plain `MalformedPath` and every facade error goes through the error envelope.
async fn download_production_file(
    State(c): St,
    PlainSegs((output_id, role)): PlainSegs<(
        Parsed<ProductionOutputId>,
        Parsed<ProductionFileRole>,
    )>,
    Bearer(t): Bearer,
) -> Response {
    let result = async {
        let t = authed(t)?;
        let (file, content) = c.f.download_production_file(&t, &output_id, role).await?;
        let file_name: String = file
            .file_name
            .value()
            .chars()
            .map(|ch| {
                if ch.is_ascii_alphanumeric() || matches!(ch, '.' | '_' | '-') {
                    ch
                } else {
                    '_'
                }
            })
            .collect();
        let disposition = format!("attachment; filename=\"{file_name}\"");
        Ok::<Response, Failure>(download(
            content,
            &[
                ("Content-Disposition", disposition.as_str()),
                ("X-Content-Type-Options", "nosniff"),
                ("Cache-Control", "private, no-store"),
            ],
        ))
    }
    .await;
    match result {
        Ok(r) => r,
        Err(e) => e.into_response(),
    }
}

// ── Catalog ──────────────────────────────────────────────────────────────────

async fn get_catalog(State(c): St, Bearer(t): Bearer) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.get_catalog(&t).await?))
}

async fn get_ruleset(State(c): St, Bearer(t): Bearer) -> JsonResult<CompatibilityRuleset> {
    let t = authed(t)?;
    Ok(Json(c.f.get_ruleset(&t).await?))
}

async fn upsert_category(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ProductCategory>,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.upsert_category(&t, b).await?))
}

async fn delete_category(
    State(c): St,
    Seg(id): Seg<Parsed<CategoryId>>,
    Bearer(t): Bearer,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.delete_category(&t, &id).await?))
}

async fn upsert_material(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<Material>,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.upsert_material(&t, b).await?))
}

async fn delete_material(
    State(c): St,
    Seg(id): Seg<Parsed<MaterialId>>,
    Bearer(t): Bearer,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.delete_material(&t, &id).await?))
}

async fn upsert_finish(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<Finish>,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.upsert_finish(&t, b).await?))
}

async fn delete_finish(
    State(c): St,
    Seg(id): Seg<Parsed<FinishId>>,
    Bearer(t): Bearer,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.delete_finish(&t, &id).await?))
}

async fn upsert_printing_method(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<PrintingMethod>,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.upsert_printing_method(&t, b).await?))
}

async fn delete_printing_method(
    State(c): St,
    Seg(id): Seg<Parsed<PrintingMethodId>>,
    Bearer(t): Bearer,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.delete_printing_method(&t, &id).await?))
}

async fn upsert_showcase_listing(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ShowcaseListing>,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.upsert_showcase_listing(&t, b).await?))
}

async fn delete_showcase_listing(
    State(c): St,
    Seg(id): Seg<Parsed<CategoryId>>,
    Bearer(t): Bearer,
) -> JsonResult<ProductCatalog> {
    let t = authed(t)?;
    Ok(Json(c.f.delete_showcase_listing(&t, &id).await?))
}

async fn upsert_rule(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<CompatibilityRule>,
) -> JsonResult<CompatibilityRuleset> {
    let t = authed(t)?;
    Ok(Json(c.f.upsert_rule(&t, b).await?))
}

async fn delete_rule(
    State(c): St,
    Seg(id): Seg<Parsed<RuleId>>,
    Bearer(t): Bearer,
) -> JsonResult<CompatibilityRuleset> {
    let t = authed(t)?;
    Ok(Json(c.f.delete_rule(&t, &id).await?))
}

// ── Pricing ──────────────────────────────────────────────────────────────────

async fn list_pricelists(State(c): St, Bearer(t): Bearer) -> JsonResult<Vec<Pricelist>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_pricelists(&t).await?))
}

async fn save_pricelist(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<Pricelist>,
) -> JsonResult<Pricelist> {
    let t = authed(t)?;
    Ok(Json(c.f.save_pricelist(&t, b).await?))
}

async fn list_agreements(
    State(c): St,
    Bearer(t): Bearer,
) -> JsonResult<Vec<CustomerPriceAgreement>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_agreements(&t).await?))
}

async fn save_agreement(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<CustomerPriceAgreement>,
) -> JsonResult<CustomerPriceAgreement> {
    let t = authed(t)?;
    Ok(Json(c.f.save_agreement(&t, b).await?))
}

async fn delete_agreement(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<DeleteAgreementRequest>,
) -> Result<Response, Failure> {
    let t = authed(t)?;
    c.f.delete_agreement(&t, &b.target, b.currency).await?;
    Ok(no_content())
}

async fn list_promo_codes(State(c): St, Bearer(t): Bearer) -> JsonResult<Vec<PromoCode>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_promo_codes(&t).await?))
}

async fn save_promo_code(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<PromoCode>,
) -> JsonResult<PromoCode> {
    let t = authed(t)?;
    Ok(Json(c.f.save_promo_code(&t, b).await?))
}

async fn set_promo_code_active(
    State(c): St,
    Seg(id): Seg<Parsed<DiscountCodeId>>,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ActiveRequest>,
) -> JsonResult<PromoCode> {
    let t = authed(t)?;
    Ok(Json(c.f.set_promo_code_active(&t, &id, b.active).await?))
}

async fn delete_promo_code(
    State(c): St,
    Seg(id): Seg<Parsed<DiscountCodeId>>,
    Bearer(t): Bearer,
) -> Result<Response, Failure> {
    let t = authed(t)?;
    c.f.delete_promo_code(&t, &id).await?;
    Ok(no_content())
}

async fn list_cost_sheets(State(c): St, Bearer(t): Bearer) -> JsonResult<Vec<ProductionCostSheet>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_cost_sheets(&t).await?))
}

async fn save_cost_sheet(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ProductionCostSheet>,
) -> JsonResult<ProductionCostSheet> {
    let t = authed(t)?;
    Ok(Json(c.f.save_cost_sheet(&t, b).await?))
}

async fn simulate_margin(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<MarginSimulationCmd>,
) -> JsonResult<MarginSimulationResult> {
    let t = authed(t)?;
    Ok(Json(c.f.simulate_margin(&t, b).await?))
}

// ── Customers ────────────────────────────────────────────────────────────────

type CustomerSeg = Seg<Parsed<CustomerId>>;

async fn list_customers(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<CustomerFilter>,
) -> JsonResult<Vec<CustomerView>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_customers(&t, &b).await?))
}

async fn get_customer_detail(
    State(c): St,
    Seg(id): CustomerSeg,
    Bearer(t): Bearer,
) -> JsonResult<CustomerDetailView> {
    let t = authed(t)?;
    Ok(Json(c.f.get_customer_detail(&t, &id).await?))
}

async fn lookup_company(
    State(c): St,
    Seg(query): Seg<Parsed<String>>,
    Bearer(t): Bearer,
) -> JsonResult<RegisteredCompany> {
    let t = authed(t)?;
    Ok(Json(c.f.lookup_company(&t, &query).await?))
}

async fn register_customer(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<RegisterCustomerCmd>,
) -> JsonResult<CustomerView> {
    let t = authed(t)?;
    Ok(Json(c.f.register_customer(&t, b).await?))
}

async fn approve_customer(
    State(c): St,
    Seg(id): CustomerSeg,
    Bearer(t): Bearer,
) -> JsonResult<CustomerView> {
    let t = authed(t)?;
    Ok(Json(c.f.approve_customer(&t, &id).await?))
}

async fn suspend_customer(
    State(c): St,
    Seg(id): CustomerSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ReasonRequest>,
) -> JsonResult<CustomerView> {
    let t = authed(t)?;
    Ok(Json(c.f.suspend_customer(&t, &id, b.reason).await?))
}

async fn deactivate_customer(
    State(c): St,
    Seg(id): CustomerSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ReasonRequest>,
) -> JsonResult<CustomerView> {
    let t = authed(t)?;
    Ok(Json(c.f.deactivate_customer(&t, &id, b.reason).await?))
}

async fn change_customer_tier(
    State(c): St,
    Seg(id): CustomerSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<TierRequest>,
) -> JsonResult<CustomerView> {
    let t = authed(t)?;
    Ok(Json(c.f.change_customer_tier(&t, &id, b.tier).await?))
}

async fn grant_customer_payment_terms(
    State(c): St,
    Seg(id): CustomerSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<PaymentTerms>,
) -> JsonResult<CustomerView> {
    let t = authed(t)?;
    Ok(Json(c.f.grant_customer_payment_terms(&t, &id, b).await?))
}

async fn update_customer_profile(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<UpdateCustomerProfileCmd>,
) -> JsonResult<CustomerView> {
    let t = authed(t)?;
    Ok(Json(c.f.update_customer_profile(&t, b).await?))
}

async fn add_customer_note(
    State(c): St,
    Seg(id): CustomerSeg,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<TextRequest>,
) -> JsonResult<CustomerView> {
    let t = authed(t)?;
    Ok(Json(c.f.add_customer_note(&t, &id, b.text).await?))
}

// ── Staff ────────────────────────────────────────────────────────────────────

async fn list_staff_members(State(c): St, Bearer(t): Bearer) -> JsonResult<Vec<StaffMemberView>> {
    let t = authed(t)?;
    Ok(Json(c.f.list_staff_members(&t).await?))
}

async fn create_staff_member(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<CreateStaffCmd>,
) -> JsonResult<StaffMemberView> {
    let t = authed(t)?;
    Ok(Json(c.f.create_staff_member(&t, b).await?))
}

async fn update_staff_roles(
    State(c): St,
    Seg(id): Seg<Parsed<EmployeeId>>,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<RolesRequest>,
) -> JsonResult<StaffMemberView> {
    let t = authed(t)?;
    Ok(Json(c.f.update_staff_roles(&t, &id, b.roles).await?))
}

async fn set_staff_active(
    State(c): St,
    Seg(id): Seg<Parsed<EmployeeId>>,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ActiveRequest>,
) -> JsonResult<StaffMemberView> {
    let t = authed(t)?;
    Ok(Json(c.f.set_staff_active(&t, &id, b.active).await?))
}

async fn reset_staff_password(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<PasswordResetRequest>,
) -> Result<Response, Failure> {
    let t = authed(t)?;
    c.f.reset_staff_password(&t, &b.email, &b.new_password)
        .await?;
    Ok(no_content())
}

// ── Settings ─────────────────────────────────────────────────────────────────

async fn get_store_delivery_settings(
    State(c): St,
    Bearer(t): Bearer,
) -> JsonResult<StoreDeliverySettingsView> {
    let t = authed(t)?;
    Ok(Json(c.f.get_store_delivery_settings(&t).await?))
}

async fn upsert_pickup_location(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<ShopPickupLocation>,
) -> JsonResult<Vec<ShopPickupLocation>> {
    let t = authed(t)?;
    Ok(Json(c.f.upsert_pickup_location(&t, b).await?))
}

async fn delete_pickup_location(
    State(c): St,
    Seg(id): Seg<Parsed<DeliveryOptionId>>,
    Bearer(t): Bearer,
) -> JsonResult<Vec<ShopPickupLocation>> {
    let t = authed(t)?;
    Ok(Json(c.f.delete_pickup_location(&t, &id).await?))
}

async fn upsert_courier_option(
    State(c): St,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<CourierServiceOption>,
) -> JsonResult<Vec<CourierServiceOption>> {
    let t = authed(t)?;
    Ok(Json(c.f.upsert_courier_option(&t, b).await?))
}

async fn delete_courier_option(
    State(c): St,
    Segs((currency, id)): Segs<(Parsed<Currency>, Parsed<DeliveryOptionId>)>,
    Bearer(t): Bearer,
) -> JsonResult<Vec<CourierServiceOption>> {
    let t = authed(t)?;
    Ok(Json(c.f.delete_courier_option(&t, currency, &id).await?))
}

async fn upsert_bank_account(
    State(c): St,
    Seg(currency): Seg<Parsed<Currency>>,
    Bearer(t): Bearer,
    JsonBody(b): JsonBody<BankAccountConfig>,
) -> JsonResult<BTreeMap<Currency, BankAccountConfig>> {
    let t = authed(t)?;
    Ok(Json(c.f.upsert_bank_account(&t, currency, b).await?))
}
