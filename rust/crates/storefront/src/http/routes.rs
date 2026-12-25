//! Scala `StorefrontRoutes` (`modules/storefront/02-i-http`): the inbound HTTP adapter binding
//! `/api/v1/storefront` to a [`StorefrontFacade`] with the zio-http behaviour reproduced by `mp_api_kernel::server`.

use std::sync::Arc;

use axum::Json;
use axum::Router;
use axum::body::Body;
use axum::extract::State;
use axum::response::{IntoResponse, Response};
use axum::routing::{MethodRouter, delete, get, patch, post, put};
use http::HeaderMap;

use mp_api_kernel::server::*;
use mp_api_kernel::{BeginUploadRequest, UploadInstruction, UploadReceipt};
use mp_artwork::{ArtworkSubmissionView, PartNumber, UploadId};
use mp_catalog::{Finish, ProductCatalog, ShowcaseListing};
use mp_customers::{CustomerView, RegisteredCompany};
use mp_design::{AssetId, DesignAssetRecord, DesignProject, DesignSummary};
use mp_identity::{OtpChallengeView, SessionToken};
use mp_ordering::{
    CartView, OrderAccessKey, OrderError, OrderLineId, OrderView, PaymentInstructions,
};
use mp_shared::{ArtworkId, ByteSize, Currency, DesignId, OrderId};

use super::api::*;
use crate::facade::StorefrontFacade;
use crate::models::*;

type Failure = ApiFailure<StorefrontError>;
type Res<A> = Result<A, Failure>;

/// Decoder of the `{part}` segment (Scala `PartNumber.parse`: `"Invalid part number: 'first'"`).
pub struct PartNo;

impl SegmentCodec for PartNo {
    type Output = PartNumber;
    fn decode(raw: &str) -> Result<PartNumber, String> {
        PartNumber::parse(raw)
    }
}

#[derive(Clone)]
struct AppState {
    facade: Arc<dyn StorefrontFacade>,
    upload_part_size: ByteSize,
}

type St = State<AppState>;

fn fail(e: StorefrontError) -> Failure {
    let message = e.message();
    ApiFailure::of(e, message)
}

/// The caller's session (`Authorization: Bearer …`), 401 `IdentityFailure(SessionNotFound)` when missing.
fn required(token: Option<SessionToken>) -> Res<SessionToken> {
    token.ok_or_else(|| fail(StorefrontError::session_not_found()))
}

/// A guest order link's key from its `X-Order-Key` header; a missing or malformed key is an unknown link (404).
fn order_key(headers: &HeaderMap) -> Res<OrderAccessKey> {
    header_string(headers, StorefrontApi::ORDER_KEY_HEADER)
        .and_then(|h| OrderAccessKey::new(h).ok())
        .ok_or_else(|| {
            fail(StorefrontError::OrderFailure {
                error: OrderError::OrderLinkNotFound {},
            })
        })
}

/// The guest order a link opens (key checked before the session, like Scala `linked`).
fn linked(headers: &HeaderMap, token: Option<SessionToken>) -> Res<(SessionToken, OrderAccess)> {
    let key = order_key(headers)?;
    Ok((required(token)?, OrderAccess::Link(key)))
}

fn ok<A>(r: Result<A, StorefrontError>) -> Res<Json<A>> {
    r.map(Json).map_err(fail)
}

/// Optional rate limiting of a route (Scala `@@ uploadLimit` / `@@ sessionLimit`; `None` = `Throttles.off`).
fn limited(
    route: MethodRouter<AppState>,
    limiter: &Option<Arc<RateLimiter>>,
) -> MethodRouter<AppState> {
    match limiter {
        Some(l) => route.layer(l.layer()),
        None => route,
    }
}

