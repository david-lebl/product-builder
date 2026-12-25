//! Scala `StorefrontFacadeLive` (`modules/storefront/01-c-core`): the storefront BFF over the bounded contexts'
//! public inbound ports.

use std::collections::{BTreeMap, BTreeSet};
use std::sync::Arc;

use async_trait::async_trait;
use chrono::Datelike;
use futures::future::join_all;
use indexmap::{IndexMap, IndexSet};
use rust_decimal::Decimal;

use mp_artwork::{
    ArtworkOwner, ArtworkService, ArtworkSource, ArtworkStatus, ArtworkSubmissionView,
    BeginUploadCmd, PartNumber, PreflightRequirement, UploadArtworkCmd, UploadId, UploadOwner,
    UploadProgress, UploadPurpose, UploadRevisionCmd, UploadTicket, Uploader,
};
use mp_catalog::{
    CatalogService, ConfigurationId, ConfigureProductCmd, ConfiguredProduct, Finish, FinishType,
    PresetId, ProductCatalog, ProductSpecs, ShowcaseListing,
};
use mp_customers::{
    CompanyRegistry, CustomerActor, CustomerError, CustomerService, CustomerStatus, CustomerView,
    CzechBusinessIds, Ico, PaymentTerms, RegisteredCompany, UpdateCustomerAddressesCmd,
    company_registry,
};
use mp_design::{
    AssetId, CreateDesignCmd, CreateSnapshotCmd, DesignAssetArea, DesignAssetRecord,
    DesignDocument, DesignError, DesignProductionService, DesignProject, DesignService,
    DesignSummary, GenerateProductionPdfCmd, ProductionOutputId, ProductionProfiles,
    RegisterDesignAssetCmd, SaveDesignCmd,
};
use mp_identity::{
    AuthSession, IdentityError, IdentityService, LoginIdentifier, OtpChallengeId, OtpChallengeView,
    OtpCode, SessionToken,
};
use mp_manufacturing::ManufacturingService;
use mp_ordering::{
    AppliedPromoSnapshot, CartLine, CartService, CartView, CheckoutOptionsService,
    DeliveryOptionChoice, DeliverySelection, OrderAccessKey, OrderActor, OrderCustomerSnapshot,
    OrderError, OrderLineId, OrderNumber, OrderService, OrderView, PaymentInstructions,
    PlaceOrderCmd, side_ink_snapshot,
};
use mp_pricing::{EvaluatePromoCmd, PriceQuote, PriceQuoteCmd, PricingService, PromoEvaluation};
use mp_shared::{
    Address, ArtworkId, BlobContent, ByteSize, ByteStream, CategoryId, ComponentKey, Currency,
    CustomerId, DesignId, DesignSnapshotId, Dimension2D, EmailAddress, FinishId, IdSequence,
    Language, ManufacturingSpeed, MaterialId, Money, NonEmptyString, NonEmptyVec, NonNegativeMm,
    OrderId, PrintingMethodId, Quantity, QuoteId, Sha256Digest, Shopper, decimal, time,
};

use crate::currency::CurrencyConversionService;
use crate::facade::StorefrontFacade;
use crate::models::*;
use crate::translators::{self as tr, full_name};

/// Price-matrix rows (configure + 3 speed quotes each) evaluated concurrently; order is preserved.
const PRICE_MATRIX_SPEEDS: [ManufacturingSpeed; 3] = [
    ManufacturingSpeed::Economy,
    ManufacturingSpeed::Standard,
    ManufacturingSpeed::Express,
];

/// Line id used for quick-order lines in options / preview, so repeated previews don't consume the id sequence.
const QUICK_PREVIEW_LINE_ID: &str = "quick-preview";

/// The storefront BFF implementation (Scala `StorefrontFacadeLive`). Build it with
/// [`StorefrontFacadeLive::make`].
pub struct StorefrontFacadeLive {
    catalog: Arc<dyn CatalogService>,
    pricing: Arc<dyn PricingService>,
    customers: Arc<dyn CustomerService>,
    identity: Arc<dyn IdentityService>,
    artwork: Arc<dyn ArtworkService>,
    carts: Arc<dyn CartService>,
    checkout_options: Arc<dyn CheckoutOptionsService>,
    orders: Arc<dyn OrderService>,
    manufacturing: Arc<dyn ManufacturingService>,
    designs: Arc<dyn DesignService>,
    production: Arc<dyn DesignProductionService>,
    id_sequence: Arc<dyn IdSequence>,
    company_registry: Arc<dyn CompanyRegistry>,
    currency_conversion: CurrencyConversionService,
}

/// The caller behind a storefront session: the shopper owning cart & drafts, and their session view.
struct ShopperContext {
    shopper: Shopper,
    session: ShopperSession,
}

impl ShopperContext {
    fn customer(&self) -> Option<&CustomerView> {
        self.session.customer.as_ref()
    }
}

/// An order the caller opened, with who acts on it.
struct OpenedOrder {
    ctx: ShopperContext,
    order: OrderView,
}

impl OpenedOrder {
    /// The signed-in customer when the order is theirs; `None` for a guest order (even when opened signed in).
    fn owner(&self) -> Option<&CustomerView> {
        self.ctx
            .customer()
            .filter(|c| self.order.customer.customer_id.as_ref() == Some(&c.id))
    }
    fn uploader(&self) -> Uploader {
        uploader_of(self.ctx.customer())
    }
    fn uploaded_by(&self) -> UploadOwner {
        UploadOwner::shopper(self.ctx.shopper.clone())
    }
}

type R<A> = Result<A, StorefrontError>;

fn catalog_err(error: mp_catalog::CatalogError) -> StorefrontError {
    StorefrontError::CatalogFailure { error }
}
fn pricing_err(error: mp_pricing::PricingError) -> StorefrontError {
    StorefrontError::PricingFailure { error }
}
fn customer_err(error: CustomerError) -> StorefrontError {
    StorefrontError::CustomerFailure { error }
}
fn identity_err(error: IdentityError) -> StorefrontError {
    StorefrontError::IdentityFailure { error }
}
fn artwork_err(error: mp_artwork::ArtworkError) -> StorefrontError {
    StorefrontError::ArtworkFailure { error }
}
fn design_err(error: DesignError) -> StorefrontError {
    StorefrontError::DesignFailure { error }
}
fn order_err(error: OrderError) -> StorefrontError {
    StorefrontError::OrderFailure { error }
}

fn uploader_of(customer: Option<&CustomerView>) -> Uploader {
    if customer.is_some_and(CustomerView::is_active_b2b) {
        Uploader::B2b
    } else {
        Uploader::Standard
    }
}

/// Pricing runs on CZK for EUR shoppers (the EUR price is converted afterwards).
fn pricing_currency(currency: Currency) -> Currency {
    if currency == Currency::EUR {
        Currency::CZK
    } else {
        currency
    }
}

fn items_net(lines: &[CartLine]) -> Money {
    lines
        .iter()
        .fold(Money::ZERO, |acc, l| acc + l.line_net_total())
        .rounded()
}

fn aggregate_weights(lines: &[CartLine]) -> Option<Decimal> {
    let ws: Vec<Option<Decimal>> = lines.iter().map(CartLine::total_weight_grams).collect();
    if !ws.is_empty() && ws.iter().all(Option::is_some) {
        Some(ws.into_iter().flatten().fold(Decimal::ZERO, |a, b| a + b))
    } else {
        None
    }
}

fn compute_lines_tax(lines: &[CartLine], raw_net: Money, discounted_net: Money) -> Money {
    if !raw_net.is_positive() || !discounted_net.is_positive() {
        return Money::ZERO;
    }
    let mut distinct = Vec::new();
    for l in lines {
        if !distinct.contains(&l.price.tax_rate) {
            distinct.push(l.price.tax_rate);
        }
    }
    if distinct.len() == 1 {
        distinct[0].tax_on_net(discounted_net)
    } else {
        let ratio = decimal::div(discounted_net.value(), raw_net.value());
        lines
            .iter()
            .fold(Money::ZERO, |acc, l| {
                acc + l
                    .price
                    .tax_rate
                    .tax_on_net((l.line_net_total() * ratio).rounded())
            })
            .rounded()
    }
}

fn invoice_eligibility(customer: Option<&CustomerView>) -> (bool, Option<i32>) {
    match customer {
        Some(c) if c.status == CustomerStatus::Active => match &c.payment_terms {
            PaymentTerms::NetInvoice { due_days, .. } => (true, Some(*due_days)),
            PaymentTerms::PrepaidOnly {} => (false, None),
        },
        _ => (false, None),
    }
}

/// Preflight requirement for an artwork; order lines pass their ordered bleed, drafts fall back to 3 mm.
fn build_preflight_requirement(
    expected_trim_size: Dimension2D,
    expected_page_count: Option<i32>,
    ordered_bleed: Option<NonNegativeMm>,
) -> PreflightRequirement {
    let four_hundred = Decimal::from(400);
    let is_large_format = expected_trim_size.width.value() >= four_hundred
        || expected_trim_size.height.value() >= four_hundred;
    let mut req = PreflightRequirement::new(
        expected_trim_size,
        ordered_bleed.unwrap_or(NonNegativeMm::unchecked_int(3)),
    );
    req.min_resolution_dpi = if is_large_format { 150 } else { 300 };
    req.expected_page_count = expected_page_count;
    req
}