/// Every storefront route, mounted under `/api/v1/storefront` (Scala `StorefrontRoutes(facade, uploadLimit,
/// sessionLimit, uploadPartSize).routes`).
///
/// - `upload_limit`: rate limiter of the upload routes (announcing a file, receiving its parts); `None` = off.
/// - `session_limit`: rate limiter of guest-session creation (`POST /session`); `None` = off.
/// - `upload_part_size`: `ArtworkStoragePolicy.upload_part_size` — the most of a refused part's body read to drop.
///
/// The server merges this router with the backoffice and system routes, then applies
/// `mp_api_kernel::server::api_fallbacks` (404 for unknown routes / methods) and
/// `request_body_limit(upload_part_size + 1 MiB)` on the final router, plus CORS.
pub fn routes(
    facade: Arc<dyn StorefrontFacade>,
    upload_limit: Option<Arc<RateLimiter>>,
    session_limit: Option<Arc<RateLimiter>>,
    upload_part_size: ByteSize,
) -> Router {
    let state = AppState {
        facade,
        upload_part_size,
    };
    let r = Router::new()
        // ── Catalog & Product Builder
        .route("/catalog", get(get_catalog))
        .route("/showcases", get(list_showcases))
        .route("/currency/rate/{from}/{to}", get(exchange_rate))
        .route("/builder/compatible-finishes", post(compatible_finishes))
        .route("/builder/finish-limits", post(finish_limits))
        .route("/builder/quote", post(quote))
        .route("/builder/preset-quote", post(preset_quote))
        .route("/builder/price-matrix", post(price_matrix))
        // ── Session & authentication
        .route(
            "/session",
            limited(post(start_session), &session_limit).get(current_session),
        )
        .route("/auth/login", post(login))
        .route("/auth/otp/request", post(otp_request))
        .route("/auth/otp/verify", post(otp_verify))
        .route("/auth/logout", post(logout))
        // ── Company registry
        .route("/company-registry/{query}", get(lookup_company))
        // ── Cart
        .route("/cart", get(get_cart))
        .route("/cart/lines", post(add_to_cart).delete(clear_cart))
        .route(
            "/cart/lines/{lineId}/configuration",
            get(cart_line_configuration).put(update_cart_line),
        )
        .route(
            "/cart/lines/{lineId}",
            patch(update_copies).delete(remove_cart_line),
        )
        .route("/cart/promo", put(apply_promo).delete(remove_promo))
        // ── Checkout
        .route("/checkout/options", post(checkout_options))
        .route("/checkout/preview", post(checkout_preview))
        .route("/checkout", post(submit_checkout))
        // ── My account
        .route("/me/orders", get(my_orders))
        .route("/me/addresses", put(update_addresses))
        .route("/me/orders/{orderId}", get(my_order))
        .route(
            "/me/orders/{orderId}/payment-instructions",
            get(my_order_payment),
        )
        .route(
            "/me/orders/{orderId}/artwork",
            get(my_order_artworks).post(my_order_line_artwork),
        )
        .route(
            "/me/orders/{orderId}/lines/{lineId}/production-note",
            put(my_order_production_note),
        )
        .route(
            "/me/orders/{orderId}/artwork/{artworkId}/revisions",
            post(my_order_artwork_revision),
        )
        // ── Guest order link
        .route("/order-link", get(link_order))
        .route("/order-link/payment-instructions", get(link_payment))
        .route(
            "/order-link/artwork",
            get(link_artworks).post(link_line_artwork),
        )
        .route(
            "/order-link/lines/{lineId}/production-note",
            put(link_production_note),
        )
        .route(
            "/order-link/artwork/{artworkId}/revisions",
            post(link_artwork_revision),
        )
        .route("/order-link/claim", post(link_claim))
        // ── File uploads
        .route("/uploads", limited(post(begin_upload), &upload_limit))
        .route(
            "/uploads/{uploadId}/parts/{part}",
            limited(put(receive_part), &upload_limit),
        )
        // ── Draft artwork
        .route("/artwork/drafts", post(upload_draft))
        .route("/artwork/drafts/{artworkId}", delete(delete_draft))
        // ── Design Studio
        .route("/designs", get(list_designs).post(create_design))
        .route("/designs/assets/check", post(check_assets))
        .route("/designs/assets", post(register_asset))
        .route("/designs/assets/{assetId}", get(open_asset))
        .route(
            "/designs/{designId}",
            get(get_design).put(save_design).delete(delete_design),
        )
        .route("/designs/{designId}/name", patch(rename_design))
        .route("/designs/{designId}/duplicate", post(duplicate_design))
        .with_state(state);
    Router::new().nest(StorefrontApi::BASE, r)
}

// ── Catalog & Product Builder ────────────────────────────────────────────────

async fn get_catalog(State(s): St) -> Json<Arc<ProductCatalog>> {
    Json(s.facade.get_catalog().await)
}

async fn list_showcases(State(s): St) -> Json<Vec<ShowcaseListing>> {
    Json(s.facade.list_showcase_listings().await)
}

async fn exchange_rate(
    State(s): St,
    Segs((from, to)): Segs<(Parsed<Currency>, Parsed<Currency>)>,
) -> Res<Json<ExchangeRateQuote>> {
    ok(s.facade.get_exchange_rate(from, to).await)
}

async fn compatible_finishes(
    State(s): St,
    JsonBody(r): JsonBody<CompatibleFinishesRequest>,
) -> Res<Json<Vec<Finish>>> {
    ok(s.facade
        .compatible_finishes(
            &r.category_id,
            &r.component_key,
            &r.material_id,
            r.printing_method_id.as_ref(),
            &r.already_selected_finish_ids,
        )
        .await)
}

async fn finish_limits(State(s): St, JsonBody(r): JsonBody<FinishLimitsRequest>) -> Response {
    match s
        .facade
        .finish_parameter_limits(
            &r.category_id,
            &r.component_key,
            &r.material_id,
            r.printing_method_id.as_ref(),
        )
        .await
    {
        Ok(m) => Json(m).into_response(),
        Err(e) => fail(e).into_response(),
    }
}

async fn quote(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<ConfigureAndQuoteRequest>,
) -> Res<Json<ProductBuilderQuoteResult>> {
    ok(s.facade
        .configure_and_quote(
            &r.cmd,
            r.currency,
            r.speed,
            token.as_ref(),
            r.promo_code.as_deref(),
            r.lang,
        )
        .await)
}

async fn preset_quote(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<PricePresetRequest>,
) -> Res<Json<ProductBuilderQuoteResult>> {
    ok(s.facade
        .price_preset(
            &r.category_id,
            &r.preset_id,
            r.currency,
            r.speed,
            r.specs_override,
            token.as_ref(),
            r.lang,
        )
        .await)
}

async fn price_matrix(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<PriceMatrixRequest>,
) -> Res<Json<PriceMatrix>> {
    ok(s.facade
        .quote_price_matrix(
            &r.cmd,
            &r.quantities,
            r.currency,
            token.as_ref(),
            r.promo_code.as_deref(),
        )
        .await)
}

// ── Session & authentication ─────────────────────────────────────────────────

async fn start_session(State(s): St) -> Json<ShopperSession> {
    Json(s.facade.start_session().await)
}

async fn current_session(State(s): St, Bearer(token): Bearer) -> Res<Json<ShopperSession>> {
    let tok = required(token)?;
    ok(s.facade.current_session(&tok).await)
}

async fn login(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<PasswordLoginRequest>,
) -> Res<Json<SignedIn>> {
    let tok = required(token)?;
    ok(s.facade
        .login_with_password(&tok, &r.email, &r.password)
        .await)
}

async fn otp_request(
    State(s): St,
    JsonBody(r): JsonBody<OtpRequest>,
) -> Res<Json<OtpChallengeView>> {
    ok(s.facade
        .request_customer_otp(r.identifier, r.language)
        .await)
}

async fn otp_verify(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<OtpVerifyRequest>,
) -> Res<Json<SignedIn>> {
    let tok = required(token)?;
    ok(s.facade.verify_otp(&tok, &r.challenge_id, &r.code).await)
}