fn build_dual_price_quote(effective: PriceQuote, walk_in: Option<PriceQuote>) -> DualPriceQuote {
    match walk_in {
        Some(base) if base.net_total > effective.net_total => {
            let savings_net = (base.net_total - effective.net_total).rounded();
            let pct = if base.net_total.is_positive() {
                decimal::round_half_up(
                    decimal::div(savings_net.value(), base.net_total.value())
                        * Decimal::ONE_HUNDRED,
                    1,
                )
            } else {
                Decimal::ZERO
            };
            DualPriceQuote {
                effective_quote: effective,
                walk_in_base_quote: Some(base),
                savings_net: Some(savings_net),
                savings_percent: Some(pct),
            }
        }
        other => DualPriceQuote {
            effective_quote: effective,
            walk_in_base_quote: other,
            savings_net: None,
            savings_percent: None,
        },
    }
}

fn component_inputs(
    product: &ConfiguredProduct,
) -> (
    BTreeSet<MaterialId>,
    BTreeSet<mp_manufacturing::FinishingOperation>,
) {
    let material_ids = product
        .components
        .iter()
        .map(|c| c.material.id.clone())
        .collect();
    let finishing_ops = product
        .components
        .iter()
        .flat_map(|c| c.finishes.iter())
        .filter_map(|sf| tr::to_finishing_operation(sf.finish_type()))
        .collect();
    (material_ids, finishing_ops)
}

impl StorefrontFacadeLive {
    /// Scala `StorefrontFacadeLive.make(catalog, pricing, customers, identity, artwork, carts, checkoutOptions,
    /// orders, manufacturing, designs, production, idSequence, companyRegistry, currencyConversion)`. Pass
    /// `CurrencyConversionService::default()` for the Scala default (hard-coded 25.00 CZK/EUR).
    #[allow(clippy::too_many_arguments)]
    pub fn make(
        catalog: Arc<dyn CatalogService>,
        pricing: Arc<dyn PricingService>,
        customers: Arc<dyn CustomerService>,
        identity: Arc<dyn IdentityService>,
        artwork: Arc<dyn ArtworkService>,
        carts: Arc<dyn CartService>,
        checkout_options: Arc<dyn CheckoutOptionsService>,
        orders: Arc<dyn OrderService>,
        manufacturing: Arc<dyn ManufacturingService>,
        designs: Arc<dyn DesignService>,
        production: Arc<dyn DesignProductionService>,
        id_sequence: Arc<dyn IdSequence>,
        company_registry: Arc<dyn CompanyRegistry>,
        currency_conversion: CurrencyConversionService,
    ) -> Arc<dyn StorefrontFacade> {
        Arc::new(StorefrontFacadeLive {
            catalog,
            pricing,
            customers,
            identity,
            artwork,
            carts,
            checkout_options,
            orders,
            manufacturing,
            designs,
            production,
            id_sequence,
            company_registry,
            currency_conversion,
        })
    }

    // ── Ids ────────────────────────────────────────────────────────────────

    async fn next_quote_id(&self) -> QuoteId {
        QuoteId::unchecked(format!("q-{}", self.id_sequence.next().await))
    }
    async fn next_line_id(&self) -> OrderLineId {
        OrderLineId::unchecked(format!("line-{}", self.id_sequence.next().await))
    }
    async fn next_order_id(&self) -> OrderId {
        OrderId::unchecked(format!("ord-{}", self.id_sequence.next().await))
    }
    async fn next_order_number(&self) -> OrderNumber {
        let year = time::now().year();
        let n = self.id_sequence.next().await;
        OrderNumber::unchecked(format!("ORD-{year}-{n:04}"))
    }
    async fn next_artwork_id(&self) -> ArtworkId {
        ArtworkId::unchecked(format!("art-{}", self.id_sequence.next().await))
    }
    async fn next_design_id(&self) -> DesignId {
        DesignId::unchecked(format!("dsg-{}", self.id_sequence.next().await))
    }
    async fn next_design_snapshot_id(&self) -> DesignSnapshotId {
        DesignSnapshotId::unchecked(format!("dsnap-{}", self.id_sequence.next().await))
    }
    async fn next_production_output_id(&self) -> ProductionOutputId {
        ProductionOutputId::unchecked(format!("pout-{}", self.id_sequence.next().await))
    }

    // ── Sessions ───────────────────────────────────────────────────────────

    async fn valid_shopper_session(&self, token: &SessionToken) -> R<(AuthSession, Shopper)> {
        let session = self
            .identity
            .validate_session(token)
            .await
            .map_err(identity_err)?;
        let shopper = session
            .shopper()
            .ok_or(StorefrontError::NotAShopperSession {})?;
        Ok((session, shopper))
    }

    /// Just the shopper (no customer lookup): enough for cart and draft calls.
    async fn resolve_shopper(&self, token: &SessionToken) -> R<Shopper> {
        Ok(self.valid_shopper_session(token).await?.1)
    }

    async fn resolve(&self, token: &SessionToken) -> R<ShopperContext> {
        let (session, shopper) = self.valid_shopper_session(token).await?;
        let customer = self.load_customer(&session).await?;
        Ok(ShopperContext {
            shopper,
            session: ShopperSession { session, customer },
        })
    }

    async fn require_customer(&self, token: &SessionToken) -> R<CustomerView> {
        self.resolve(token)
            .await?
            .session
            .customer
            .ok_or(StorefrontError::NotACustomerSession {})
    }

    /// Pricing works without a session (walk-in prices); a session only personalises them.
    async fn resolve_optional_customer(
        &self,
        token: Option<&SessionToken>,
    ) -> R<Option<CustomerView>> {
        match token {
            None => Ok(None),
            Some(t) => Ok(self.resolve(t).await?.session.customer),
        }
    }

    async fn load_customer(&self, session: &AuthSession) -> R<Option<CustomerView>> {
        match session.customer_id() {
            None => Ok(None),
            Some(cid) => self
                .customers
                .get_by_id(cid)
                .await
                .map(Some)
                .map_err(customer_err),
        }
    }

    /// Replaces the caller's session by the one the sign-in issued (Scala `upgradeSession`). Only customers can
    /// sign in here: a staff session is revoked straight away and the caller keeps their session. A guest's cart,
    /// drafts and designs move to the customer; the previous session is revoked last, so a failed sign-in leaves the
    /// caller's session untouched. An expired previous session is not an error: there is nothing to carry over.
    async fn upgrade_session<F>(&self, previous: &SessionToken, sign_in: F) -> R<SignedIn>
    where
        F: std::future::Future<Output = Result<AuthSession, IdentityError>> + Send,
    {
        let before = self.identity.validate_session(previous).await.ok();
        let session = sign_in.await.map_err(identity_err)?;
        let to = match session.shopper() {
            Some(customer @ Shopper::Customer { .. }) => customer,
            _ => {
                self.identity.logout(&session.token).await;
                return Err(StorefrontError::NotAShopperSession {});
            }
        };
        let customer = self.load_customer(&session).await?;
        let dropped = match before.and_then(|s| s.shopper()) {
            Some(from @ Shopper::Guest { .. }) => {
                self.artwork.transfer_drafts(&from, &to).await;
                self.designs.transfer_designs(&from, &to).await;
                self.carts.transfer_cart(&from, &to).await
            }
            _ => Vec::new(),
        };
        self.identity.logout(previous).await;
        Ok(SignedIn {
            session: ShopperSession { session, customer },
            dropped_cart_lines: dropped,
        })
    }

    // ── Pricing ────────────────────────────────────────────────────────────

    /// Configures and prices `cmd` for `customer` (B2B agreement prices) or a walk-in guest.
    async fn quote_for(
        &self,
        customer: Option<&CustomerView>,
        cmd: &ConfigureProductCmd,
        currency: Currency,
        speed: ManufacturingSpeed,
        promo_code: Option<&str>,
        lang: Language,
    ) -> R<ProductBuilderQuoteResult> {
        let pricing_currency = pricing_currency(currency);
        let catalog = self.catalog.get_catalog().await;
        let cfg_res = self.catalog.configure(cmd).await.map_err(catalog_err)?;
        let subject = tr::to_pricing_subject(&cfg_res.product, speed);
        let effective_qid = self.next_quote_id().await;
        let effective_q = self
            .pricing
            .quote(&PriceQuoteCmd {
                quote_id: effective_qid,
                subject: subject.clone(),
                currency: pricing_currency,
                customer_id: customer.map(|c| c.id.clone()),
                customer_tier: customer.map(|c| c.tier),
                customer_segment: customer.map(|c| c.segment),
                promo_code: promo_code.map(str::to_string),
            })
            .await
            .map_err(pricing_err)?;
        let walk_in = match customer {
            None => None,
            Some(_) => {
                let base_qid = self.next_quote_id().await;
                let mut base_cmd = PriceQuoteCmd::new(base_qid, subject, pricing_currency);
                base_cmd.promo_code = promo_code.map(str::to_string);
                Some(self.pricing.quote(&base_cmd).await.map_err(pricing_err)?)
            }
        };
        let localized = ChargeFormatter::format_quote(&effective_q, &catalog, lang);
        let dual = build_dual_price_quote(effective_q, walk_in);
        let speed_options = self
            .evaluate_speed_options(&cfg_res.product, pricing_currency)
            .await?;
        let raw = ProductBuilderQuoteResult {
            configuration: cfg_res,
            pricing: dual,
            speed_options,
            localized_breakdown: localized,
        };
        self.currency_conversion
            .convert_quote_result(raw, currency)
            .await
    }