async fn logout(State(s): St, Bearer(token): Bearer) -> Res<Json<ShopperSession>> {
    let tok = required(token)?;
    Ok(Json(s.facade.logout(&tok).await))
}

// ── Company registry ─────────────────────────────────────────────────────────

async fn lookup_company(
    State(s): St,
    Seg(query): Seg<Parsed<String>>,
    Bearer(token): Bearer,
) -> Res<Json<RegisteredCompany>> {
    let tok = required(token)?;
    ok(s.facade.lookup_company(&tok, &query).await)
}

// ── Cart ─────────────────────────────────────────────────────────────────────

async fn get_cart(State(s): St, Bearer(token): Bearer) -> Res<Json<CartResponse>> {
    let tok = required(token)?;
    ok(s.facade
        .get_cart(&tok)
        .await
        .map(|cart| CartResponse { cart }))
}

async fn add_to_cart(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<AddToCartRequest>,
) -> Res<Json<CartView>> {
    let tok = required(token)?;
    ok(s.facade
        .add_configured_product_to_cart(
            &tok,
            &r.cmd,
            r.currency,
            r.speed,
            r.copies,
            &r.artwork_ids,
            r.production_note.as_deref(),
        )
        .await)
}

async fn cart_line_configuration(
    State(s): St,
    Seg(line_id): Seg<Parsed<OrderLineId>>,
    Bearer(token): Bearer,
) -> Res<Json<CartLineConfiguration>> {
    let tok = required(token)?;
    ok(s.facade.get_cart_line_configuration(&tok, &line_id).await)
}

async fn update_cart_line(
    State(s): St,
    Seg(line_id): Seg<Parsed<OrderLineId>>,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<UpdateCartLineRequest>,
) -> Res<Json<CartView>> {
    let tok = required(token)?;
    ok(s.facade
        .update_cart_line_configuration(
            &tok,
            &line_id,
            &r.cmd,
            r.currency,
            r.speed,
            &r.artwork_ids,
            r.production_note.as_deref(),
        )
        .await)
}

async fn update_copies(
    State(s): St,
    Seg(line_id): Seg<Parsed<OrderLineId>>,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<UpdateCopiesRequest>,
) -> Res<Json<CartView>> {
    let tok = required(token)?;
    ok(s.facade
        .update_cart_line_copies(&tok, &line_id, r.copies)
        .await)
}

async fn remove_cart_line(
    State(s): St,
    Seg(line_id): Seg<Parsed<OrderLineId>>,
    Bearer(token): Bearer,
) -> Res<Json<CartResponse>> {
    let tok = required(token)?;
    ok(s.facade
        .remove_cart_line(&tok, &line_id)
        .await
        .map(|cart| CartResponse { cart }))
}

async fn clear_cart(State(s): St, Bearer(token): Bearer) -> Res<Response> {
    let tok = required(token)?;
    s.facade.clear_cart(&tok).await.map_err(fail)?;
    Ok(no_content())
}

async fn apply_promo(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<ApplyPromoRequest>,
) -> Res<Json<CartView>> {
    let tok = required(token)?;
    ok(s.facade.apply_cart_promo(&tok, &r.code).await)
}

async fn remove_promo(State(s): St, Bearer(token): Bearer) -> Res<Json<CartResponse>> {
    let tok = required(token)?;
    ok(s.facade
        .remove_cart_promo(&tok)
        .await
        .map(|cart| CartResponse { cart }))
}

// ── Checkout ─────────────────────────────────────────────────────────────────

async fn checkout_options(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<CheckoutOptionsRequest>,
) -> Res<Json<CheckoutOptionsView>> {
    let tok = required(token)?;
    ok(s.facade
        .get_checkout_options(&tok, &r.source, r.currency, r.promo_code.as_deref())
        .await)
}

async fn checkout_preview(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<CheckoutPreviewRequest>,
) -> Res<Json<CheckoutPreview>> {
    let tok = required(token)?;
    ok(s.facade
        .preview_checkout(
            &tok,
            &r.source,
            r.currency,
            r.delivery_choice.as_ref(),
            r.promo_code.as_deref(),
        )
        .await)
}

async fn submit_checkout(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(cmd): JsonBody<SubmitCheckoutCmd>,
) -> Res<Json<CheckoutConfirmation>> {
    let tok = required(token)?;
    ok(s.facade.submit_checkout(&tok, cmd).await)
}

// ── My account ───────────────────────────────────────────────────────────────

async fn my_orders(State(s): St, Bearer(token): Bearer) -> Res<Json<Vec<OrderView>>> {
    let tok = required(token)?;
    ok(s.facade.list_my_orders(&tok).await)
}

async fn update_addresses(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<UpdateAddressesRequest>,
) -> Res<Json<CustomerView>> {
    let tok = required(token)?;
    ok(s.facade
        .update_my_addresses(
            &tok,
            r.billing_address,
            r.shipping_addresses,
            r.default_shipping_index,
        )
        .await)
}

async fn my_order(
    State(s): St,
    Seg(order_id): Seg<Parsed<OrderId>>,
    Bearer(token): Bearer,
) -> Res<Json<OrderView>> {
    let tok = required(token)?;
    ok(s.facade.get_order(&tok, &OrderAccess::Mine(order_id)).await)
}

async fn my_order_payment(
    State(s): St,
    Seg(order_id): Seg<Parsed<OrderId>>,
    Bearer(token): Bearer,
) -> Res<Json<PaymentInstructions>> {
    let tok = required(token)?;
    ok(s.facade
        .get_order_payment_instructions(&tok, &OrderAccess::Mine(order_id))
        .await)
}

async fn my_order_artworks(
    State(s): St,
    Seg(order_id): Seg<Parsed<OrderId>>,
    Bearer(token): Bearer,
) -> Res<Json<Vec<ArtworkSubmissionView>>> {
    let tok = required(token)?;
    ok(s.facade
        .list_order_artworks(&tok, &OrderAccess::Mine(order_id))
        .await)
}

async fn my_order_line_artwork(
    State(s): St,
    Seg(order_id): Seg<Parsed<OrderId>>,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<OrderLineArtworkRequest>,
) -> Res<Json<ArtworkSubmissionView>> {
    let tok = required(token)?;
    ok(s.facade
        .upload_order_line_artwork(
            &tok,
            &OrderAccess::Mine(order_id),
            r.line_index,
            &r.component_key,
            r.payload,
        )
        .await)
}

async fn my_order_production_note(
    State(s): St,
    Segs((order_id, line_id)): Segs<(Parsed<OrderId>, Parsed<OrderLineId>)>,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<ProductionNoteRequest>,
) -> Res<Json<OrderView>> {
    let tok = required(token)?;
    ok(s.facade
        .update_order_line_production_note(&tok, &OrderAccess::Mine(order_id), &line_id, r.note)
        .await)
}

async fn my_order_artwork_revision(
    State(s): St,
    Segs((order_id, artwork_id)): Segs<(Parsed<OrderId>, Parsed<ArtworkId>)>,
    Bearer(token): Bearer,
    JsonBody(payload): JsonBody<ArtworkUploadPayload>,
) -> Res<Json<ArtworkSubmissionView>> {
    let tok = required(token)?;
    ok(s.facade
        .reupload_order_artwork(&tok, &OrderAccess::Mine(order_id), &artwork_id, payload)
        .await)
}

// ── Guest order link ─────────────────────────────────────────────────────────

async fn link_order(
    State(s): St,
    Bearer(token): Bearer,
    headers: HeaderMap,
) -> Res<Json<OrderView>> {
    let (tok, access) = linked(&headers, token)?;
    ok(s.facade.get_order(&tok, &access).await)
}

async fn link_payment(
    State(s): St,
    Bearer(token): Bearer,
    headers: HeaderMap,
) -> Res<Json<PaymentInstructions>> {
    let (tok, access) = linked(&headers, token)?;
    ok(s.facade.get_order_payment_instructions(&tok, &access).await)
}