    async fn evaluate_speed_options(
        &self,
        product: &ConfiguredProduct,
        currency: Currency,
    ) -> R<Vec<SpeedTierOption>> {
        let (material_ids, finishing_ops) = component_inputs(product);
        let multipliers = self
            .pricing
            .speed_multipliers(currency)
            .await
            .map_err(pricing_err)?;
        let mut out = Vec::with_capacity(multipliers.len());
        for m in multipliers {
            let avail = self
                .manufacturing
                .check_speed_availability(
                    &product.category_id,
                    m.speed,
                    product.specs.quantity,
                    product.components.len() as i32,
                    &material_ids,
                    &finishing_ops,
                )
                .await;
            let (available, unavailable_reason) = match avail {
                Ok(()) => (true, None),
                Err(e) => (false, Some(e.reason)),
            };
            out.push(SpeedTierOption {
                speed: m.speed,
                available,
                unavailable_reason,
                base_multiplier: m.base_multiplier,
                effective_multiplier: m.effective_multiplier,
                surcharge_percent: m.surcharge_percent,
            });
        }
        Ok(out)
    }

    /// One price-matrix row: `None` when the quantity does not configure.
    #[allow(clippy::too_many_arguments)]
    async fn price_matrix_row(
        &self,
        cmd: &ConfigureProductCmd,
        qty: Quantity,
        row_idx: usize,
        matrix_seq: i64,
        pricing_currency: Currency,
        customer: Option<&CustomerView>,
        promo_code: Option<&str>,
    ) -> R<Option<(PriceMatrixRow, Decimal)>> {
        let mut qty_cmd = cmd.clone();
        qty_cmd.specs.quantity = qty;
        let Ok(cfg_res) = self.catalog.configure(&qty_cmd).await else {
            return Ok(None);
        };
        let prod = &cfg_res.product;
        let (material_ids, finishing_ops) = component_inputs(prod);
        let q_div = Decimal::from(qty.value().max(1));
        let mut results: Vec<(PriceMatrixCell, Decimal, Decimal)> = Vec::new();
        for (speed_idx, speed) in PRICE_MATRIX_SPEEDS.iter().copied().enumerate() {
            let subject = tr::to_pricing_subject(prod, speed);
            let avail = self
                .manufacturing
                .check_speed_availability(
                    &prod.category_id,
                    speed,
                    prod.specs.quantity,
                    prod.components.len() as i32,
                    &material_ids,
                    &finishing_ops,
                )
                .await;
            let quote = self
                .pricing
                .quote(&PriceQuoteCmd {
                    quote_id: QuoteId::unchecked(format!("q-{matrix_seq}-{row_idx}.{speed_idx}")),
                    subject,
                    currency: pricing_currency,
                    customer_id: customer.map(|c| c.id.clone()),
                    customer_tier: customer.map(|c| c.tier),
                    customer_segment: customer.map(|c| c.segment),
                    promo_code: promo_code.map(str::to_string),
                })
                .await
                .map_err(pricing_err)?;
            let (available, unavailable_reason) = match avail {
                Ok(()) => (true, None),
                Err(e) => (false, Some(e.reason)),
            };
            let exact_unit = decimal::div(quote.net_total.value(), q_div);
            results.push((
                PriceMatrixCell {
                    speed,
                    available,
                    unavailable_reason,
                    net_total: quote.net_total,
                    gross_total: quote.gross_total,
                    unit_net: Money::new(exact_unit).rounded(),
                    unit_gross: Money::new(decimal::div(quote.gross_total.value(), q_div))
                        .rounded(),
                },
                quote.volume_multiplier,
                exact_unit,
            ));
        }
        let std_entry = results
            .iter()
            .find(|r| r.0.speed == ManufacturingSpeed::Standard)
            .or(results.first());
        let vol_mult = std_entry.map(|r| r.1).unwrap_or(Decimal::ONE);
        let exact_unit_net = std_entry.map(|r| r.2).unwrap_or(Decimal::ZERO);
        let cells = results.into_iter().map(|r| r.0).collect();
        Ok(Some((
            PriceMatrixRow {
                quantity: qty,
                cells,
                volume_multiplier: vol_mult,
                savings_vs_smallest_percent: None,
            },
            exact_unit_net,
        )))
    }

    // ── Cart helpers ───────────────────────────────────────────────────────

    async fn cart_line(&self, shopper: &Shopper, line_id: &OrderLineId) -> R<CartLine> {
        self.carts
            .get_cart(shopper)
            .await
            .and_then(|c| c.lines.into_iter().find(|l| &l.line_id == line_id))
            .ok_or_else(|| {
                order_err(OrderError::CartLineNotFound {
                    line_id: line_id.clone(),
                })
            })
    }

    /// The snapshot keeps the effective bleed; request it only when it differs from the product's default.
    async fn without_default_bleed(
        &self,
        cmd: ConfigureProductCmd,
        bleed: NonNegativeMm,
    ) -> ConfigureProductCmd {
        let mut auto = cmd.clone();
        auto.specs.bleed = None;
        match self.catalog.configure(&auto).await {
            Ok(res) if tr::default_bleed(&res.product) == bleed => auto,
            _ => cmd,
        }
    }

    /// The artworks for cart line `line_id`: each one already backing *another* line of the shopper's cart is
    /// replaced by a copy, because an artwork belongs to exactly one line.
    async fn artworks_of_own(
        &self,
        shopper: &Shopper,
        line_id: &OrderLineId,
        artwork_ids: &BTreeMap<ComponentKey, ArtworkId>,
    ) -> R<BTreeMap<ComponentKey, ArtworkId>> {
        let cart = self.carts.get_cart(shopper).await;
        let taken: BTreeSet<ArtworkId> = cart
            .iter()
            .flat_map(|c| c.lines.iter())
            .filter(|l| &l.line_id != line_id)
            .flat_map(|l| l.artwork_ids.values().cloned())
            .collect();
        let mut out = BTreeMap::new();
        for (key, art_id) in artwork_ids {
            if !taken.contains(art_id) {
                out.insert(key.clone(), art_id.clone());
            } else {
                let copy_id = self.next_artwork_id().await;
                let v = self
                    .artwork
                    .copy_draft(art_id, &copy_id)
                    .await
                    .map_err(artwork_err)?;
                out.insert(key.clone(), v.id);
            }
        }
        Ok(out)
    }

    /// Fails with `DraftArtworkNotOwned` unless every artwork exists and satisfies `allowed`.
    async fn verify_drafts(
        &self,
        artwork_ids: impl IntoIterator<Item = ArtworkId>,
        allowed: impl Fn(&ArtworkSubmissionView) -> bool,
    ) -> R<()> {
        for art_id in artwork_ids {
            let view = self.artwork.get_by_id(&art_id).await.ok();
            if !view.as_ref().is_some_and(&allowed) {
                return Err(StorefrontError::DraftArtworkNotOwned { artwork_id: art_id });
            }
        }
        Ok(())
    }

    /// Every artwork must be a draft of `shopper` uploaded for the component it is attached to.
    async fn verify_draft_ownership(
        &self,
        shopper: &Shopper,
        artwork_ids: &BTreeMap<ComponentKey, ArtworkId>,
    ) -> R<()> {
        let draft = ArtworkOwner::draft(shopper.clone());
        for (key, art_id) in artwork_ids {
            self.verify_drafts([art_id.clone()], |v| {
                &v.component_key == key && v.owner == draft
            })
            .await?;
        }
        Ok(())
    }

    // ── Checkout helpers ───────────────────────────────────────────────────

    /// Cart lines carry the price snapshot taken at add-to-cart time; a quick item is always re-priced here.
    async fn load_checkout_lines(
        &self,
        source: &CheckoutSource,
        ctx: &ShopperContext,
        draw_line_id: bool,
    ) -> R<(Vec<CartLine>, Option<AppliedPromoSnapshot>)> {
        match source {
            CheckoutSource::FromCart {} => {
                let cart = self.carts.get_cart(&ctx.shopper).await;
                Ok(match cart {
                    Some(c) => (c.lines, c.applied_promo),
                    None => (Vec::new(), None),
                })
            }
            CheckoutSource::QuickSingleLine { item } => {
                let quoted = self
                    .quote_for(
                        ctx.customer(),
                        &item.cmd,
                        item.currency,
                        item.speed,
                        None,
                        Language::En,
                    )
                    .await?;
                let line_id = if draw_line_id {
                    self.next_line_id().await
                } else {
                    OrderLineId::unchecked(QUICK_PREVIEW_LINE_ID)
                };
                let line = tr::to_cart_line(
                    line_id,
                    &quoted.configuration.product,
                    item.speed,
                    &quoted.pricing.effective_quote,
                    item.copies,
                    item.artwork_ids.clone(),
                    item.production_note.as_deref(),
                );
                Ok((vec![line], None))
            }
        }
    }