async fn link_artworks(
    State(s): St,
    Bearer(token): Bearer,
    headers: HeaderMap,
) -> Res<Json<Vec<ArtworkSubmissionView>>> {
    let (tok, access) = linked(&headers, token)?;
    ok(s.facade.list_order_artworks(&tok, &access).await)
}

async fn link_line_artwork(
    State(s): St,
    Bearer(token): Bearer,
    headers: HeaderMap,
    JsonBody(r): JsonBody<OrderLineArtworkRequest>,
) -> Res<Json<ArtworkSubmissionView>> {
    let (tok, access) = linked(&headers, token)?;
    ok(s.facade
        .upload_order_line_artwork(&tok, &access, r.line_index, &r.component_key, r.payload)
        .await)
}

async fn link_production_note(
    State(s): St,
    Seg(line_id): Seg<Parsed<OrderLineId>>,
    Bearer(token): Bearer,
    headers: HeaderMap,
    JsonBody(r): JsonBody<ProductionNoteRequest>,
) -> Res<Json<OrderView>> {
    let (tok, access) = linked(&headers, token)?;
    ok(s.facade
        .update_order_line_production_note(&tok, &access, &line_id, r.note)
        .await)
}

async fn link_artwork_revision(
    State(s): St,
    Seg(artwork_id): Seg<Parsed<ArtworkId>>,
    Bearer(token): Bearer,
    headers: HeaderMap,
    JsonBody(payload): JsonBody<ArtworkUploadPayload>,
) -> Res<Json<ArtworkSubmissionView>> {
    let (tok, access) = linked(&headers, token)?;
    ok(s.facade
        .reupload_order_artwork(&tok, &access, &artwork_id, payload)
        .await)
}

async fn link_claim(
    State(s): St,
    Bearer(token): Bearer,
    headers: HeaderMap,
) -> Res<Json<OrderView>> {
    let key = order_key(&headers)?;
    let tok = required(token)?;
    ok(s.facade.link_guest_order_to_account(&tok, &key).await)
}

// ── File uploads ─────────────────────────────────────────────────────────────

async fn begin_upload(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<BeginUploadRequest>,
) -> Res<Response> {
    let tok = required(token)?;
    let ticket = s
        .facade
        .begin_upload(&tok, r.purpose, r.file_name, r.size_bytes)
        .await
        .map_err(fail)?;
    Ok(created(&UploadInstruction::of(
        &ticket,
        StorefrontApi::upload_parts,
    )))
}

async fn receive_part(
    State(s): St,
    Segs((upload_id, part)): Segs<(Parsed<UploadId>, PartNo)>,
    Bearer(token): Bearer,
    body: Body,
) -> Res<Json<UploadReceipt>> {
    let facade = s.facade.clone();
    consuming_body(body, s.upload_part_size, |bytes| async move {
        let tok = required(token)?;
        let progress = facade
            .receive_upload(&tok, &upload_id, part, bytes)
            .await
            .map_err(fail)?;
        Ok(Json(UploadReceipt::of(&progress)))
    })
    .await
}

// ── Draft artwork ────────────────────────────────────────────────────────────

async fn upload_draft(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<DraftArtworkRequest>,
) -> Res<Json<ArtworkSubmissionView>> {
    let tok = required(token)?;
    ok(s.facade
        .upload_draft_artwork(
            &tok,
            &r.component_key,
            r.expected_trim_size,
            r.expected_page_count,
            r.payload,
        )
        .await)
}

async fn delete_draft(
    State(s): St,
    Seg(artwork_id): Seg<Parsed<ArtworkId>>,
    Bearer(token): Bearer,
) -> Res<Response> {
    let tok = required(token)?;
    s.facade
        .delete_draft_artwork(&tok, &artwork_id)
        .await
        .map_err(fail)?;
    Ok(no_content())
}

// ── Design Studio ────────────────────────────────────────────────────────────