    async fn resolve_effective_promo(
        &self,
        promo_code_override: Option<&str>,
        existing: Option<&AppliedPromoSnapshot>,
        lines: &[CartLine],
        currency: Currency,
        customer: Option<&CustomerView>,
    ) -> R<Option<AppliedPromoSnapshot>> {
        let raw = promo_code_override
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .or_else(|| existing.map(|p| p.code.value().to_string()));
        match raw {
            Some(code) if !lines.is_empty() => {
                let eval = self
                    .evaluate_cart_promo(&code, lines, currency, customer)
                    .await?;
                Ok(Some(AppliedPromoSnapshot {
                    code_id: eval.code_id,
                    code: eval.code,
                    discount_net: eval.discount_net,
                    free_delivery: eval.free_delivery,
                }))
            }
            _ => Ok(None),
        }
    }

    async fn evaluate_cart_promo(
        &self,
        code: &str,
        lines: &[CartLine],
        currency: Currency,
        customer: Option<&CustomerView>,
    ) -> R<PromoEvaluation> {
        let cat_ids: IndexSet<CategoryId> = lines
            .iter()
            .map(|l| l.product.category_id.clone())
            .collect();
        self.pricing
            .evaluate_promo_code(&EvaluatePromoCmd {
                code: code.to_string(),
                order_net_total: items_net(lines),
                category_ids: cat_ids,
                currency,
                customer_id: customer.map(|c| c.id.clone()),
                customer_segment: customer.map(|c| c.segment),
            })
            .await
            .map_err(pricing_err)
    }

    /// The company identifiers typed at checkout, normalised; for a Czech billing address a given IČO / DIČ must be
    /// valid (the same rules as customer accounts).
    fn normalize_company_ids(
        snapshot: OrderCustomerSnapshot,
        billing: &Address,
    ) -> R<OrderCustomerSnapshot> {
        let czech = CzechBusinessIds::is_czech(billing.country_code.value());
        let check = |raw: &Option<NonEmptyString>,
                     validate: &dyn Fn(&str) -> Result<String, String>|
         -> Result<Option<NonEmptyString>, String> {
            match raw {
                None => Ok(None),
                Some(v) => {
                    let compact = CzechBusinessIds::compact(v.value());
                    let normalized = if czech { validate(&compact)? } else { compact };
                    Ok(Some(NonEmptyString::unchecked(normalized)))
                }
            }
        };
        let normalized = check(&snapshot.company_reg_no, &|s| {
            Ico::new(s).map(|i| i.value().to_string())
        })
        .and_then(|reg_no| {
            check(&snapshot.vat_id, &CzechBusinessIds::validate_dic).map(|vat| (reg_no, vat))
        });
        match normalized {
            Ok((company_reg_no, vat_id)) => Ok(OrderCustomerSnapshot {
                company_reg_no,
                vat_id,
                ..snapshot
            }),
            Err(detail) => Err(customer_err(CustomerError::InvalidCompanyIdentifier {
                detail,
            })),
        }
    }

    // ── Orders ─────────────────────────────────────────────────────────────

    /// Opens the order `access` names: one of the signed-in customer's own orders, or the guest order of a link.
    async fn open_order(&self, token: &SessionToken, access: &OrderAccess) -> R<OpenedOrder> {
        let ctx = self.resolve(token).await?;
        let order = match access {
            OrderAccess::Mine(order_id) => {
                let customer = ctx
                    .customer()
                    .ok_or(StorefrontError::NotACustomerSession {})?;
                self.load_owned_order(&customer.id, order_id).await?
            }
            OrderAccess::Link(key) => self
                .orders
                .get_order_by_access_key(key)
                .await
                .map_err(order_err)?,
        };
        Ok(OpenedOrder { ctx, order })
    }

    async fn load_owned_order(&self, customer_id: &CustomerId, order_id: &OrderId) -> R<OrderView> {
        let order = self.orders.get_order(order_id).await.map_err(order_err)?;
        if order.customer.customer_id.as_ref() != Some(customer_id) {
            return Err(StorefrontError::OrderNotOwned {
                order_id: order_id.clone(),
            });
        }
        Ok(order)
    }

    /// A new revision of one of `opened`'s artworks: before acceptance, or later when prepress asked for a new file.
    async fn revise_order_artwork(
        &self,
        opened: &OpenedOrder,
        artwork_id: &ArtworkId,
        payload: ArtworkUploadPayload,
    ) -> R<ArtworkSubmissionView> {
        let order = &opened.order;
        let existing = self
            .artwork
            .get_by_id(artwork_id)
            .await
            .map_err(artwork_err)?;
        let line_idx = match &existing.owner {
            ArtworkOwner::OrderLineRef {
                order_id,
                line_index,
            } if order_id == &order.id => *line_index,
            _ => {
                return Err(StorefrontError::OrderNotOwned {
                    order_id: order.id.clone(),
                });
            }
        };
        let needs_revision = matches!(
            existing.status,
            ArtworkStatus::ChangesRequested { .. } | ArtworkStatus::PreflightFailed {}
        );
        let can_upload = order.status.allows_customer_artwork_upload()
            || (!order.status.is_terminal() && needs_revision);
        if !can_upload {
            return Err(StorefrontError::OrderAlreadyAcceptedForArtwork {
                order_id: order.id.clone(),
                status: order.status.clone(),
            });
        }
        let line = usize::try_from(line_idx)
            .ok()
            .and_then(|i| order.lines.get(i));
        let latest_specs = &existing.latest_revision.extracted_specs;
        let exp_trim = line
            .map(|l| l.product.component(&existing.component_key).finished_size)
            .unwrap_or(latest_specs.trim_size);
        let trim_size = payload.trim_size_override.unwrap_or(exp_trim);
        let page_cnt = payload.page_count.unwrap_or(latest_specs.page_count);
        let req = build_preflight_requirement(
            exp_trim,
            Some(latest_specs.page_count),
            line.map(|l| l.product.bleed()),
        );
        self.artwork
            .upload_revision(UploadRevisionCmd {
                artwork_id: artwork_id.clone(),
                file: payload.file.clone(),
                extracted_specs: payload.extracted_specs(trim_size, page_cnt),
                requirement: Some(req),
                uploader: opened.uploader(),
                uploaded_by: opened.uploaded_by(),
            })
            .await
            .map_err(artwork_err)
    }

    /// Fails before placing the order when an attached Design Studio artwork's design still has photos only on
    /// the customer's device.
    async fn check_design_assets_uploaded(
        &self,
        art: &ArtworkSubmissionView,
        shopper: &Shopper,
    ) -> R<()> {
        if let ArtworkSource::DesignStudio { design_id, .. } = &art.source {
            let proj = self
                .designs
                .get(design_id, shopper)
                .await
                .map_err(design_err)?;
            let pending = proj.document.prune_assets().pending_uploads();
            if !pending.is_empty() {
                return Err(design_err(DesignError::PendingAssetUploads {
                    design_id: design_id.clone(),
                    asset_ids: pending.into_iter().map(|a| a.id).collect(),
                }));
            }
        }
        Ok(())
    }

    /// Moves an attached draft to its order line; freezes a Design Studio snapshot and queues its default
    /// manufacturing PDF (checkout never blocks on rendering).
    async fn attach_to_order(
        &self,
        ctx: &ShopperContext,
        order_id: &OrderId,
        line: &CartLine,
        line_idx: i32,
        comp_key: &ComponentKey,
        art: &ArtworkSubmissionView,
    ) -> R<()> {
        self.artwork
            .reassign_owner(
                &art.id,
                ArtworkOwner::order_line(order_id.clone(), line_idx),
            )
            .await
            .map_err(artwork_err)?;
        if let ArtworkSource::DesignStudio { design_id, .. } = &art.source {
            let snap_id = self.next_design_snapshot_id().await;
            let snap = self
                .designs
                .create_snapshot(CreateSnapshotCmd {
                    snapshot_id: snap_id,
                    design_id: design_id.clone(),
                    requester: ctx.shopper.clone(),
                    order_id: order_id.clone(),
                    line_index: line_idx,
                    component_key: comp_key.clone(),
                    artwork_id: art.id.clone(),
                })
                .await
                .map_err(design_err)?;
            self.artwork
                .attach_design_snapshot(&art.id, &snap.id)
                .await
                .map_err(artwork_err)?;
            let out_id = self.next_production_output_id().await;
            let profile = ProductionProfiles::recommend_for(&snap.document);
            let white = side_ink_snapshot::SpecialInk::White;
            let has_white = line
                .product
                .component(comp_key)
                .ink
                .as_ref()
                .is_some_and(|i| {
                    i.front.special_inks.contains(&white) || i.back.special_inks.contains(&white)
                });
            let enqueued = self
                .production
                .enqueue(GenerateProductionPdfCmd {
                    output_id: out_id,
                    snapshot_id: snap.id.clone(),
                    profile_id: profile.id,
                    requested_by: None,
                    include_white_underprint: has_white,
                })
                .await;
            if let Err(e) = enqueued {
                tracing::warn!(
                    "Enqueueing manufacturing PDF for snapshot '{}' failed: {}",
                    snap.id.value(),
                    e.message()
                );
            }
        }
        Ok(())
    }
}

#[async_trait]
impl StorefrontFacade for StorefrontFacadeLive {
    async fn get_catalog(&self) -> Arc<ProductCatalog> {
        self.catalog.get_catalog().await
    }

    async fn list_showcase_listings(&self) -> Vec<ShowcaseListing> {
        let cat = self.catalog.get_catalog().await;
        let mut listings: Vec<ShowcaseListing> = cat
            .showcases
            .values()
            .filter(|sc| {
                sc.enabled
                    && cat
                        .categories
                        .get(&sc.category_id)
                        .is_some_and(|c| c.enabled)
            })
            .cloned()
            .collect();
        listings.sort_by_key(|sc| sc.sort_order);
        listings
    }

    async fn get_exchange_rate(&self, from: Currency, to: Currency) -> R<ExchangeRateQuote> {
        self.currency_conversion.get_exchange_rate(from, to).await
    }

    async fn compatible_finishes(
        &self,
        category_id: &CategoryId,
        component_key: &ComponentKey,
        material_id: &MaterialId,
        printing_method_id: Option<&PrintingMethodId>,
        already_selected_finish_ids: &IndexSet<FinishId>,
    ) -> R<Vec<Finish>> {
        self.catalog
            .compatible_finishes(
                category_id,
                component_key,
                material_id,
                printing_method_id,
                already_selected_finish_ids,
            )
            .await
            .map_err(catalog_err)
    }

    async fn finish_parameter_limits(
        &self,
        category_id: &CategoryId,
        component_key: &ComponentKey,
        material_id: &MaterialId,
        printing_method_id: Option<&PrintingMethodId>,
    ) -> R<IndexMap<FinishType, Decimal>> {
        self.catalog
            .finish_parameter_limits(category_id, component_key, material_id, printing_method_id)
            .await
            .map_err(catalog_err)
    }

    async fn configure_and_quote(
        &self,
        cmd: &ConfigureProductCmd,
        currency: Currency,
        speed: ManufacturingSpeed,
        session_token: Option<&SessionToken>,
        promo_code: Option<&str>,
        lang: Language,
    ) -> R<ProductBuilderQuoteResult> {
        let customer = self.resolve_optional_customer(session_token).await?;
        self.quote_for(customer.as_ref(), cmd, currency, speed, promo_code, lang)
            .await
    }

    async fn price_preset(
        &self,
        category_id: &CategoryId,
        preset_id: &PresetId,
        currency: Currency,
        speed: ManufacturingSpeed,
        specs_override: Option<ProductSpecs>,
        session_token: Option<&SessionToken>,
        lang: Language,
    ) -> R<ProductBuilderQuoteResult> {
        let catalog = self.catalog.get_catalog().await;
        let cat = catalog.categories.get(category_id).ok_or_else(|| {
            catalog_err(mp_catalog::CatalogError::CategoryNotFound {
                category_id: category_id.clone(),
            })
        })?;
        let preset = cat
            .presets
            .iter()
            .find(|p| &p.id == preset_id)
            .ok_or_else(|| StorefrontError::PresetNotFound {
                category_id: category_id.clone(),
                preset_id: preset_id.clone(),
            })?;
        let seq = self.id_sequence.next().await;
        let cmd = tr::preset_to_configure_cmd(
            ConfigurationId::unchecked(format!("cfg-{preset_id}-{seq}")),
            category_id.clone(),
            preset,
            specs_override,
        );
        self.configure_and_quote(&cmd, currency, speed, session_token, None, lang)
            .await
    }

    async fn quote_price_matrix(
        &self,
        cmd: &ConfigureProductCmd,
        quantities: &[Quantity],
        currency: Currency,
        session_token: Option<&SessionToken>,
        promo_code: Option<&str>,
    ) -> R<PriceMatrix> {
        let pricing_currency = pricing_currency(currency);
        let raw: Vec<Quantity> = if quantities.is_empty() {
            PriceMatrixTiers::for_anchor(cmd.specs.quantity.value())
        } else {
            quantities.to_vec()
        };
        let mut sorted: Vec<Quantity> = Vec::new();
        for q in raw {
            if !sorted.iter().any(|s| s.value() == q.value()) {
                sorted.push(q);
            }
        }
        sorted.sort_by_key(|q| q.value());
        sorted.truncate(12);

        let customer = self.resolve_optional_customer(session_token).await?;
        // One id draw per matrix: the cell quotes are throw-away previews, each tagged `q-<n>-<row>.<speed>`.
        let matrix_seq = self.id_sequence.next().await;
        let rows = join_all(sorted.iter().enumerate().map(|(row_idx, qty)| {
            self.price_matrix_row(
                cmd,
                *qty,
                row_idx,
                matrix_seq,
                pricing_currency,
                customer.as_ref(),
                promo_code,
            )
        }))
        .await;
        let mut valid = Vec::new();
        for r in rows {
            if let Some(row) = r? {
                valid.push(row);
            }
        }
        let baseline_unit = valid.first().map(|r| r.1).unwrap_or(Decimal::ZERO);
        let rows_with_sav = valid
            .into_iter()
            .enumerate()
            .map(|(idx, (mut row, exact_unit))| {
                row.savings_vs_smallest_percent =
                    if idx > 0 && baseline_unit > Decimal::ZERO && exact_unit < baseline_unit {
                        let pct = decimal::round_half_up(
                            decimal::div(baseline_unit - exact_unit, baseline_unit)
                                * Decimal::ONE_HUNDRED,
                            0,
                        );
                        (pct > Decimal::ZERO).then_some(pct)
                    } else {
                        None
                    };
                row
            })
            .collect();
        let raw_matrix = PriceMatrix {
            currency: pricing_currency,
            speeds: PRICE_MATRIX_SPEEDS.to_vec(),
            rows: rows_with_sav,
        };
        self.currency_conversion
            .convert_price_matrix(raw_matrix, currency)
            .await
    }

    // ── Auth ───────────────────────────────────────────────────────────────

    async fn start_session(&self) -> ShopperSession {
        ShopperSession {
            session: self.identity.start_guest_session().await,
            customer: None,
        }
    }

    async fn current_session(&self, session_token: &SessionToken) -> R<ShopperSession> {
        Ok(self.resolve(session_token).await?.session)
    }

    async fn login_with_password(
        &self,
        session_token: &SessionToken,
        email: &EmailAddress,
        raw_password: &NonEmptyString,
    ) -> R<SignedIn> {
        self.upgrade_session(
            session_token,
            self.identity.login_with_password(email, raw_password),
        )
        .await
    }

    async fn request_customer_otp(
        &self,
        identifier: LoginIdentifier,
        language: Language,
    ) -> R<OtpChallengeView> {
        self.identity
            .request_customer_otp(identifier, language)
            .await
            .map_err(identity_err)
    }

    async fn verify_otp(
        &self,
        session_token: &SessionToken,
        challenge_id: &OtpChallengeId,
        code: &OtpCode,
    ) -> R<SignedIn> {
        self.upgrade_session(session_token, self.identity.verify_otp(challenge_id, code))
            .await
    }

    async fn logout(&self, session_token: &SessionToken) -> ShopperSession {
        self.identity.logout(session_token).await;
        self.start_session().await
    }

    async fn lookup_company(
        &self,
        session_token: &SessionToken,
        query: &str,
    ) -> R<RegisteredCompany> {
        self.valid_shopper_session(session_token).await?;
        company_registry::lookup_query(self.company_registry.as_ref(), query)
            .await
            .map_err(|error| StorefrontError::CompanyLookupFailure { error })
    }

    // ── Cart ───────────────────────────────────────────────────────────────

    async fn get_cart(&self, session_token: &SessionToken) -> R<Option<CartView>> {
        let shopper = self.resolve_shopper(session_token).await?;
        Ok(self.carts.get_cart(&shopper).await)
    }