async fn list_designs(State(s): St, Bearer(token): Bearer) -> Res<Json<Vec<DesignSummary>>> {
    let tok = required(token)?;
    ok(s.facade.list_my_designs(&tok).await)
}

async fn create_design(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<CreateDesignRequest>,
) -> Res<Json<DesignProject>> {
    let tok = required(token)?;
    ok(s.facade.create_design(&tok, r.id, r.name, r.document).await)
}

async fn check_assets(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<CheckDesignAssetsRequest>,
) -> Res<Json<CheckDesignAssetsResponse>> {
    let tok = required(token)?;
    ok(s.facade
        .check_design_assets(&tok, &r.sha256s)
        .await
        .map(|m| CheckDesignAssetsResponse {
            assets: m.into_values().collect(),
        }))
}

async fn register_asset(
    State(s): St,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<RegisterDesignAssetRequest>,
) -> Res<Json<DesignAssetRecord>> {
    let tok = required(token)?;
    ok(s.facade
        .register_design_asset(&tok, &r.upload_id, r.pixel_width, r.pixel_height)
        .await)
}

/// Streamed download with per-file headers (a plain route in Scala, not part of the OpenAPI document).
async fn open_asset(
    State(s): St,
    PlainSeg(asset_id): PlainSeg<Parsed<AssetId>>,
    Bearer(token): Bearer,
) -> Response {
    let opened = match required(token) {
        Ok(tok) => s
            .facade
            .open_design_asset(&tok, &asset_id)
            .await
            .map_err(fail),
        Err(f) => Err(f),
    };
    match opened {
        Err(f) => f.into_response(),
        Ok((record, content)) => {
            let file_name: String = record
                .file_name
                .value()
                .chars()
                .map(|c| {
                    if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') {
                        c
                    } else {
                        '_'
                    }
                })
                .collect();
            let disposition = format!(
                "{}; filename=\"{file_name}\"",
                if record.format.inline_safe() {
                    "inline"
                } else {
                    "attachment"
                }
            );
            download(
                content,
                &[
                    ("Content-Disposition", disposition.as_str()),
                    ("X-Content-Type-Options", "nosniff"),
                    (
                        "Content-Security-Policy",
                        "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox",
                    ),
                    ("Cache-Control", "private, max-age=3600"),
                ],
            )
        }
    }
}

async fn get_design(
    State(s): St,
    Seg(design_id): Seg<Parsed<DesignId>>,
    Bearer(token): Bearer,
) -> Res<Json<DesignProject>> {
    let tok = required(token)?;
    ok(s.facade.get_design(&tok, &design_id).await)
}

async fn save_design(
    State(s): St,
    Seg(design_id): Seg<Parsed<DesignId>>,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<SaveDesignRequest>,
) -> Res<Json<DesignProject>> {
    let tok = required(token)?;
    ok(s.facade
        .save_design(&tok, design_id, r.expected_revision, r.name, r.document)
        .await)
}

async fn rename_design(
    State(s): St,
    Seg(design_id): Seg<Parsed<DesignId>>,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<RenameDesignRequest>,
) -> Res<Json<DesignProject>> {
    let tok = required(token)?;
    ok(s.facade.rename_design(&tok, &design_id, &r.name).await)
}

async fn duplicate_design(
    State(s): St,
    Seg(design_id): Seg<Parsed<DesignId>>,
    Bearer(token): Bearer,
    JsonBody(r): JsonBody<DuplicateDesignRequest>,
) -> Res<Json<DesignProject>> {
    let tok = required(token)?;
    ok(s.facade.duplicate_design(&tok, &design_id, &r.name).await)
}

async fn delete_design(
    State(s): St,
    Seg(design_id): Seg<Parsed<DesignId>>,
    Bearer(token): Bearer,
) -> Res<Response> {
    let tok = required(token)?;
    s.facade
        .delete_design(&tok, &design_id)
        .await
        .map_err(fail)?;
    Ok(no_content())
}