    async fn add_configured_product_to_cart(
        &self,
        session_token: &SessionToken,
        cmd: &ConfigureProductCmd,
        currency: Currency,
        speed: ManufacturingSpeed,
        copies: Quantity,
        artwork_ids: &BTreeMap<ComponentKey, ArtworkId>,
        production_note: Option<&str>,
    ) -> R<CartView> {
        let ctx = self.resolve(session_token).await?;
        self.verify_draft_ownership(&ctx.shopper, artwork_ids)
            .await?;
        let quoted = self
            .quote_for(ctx.customer(), cmd, currency, speed, None, Language::En)
            .await?;
        let line_id = self.next_line_id().await;
        let owned = self
            .artworks_of_own(&ctx.shopper, &line_id, artwork_ids)
            .await?;
        let line = tr::to_cart_line(
            line_id,
            &quoted.configuration.product,
            speed,
            &quoted.pricing.effective_quote,
            copies,
            owned,
            production_note,
        );
        self.carts
            .add_line(&ctx.shopper, line)
            .await
            .map_err(order_err)
    }

    async fn get_cart_line_configuration(
        &self,
        session_token: &SessionToken,
        line_id: &OrderLineId,
    ) -> R<CartLineConfiguration> {
        let shopper = self.resolve_shopper(session_token).await?;
        let line = self.cart_line(&shopper, line_id).await?;
        let config_id =
            ConfigurationId::unchecked(format!("cfg-line-{}", self.id_sequence.next().await));
        let explicit = tr::to_configure_cmd(
            config_id,
            &line.product,
            line.run_quantity,
            line.version_count,
        );
        let cmd = self
            .without_default_bleed(explicit, line.product.bleed())
            .await;
        let mut artworks = BTreeMap::new();
        for (key, art_id) in &line.artwork_ids {
            if let Ok(view) = self.artwork.get_by_id(art_id).await {
                artworks.insert(key.clone(), view);
            }
        }
        Ok(CartLineConfiguration {
            line_id: line_id.clone(),
            cmd,
            speed: line.speed,
            copies: line.copies,
            artworks,
            production_note: line.production_note,
        })
    }

    async fn update_cart_line_configuration(
        &self,
        session_token: &SessionToken,
        line_id: &OrderLineId,
        cmd: &ConfigureProductCmd,
        currency: Currency,
        speed: ManufacturingSpeed,
        artwork_ids: &BTreeMap<ComponentKey, ArtworkId>,
        production_note: Option<&str>,
    ) -> R<CartView> {
        let ctx = self.resolve(session_token).await?;
        let existing = self.cart_line(&ctx.shopper, line_id).await?;
        self.verify_draft_ownership(&ctx.shopper, artwork_ids)
            .await?;
        let quoted = self
            .quote_for(ctx.customer(), cmd, currency, speed, None, Language::En)
            .await?;
        let owned = self
            .artworks_of_own(&ctx.shopper, line_id, artwork_ids)
            .await?;
        let kept: BTreeSet<&ArtworkId> = owned.values().collect();
        let released: Vec<ArtworkId> = existing
            .artwork_ids
            .values()
            .filter(|a| !kept.contains(a))
            .cloned()
            .collect::<BTreeSet<_>>()
            .into_iter()
            .collect();
        let line = tr::to_cart_line(
            line_id.clone(),
            &quoted.configuration.product,
            speed,
            &quoted.pricing.effective_quote,
            existing.copies,
            owned,
            production_note,
        );
        let cart = self
            .carts
            .replace_line(&ctx.shopper, line)
            .await
            .map_err(order_err)?;
        // Artworks the edit replaced or removed are referenced by nothing any more.
        for art_id in released {
            let _ = self.artwork.delete_draft(&art_id).await;
        }
        Ok(cart)
    }

    async fn update_cart_line_copies(
        &self,
        session_token: &SessionToken,
        line_id: &OrderLineId,
        copies: Quantity,
    ) -> R<CartView> {
        let shopper = self.resolve_shopper(session_token).await?;
        self.carts
            .update_line_copies(&shopper, line_id, copies)
            .await
            .map_err(order_err)
    }

    async fn remove_cart_line(
        &self,
        session_token: &SessionToken,
        line_id: &OrderLineId,
    ) -> R<Option<CartView>> {
        let shopper = self.resolve_shopper(session_token).await?;
        self.carts
            .remove_line(&shopper, line_id)
            .await
            .map_err(order_err)
    }

    async fn clear_cart(&self, session_token: &SessionToken) -> R<()> {
        let shopper = self.resolve_shopper(session_token).await?;
        self.carts.clear_cart(&shopper).await;
        Ok(())
    }

    async fn apply_cart_promo(
        &self,
        session_token: &SessionToken,
        promo_code: &str,
    ) -> R<CartView> {
        let ctx = self.resolve(session_token).await?;
        let cart = self
            .carts
            .get_cart(&ctx.shopper)
            .await
            .ok_or_else(|| order_err(OrderError::EmptyCart {}))?;
        let eval = self
            .evaluate_cart_promo(promo_code, &cart.lines, cart.currency, ctx.customer())
            .await?;
        let snap = AppliedPromoSnapshot {
            code_id: eval.code_id,
            code: eval.code,
            discount_net: eval.discount_net,
            free_delivery: eval.free_delivery,
        };
        self.carts
            .apply_promo(&ctx.shopper, snap)
            .await
            .map_err(order_err)
    }

    async fn remove_cart_promo(&self, session_token: &SessionToken) -> R<Option<CartView>> {
        let shopper = self.resolve_shopper(session_token).await?;
        Ok(self.carts.remove_promo(&shopper).await)
    }

    // ── Checkout & Order History ───────────────────────────────────────────

    async fn get_checkout_options(
        &self,
        session_token: &SessionToken,
        source: &CheckoutSource,
        currency: Currency,
        promo_code: Option<&str>,
    ) -> R<CheckoutOptionsView> {
        let ctx = self.resolve(session_token).await?;
        let customer = ctx.customer();
        let (lines, existing_promo) = self.load_checkout_lines(source, &ctx, false).await?;
        let effective_promo = self
            .resolve_effective_promo(
                promo_code,
                existing_promo.as_ref(),
                &lines,
                currency,
                customer,
            )
            .await?;
        let items_net = items_net(&lines);
        let total_weight = aggregate_weights(&lines);
        let free_delivery = effective_promo.as_ref().is_some_and(|p| p.free_delivery);
        let delivery_options = self
            .checkout_options
            .available_delivery_options(currency, items_net, total_weight, free_delivery)
            .await;
        let (invoice_approved, invoice_due) = invoice_eligibility(customer);
        let payment_options = self
            .checkout_options
            .available_payment_options(invoice_approved, false)
            .await;
        let ordered_shippings = match customer {
            None => Vec::new(),
            Some(c) => match c.default_shipping_index {
                Some(idx) if idx >= 0 && (idx as usize) < c.shipping_addresses.len() => {
                    let idx = idx as usize;
                    let mut out = vec![c.shipping_addresses[idx].clone()];
                    out.extend(
                        c.shipping_addresses
                            .iter()
                            .enumerate()
                            .filter(|(i, _)| *i != idx)
                            .map(|(_, a)| a.clone()),
                    );
                    out
                }
                _ => c.shipping_addresses.clone(),
            },
        };
        let prefill = CheckoutPrefill {
            customer: customer.cloned(),
            billing_address: customer.map(|c| c.billing_address.clone()),
            shipping_addresses: ordered_shippings,
            invoice_approved,
            invoice_due_days: invoice_due,
        };
        Ok(CheckoutOptionsView {
            prefill,
            delivery_options,
            payment_options,
        })
    }

    async fn preview_checkout(
        &self,
        session_token: &SessionToken,
        source: &CheckoutSource,
        currency: Currency,
        delivery_choice: Option<&DeliveryOptionChoice>,
        promo_code: Option<&str>,
    ) -> R<CheckoutPreview> {
        let ctx = self.resolve(session_token).await?;
        let customer = ctx.customer();
        let (lines, existing_promo) = self.load_checkout_lines(source, &ctx, false).await?;
        let effective_promo = self
            .resolve_effective_promo(
                promo_code,
                existing_promo.as_ref(),
                &lines,
                currency,
                customer,
            )
            .await?;
        let items_net = items_net(&lines);
        let total_weight = aggregate_weights(&lines);
        let free_delivery = effective_promo.as_ref().is_some_and(|p| p.free_delivery);
        let delivery = match delivery_choice {
            None => None,
            Some(choice) => Some(
                self.checkout_options
                    .resolve_delivery(choice, currency, items_net, total_weight, free_delivery)
                    .await
                    .map_err(order_err)?,
            ),
        };
        let promo_disc = effective_promo
            .as_ref()
            .map(|p| p.discount_net)
            .unwrap_or(Money::ZERO)
            .at_most(items_net)
            .rounded();
        let discounted_net = (items_net - promo_disc).rounded();
        let lines_tax = compute_lines_tax(&lines, items_net, discounted_net);
        let (ship_net, ship_tax) = match &delivery {
            Some(DeliverySelection::Courier {
                shipping_fee_net,
                shipping_tax_rate,
                ..
            }) => (
                shipping_fee_net.rounded(),
                shipping_tax_rate.tax_on_net(*shipping_fee_net),
            ),
            _ => (Money::ZERO, Money::ZERO),
        };
        let total_tax = (lines_tax + ship_tax).rounded();
        let grand_gross = (discounted_net + ship_net + total_tax).rounded();
        Ok(CheckoutPreview {
            lines,
            currency,
            items_net_total: items_net,
            promo_discount_net: promo_disc,
            applied_promo: effective_promo,
            delivery,
            shipping_net: ship_net,
            tax_total: total_tax,
            grand_total_gross: grand_gross,
            total_weight_grams: total_weight,
        })
    }

    async fn submit_checkout(
        &self,
        session_token: &SessionToken,
        cmd: SubmitCheckoutCmd,
    ) -> R<CheckoutConfirmation> {
        let ctx = self.resolve(session_token).await?;
        let customer = ctx.customer();
        let checkout_customer =
            Self::normalize_company_ids(cmd.customer.clone(), &cmd.billing_address)?;
        let (lines, existing_promo) = self.load_checkout_lines(&cmd.source, &ctx, true).await?;
        let non_empty_lines = NonEmptyVec::from_vec(lines.clone())
            .ok_or_else(|| order_err(OrderError::EmptyCart {}))?;
        let currency = non_empty_lines.first().price.currency;
        let effective_promo = self
            .resolve_effective_promo(
                cmd.promo_code.as_deref(),
                existing_promo.as_ref(),
                &lines,
                currency,
                customer,
            )
            .await?;
        let items_net = items_net(&lines);
        let total_weight = aggregate_weights(&lines);
        let free_delivery = effective_promo.as_ref().is_some_and(|p| p.free_delivery);
        let delivery = self
            .checkout_options
            .resolve_delivery(
                &cmd.delivery_choice,
                currency,
                items_net,
                total_weight,
                free_delivery,
            )
            .await
            .map_err(order_err)?;
        let (invoice_approved, invoice_due) = invoice_eligibility(customer);
        let pay_opts = self
            .checkout_options
            .available_payment_options(invoice_approved, false)
            .await;
        let chosen = pay_opts
            .iter()
            .find(|o| o.method == cmd.payment_method)
            .ok_or_else(|| StorefrontError::PaymentMethodNotAllowed {
                method: cmd.payment_method,
                reason: "Unknown payment method".to_string(),
            })?;
        if !chosen.available {
            return Err(StorefrontError::PaymentMethodNotAllowed {
                method: cmd.payment_method,
                reason: chosen
                    .unavailable_reason
                    .clone()
                    .unwrap_or_else(|| "Not available".to_string()),
            });
        }
        // Fail before placing the order: every attached artwork must still be an unclaimed draft of the caller,
        // and any Design Studio artwork must have its source design on the server with all used photos uploaded.
        match &cmd.source {
            CheckoutSource::QuickSingleLine { item } => {
                self.verify_draft_ownership(&ctx.shopper, &item.artwork_ids)
                    .await?
            }
            // Cart lines were ownership-checked when added; they must not have been claimed since.
            CheckoutSource::FromCart {} => {
                self.verify_drafts(
                    lines
                        .iter()
                        .flat_map(|l| l.artwork_ids.values().cloned())
                        .collect::<Vec<_>>(),
                    |v| v.owner.is_draft(),
                )
                .await?
            }
        }
        let mut attached: Vec<(usize, ComponentKey, ArtworkSubmissionView)> = Vec::new();
        for (line_idx, line) in non_empty_lines.iter().enumerate() {
            for (comp_key, art_id) in &line.artwork_ids {
                let art = self.artwork.get_by_id(art_id).await.map_err(artwork_err)?;
                attached.push((line_idx, comp_key.clone(), art));
            }
        }
        for (_, _, art) in &attached {
            self.check_design_assets_uploaded(art, &ctx.shopper).await?;
        }
        let order_id = self.next_order_id().await;
        let order_number = self.next_order_number().await;
        let order_customer = match customer {
            None => checkout_customer,
            Some(c) => OrderCustomerSnapshot {
                customer_id: Some(c.id.clone()),
                segment: c.segment,
                ..checkout_customer
            },
        };
        let order = self
            .orders
            .place_order(PlaceOrderCmd {
                order_id,
                order_number,
                customer: order_customer,
                billing_address: cmd.billing_address.clone(),
                delivery,
                payment_method: cmd.payment_method,
                invoice_approved,
                lines: non_empty_lines.clone().map(|l| l.to_order_line()),
                customer_note: cmd.customer_note.clone(),
                applied_promo: effective_promo.clone(),
            })
            .await
            .map_err(order_err)?;
        // Transfer the attached drafts to their permanent order-line owners, freezing Design Studio snapshots.
        for (line_idx, comp_key, art) in &attached {
            let line = &non_empty_lines[*line_idx];
            self.attach_to_order(&ctx, &order.id, line, *line_idx as i32, comp_key, art)
                .await?;
        }
        if let Some(p) = &effective_promo {
            self.pricing
                .redeem_promo_code(&p.code_id)
                .await
                .map_err(pricing_err)?;
        }
        if let CheckoutSource::FromCart {} = &cmd.source {
            self.carts.clear_cart(&ctx.shopper).await;
        }
        let instructions = self
            .checkout_options
            .generate_payment_instructions(
                &order.order_number,
                cmd.payment_method,
                order.totals.grand_total_gross,
                order.totals.currency,
                invoice_due,
            )
            .await;
        Ok(CheckoutConfirmation {
            order,
            payment_instructions: instructions,
        })
    }

    async fn list_my_orders(&self, session_token: &SessionToken) -> R<Vec<OrderView>> {
        let customer = self.require_customer(session_token).await?;
        Ok(self.orders.list_orders_by_customer(&customer.id).await)
    }

    // ── Customer Self-Service ──────────────────────────────────────────────

    async fn update_my_addresses(
        &self,
        session_token: &SessionToken,
        billing_address: Address,
        shipping_addresses: Vec<Address>,
        default_shipping_index: Option<i32>,
    ) -> R<CustomerView> {
        let customer = self.require_customer(session_token).await?;
        self.customers
            .update_addresses(UpdateCustomerAddressesCmd {
                id: customer.id.clone(),
                billing_address,
                shipping_addresses,
                default_shipping_index,
                actor: CustomerActor::CustomerSelf {
                    customer_id: customer.id.clone(),
                    name: full_name(&customer),
                },
            })
            .await
            .map_err(customer_err)
    }

    // ── Order Self-Service ─────────────────────────────────────────────────

    async fn get_order(&self, session_token: &SessionToken, access: &OrderAccess) -> R<OrderView> {
        Ok(self.open_order(session_token, access).await?.order)
    }

    async fn link_guest_order_to_account(
        &self,
        session_token: &SessionToken,
        key: &OrderAccessKey,
    ) -> R<OrderView> {
        let customer = self.require_customer(session_token).await?;
        let actor = OrderActor::Customer {
            customer_id: Some(customer.id.clone()),
            name: full_name(&customer),
        };
        self.orders
            .link_guest_order_to_customer(key, &customer.id, actor)
            .await
            .map_err(order_err)
    }

    async fn get_order_payment_instructions(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
    ) -> R<PaymentInstructions> {
        let opened = self.open_order(session_token, access).await?;
        let order = &opened.order;
        let (_, due) = invoice_eligibility(opened.owner());
        Ok(self
            .checkout_options
            .generate_payment_instructions(
                &order.order_number,
                order.payment.method,
                order.totals.grand_total_gross,
                order.totals.currency,
                due,
            )
            .await)
    }

    async fn begin_upload(
        &self,
        session_token: &SessionToken,
        purpose: UploadPurpose,
        file_name: NonEmptyString,
        size: ByteSize,
    ) -> R<UploadTicket> {
        let ctx = self.resolve(session_token).await?;
        self.artwork
            .begin_upload(BeginUploadCmd {
                owner: UploadOwner::shopper(ctx.shopper.clone()),
                purpose,
                file_name,
                size,
                uploader: uploader_of(ctx.customer()),
            })
            .await
            .map_err(artwork_err)
    }

    async fn receive_upload(
        &self,
        session_token: &SessionToken,
        upload_id: &UploadId,
        part: PartNumber,
        body: ByteStream,
    ) -> R<UploadProgress> {
        let shopper = self.resolve_shopper(session_token).await?;
        self.artwork
            .receive_upload(upload_id, &UploadOwner::shopper(shopper), part, body)
            .await
            .map_err(artwork_err)
    }

    async fn upload_draft_artwork(
        &self,
        session_token: &SessionToken,
        component_key: &ComponentKey,
        expected_trim_size: Dimension2D,
        expected_page_count: Option<i32>,
        payload: ArtworkUploadPayload,
    ) -> R<ArtworkSubmissionView> {
        let trim_size = payload.trim_size_override.unwrap_or(expected_trim_size);
        let page_cnt = payload.page_count.or(expected_page_count).unwrap_or(1);
        let req = build_preflight_requirement(expected_trim_size, expected_page_count, None);
        let ctx = self.resolve(session_token).await?;
        let source = match &payload.design_id {
            Some(design_id) => {
                self.designs
                    .get(design_id, &ctx.shopper)
                    .await
                    .map_err(design_err)?;
                ArtworkSource::DesignStudio {
                    design_id: design_id.clone(),
                    snapshot_id: None,
                }
            }
            None => ArtworkSource::CustomerUpload {},
        };
        let art_id = self.next_artwork_id().await;
        self.artwork
            .upload(UploadArtworkCmd {
                artwork_id: art_id,
                owner: ArtworkOwner::draft(ctx.shopper.clone()),
                component_key: component_key.clone(),
                file: payload.file.clone(),
                extracted_specs: payload.extracted_specs(trim_size, page_cnt),
                requirement: Some(req),
                uploader: uploader_of(ctx.customer()),
                uploaded_by: UploadOwner::shopper(ctx.shopper.clone()),
                version_index: 1,
                source,
            })
            .await
            .map_err(artwork_err)
    }

    async fn delete_draft_artwork(
        &self,
        session_token: &SessionToken,
        artwork_id: &ArtworkId,
    ) -> R<()> {
        let shopper = self.resolve_shopper(session_token).await?;
        let draft = ArtworkOwner::draft(shopper.clone());
        self.verify_drafts([artwork_id.clone()], |v| v.owner == draft)
            .await?;
        let on_cart = self.carts.get_cart(&shopper).await.is_some_and(|c| {
            c.lines
                .iter()
                .any(|l| l.artwork_ids.values().any(|a| a == artwork_id))
        });
        // Still printed by a cart line: the configurator only lets go of it (an edit that replaces it deletes it).
        if !on_cart {
            self.artwork
                .delete_draft(artwork_id)
                .await
                .map_err(artwork_err)?;
        }
        Ok(())
    }

    async fn list_order_artworks(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
    ) -> R<Vec<ArtworkSubmissionView>> {
        let opened = self.open_order(session_token, access).await?;
        let order_id = &opened.order.id;
        let mut out = Vec::new();
        for idx in 0..opened.order.lines.len() {
            out.extend(
                self.artwork
                    .list_by_owner(&ArtworkOwner::order_line(order_id.clone(), idx as i32))
                    .await,
            );
        }
        Ok(out)
    }

    async fn upload_order_line_artwork(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
        line_index: i32,
        component_key: &ComponentKey,
        payload: ArtworkUploadPayload,
    ) -> R<ArtworkSubmissionView> {
        let opened = self.open_order(session_token, access).await?;
        let order = &opened.order;
        let order_id = &order.id;
        if !order.status.allows_customer_artwork_upload() {
            return Err(StorefrontError::OrderAlreadyAcceptedForArtwork {
                order_id: order_id.clone(),
                status: order.status.clone(),
            });
        }
        let line = usize::try_from(line_index)
            .ok()
            .and_then(|i| order.lines.get(i))
            .ok_or_else(|| {
                order_err(OrderError::OrderLineNotFound {
                    order_id: order_id.clone(),
                    line_id: OrderLineId::unchecked(format!("index-{line_index}")),
                })
            })?;
        let owner = ArtworkOwner::order_line(order_id.clone(), line_index);
        let existing = self
            .artwork
            .list_by_owner(&owner)
            .await
            .into_iter()
            .find(|a| &a.component_key == component_key);
        match existing {
            Some(existing) => {
                self.revise_order_artwork(&opened, &existing.id, payload)
                    .await
            }
            None => {
                let comp = line.product.component(component_key);
                let exp_pages = line.product.expected_artwork_pages(component_key);
                let trim_size = payload.trim_size_override.unwrap_or(comp.finished_size);
                let page_cnt = payload.page_count.unwrap_or(exp_pages);
                let req = build_preflight_requirement(
                    comp.finished_size,
                    Some(exp_pages),
                    Some(line.product.bleed()),
                );
                let art_id = self.next_artwork_id().await;
                let view = self
                    .artwork
                    .upload(UploadArtworkCmd {
                        artwork_id: art_id.clone(),
                        owner,
                        component_key: component_key.clone(),
                        file: payload.file.clone(),
                        extracted_specs: payload.extracted_specs(trim_size, page_cnt),
                        requirement: Some(req),
                        uploader: opened.uploader(),
                        uploaded_by: opened.uploaded_by(),
                        version_index: 1,
                        source: ArtworkSource::CustomerUpload {},
                    })
                    .await
                    .map_err(artwork_err)?;
                self.orders
                    .attach_artwork(order_id, line_index, component_key.clone(), art_id)
                    .await
                    .map_err(order_err)?;
                Ok(view)
            }
        }
    }

    async fn update_order_line_production_note(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
        line_id: &OrderLineId,
        note: Option<String>,
    ) -> R<OrderView> {
        let opened = self.open_order(session_token, access).await?;
        let order = &opened.order;
        let actor = OrderActor::Customer {
            customer_id: order.customer.customer_id.clone(),
            name: order.customer.full_name.clone(),
        };
        self.orders
            .update_line_production_note(&order.id, line_id, note, actor)
            .await
            .map_err(order_err)
    }

    async fn reupload_order_artwork(
        &self,
        session_token: &SessionToken,
        access: &OrderAccess,
        artwork_id: &ArtworkId,
        payload: ArtworkUploadPayload,
    ) -> R<ArtworkSubmissionView> {
        let opened = self.open_order(session_token, access).await?;
        self.revise_order_artwork(&opened, artwork_id, payload)
            .await
    }

    // ── Design Studio ──────────────────────────────────────────────────────

    async fn list_my_designs(&self, session_token: &SessionToken) -> R<Vec<DesignSummary>> {
        let shopper = self.resolve_shopper(session_token).await?;
        Ok(self.designs.list_by_owner(&shopper).await)
    }

    async fn get_design(&self, session_token: &SessionToken, id: &DesignId) -> R<DesignProject> {
        let shopper = self.resolve_shopper(session_token).await?;
        self.designs.get(id, &shopper).await.map_err(design_err)
    }

    async fn create_design(
        &self,
        session_token: &SessionToken,
        id: DesignId,
        name: String,
        document: DesignDocument,
    ) -> R<DesignProject> {
        let owner = self.resolve_shopper(session_token).await?;
        self.designs
            .create(CreateDesignCmd {
                id,
                owner,
                name,
                document,
            })
            .await
            .map_err(design_err)
    }

    async fn save_design(
        &self,
        session_token: &SessionToken,
        id: DesignId,
        expected_revision: i64,
        name: String,
        document: DesignDocument,
    ) -> R<DesignProject> {
        let requester = self.resolve_shopper(session_token).await?;
        self.designs
            .save(SaveDesignCmd {
                id,
                requester,
                expected_revision,
                name,
                document,
            })
            .await
            .map_err(design_err)
    }

    async fn rename_design(
        &self,
        session_token: &SessionToken,
        id: &DesignId,
        name: &str,
    ) -> R<DesignProject> {
        let shopper = self.resolve_shopper(session_token).await?;
        self.designs
            .rename(id, &shopper, name)
            .await
            .map_err(design_err)
    }

    async fn duplicate_design(
        &self,
        session_token: &SessionToken,
        id: &DesignId,
        name: &str,
    ) -> R<DesignProject> {
        let shopper = self.resolve_shopper(session_token).await?;
        let new_id = self.next_design_id().await;
        self.designs
            .duplicate(id, &new_id, &shopper, name)
            .await
            .map_err(design_err)
    }

    async fn delete_design(&self, session_token: &SessionToken, id: &DesignId) -> R<()> {
        let shopper = self.resolve_shopper(session_token).await?;
        self.designs.delete(id, &shopper).await.map_err(design_err)
    }

    async fn check_design_assets(
        &self,
        session_token: &SessionToken,
        sha256s: &[Sha256Digest],
    ) -> R<BTreeMap<Sha256Digest, DesignAssetRecord>> {
        let shopper = self.resolve_shopper(session_token).await?;
        Ok(self.designs.check_assets(&shopper, sha256s).await)
    }

    async fn register_design_asset(
        &self,
        session_token: &SessionToken,
        upload_id: &UploadId,
        pixel_width: i32,
        pixel_height: i32,
    ) -> R<DesignAssetRecord> {
        let shopper = self.resolve_shopper(session_token).await?;
        let (file_name, stored) = self
            .artwork
            .claim_design_asset_upload(
                upload_id,
                &UploadOwner::shopper(shopper.clone()),
                &|sha: &Sha256Digest| DesignAssetArea::asset_key(sha),
            )
            .await
            .map_err(artwork_err)?;
        self.designs
            .register_asset(RegisterDesignAssetCmd {
                owner: shopper,
                file_name,
                storage_key: stored.key,
                format: stored.format,
                size: stored.size,
                sha256: stored.sha256,
                pixel_width,
                pixel_height,
            })
            .await
            .map_err(design_err)
    }

    async fn open_design_asset(
        &self,
        session_token: &SessionToken,
        asset_id: &AssetId,
    ) -> R<(DesignAssetRecord, BlobContent)> {
        let shopper = self.resolve_shopper(session_token).await?;
        self.designs
            .open_asset(asset_id, &shopper)
            .await
            .map_err(design_err)
    }
}
