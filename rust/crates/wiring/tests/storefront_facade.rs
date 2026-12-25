//! Port of `StorefrontFacadeSpec`: end-to-end Product Builder frontend scenarios through `StorefrontFacade` over
//! the in-memory runtime, each with the wall clock pinned to `2025-06-15T12:00:00Z`.

mod common;

use std::collections::BTreeMap;

use common::*;
use mp_artwork::{
    ArtworkError, ArtworkOwner, ArtworkStoragePolicy, ColorSpace, FileUpload, PartNumber,
    StoredFile, UploadProgress, UploadPurpose, UploadTarget,
};
use mp_catalog::{
    ComponentSelection, ConfigurationId, ConfigureProductCmd, FinishType, InkConfiguration,
    Orientation, PresetId, ProductDimensions, ProductSpecs,
};
use mp_customers::{CompanyLookupError, CustomerError};
use mp_demo_data::{sample_delivery_catalog, sample_identity};
use mp_identity::{IdentityError, LoginIdentifier, SessionSubject, SessionToken};
use mp_ordering::{
    DeliveryOptionChoice, OrderAccessKey, OrderActor, OrderCustomerSnapshot, OrderError,
    OrderLineId, OrderStatus, PaymentInstructions, PaymentMethod, finish_snapshot,
    product_spec_snapshot,
};
use mp_shared::CustomerTier;
use mp_shared::{
    ArtworkId, ByteSize, ComponentKey, ContentRejection, Currency, CustomerSegment, Dimension2D,
    FileFormat, Language, ManufacturingSpeed, Money, NonNegativeMm, Quantity, Sha256, Shopper,
    blob::collect, blob::stream_of,
};
use mp_storefront::translators::{
    preset_to_configure_cmd, to_line_price_snapshot, to_order_customer_snapshot,
    to_product_snapshot,
};
use mp_storefront::{
    ArtworkUploadPayload, CheckoutSource, CurrencyConversionService, HardcodedExchangeRates,
    OrderAccess, PriceMatrixTiers, QuickOrderItem, StorefrontError, StorefrontFacade,
    SubmitCheckoutCmd,
};
use mp_wiring::ShowcaseRuntime;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use rust_decimal_macros::dec;

const VALID_NOW: &str = "2025-06-15T12:00:00Z";

fn prague_address() -> mp_shared::Address {
    addr("Vinohradská 10", "Praha", "12000", "CZ")
}

fn guest_customer() -> OrderCustomerSnapshot {
    OrderCustomerSnapshot {
        phone: Some(nes("+420 600 111 222")),
        ..OrderCustomerSnapshot::new(
            None,
            CustomerSegment::Individual,
            nes("Anna Nová"),
            email("anna@example.com"),
        )
    }
}

fn pickup_prague() -> DeliveryOptionChoice {
    DeliveryOptionChoice::ShopPickup {
        location_id: sample_delivery_catalog::shop_prague_id(),
    }
}

fn courier_prague() -> DeliveryOptionChoice {
    DeliveryOptionChoice::Courier {
        service_id: sample_delivery_catalog::courier_standard_id(),
        shipping_address: prague_address(),
    }
}

fn checkout(
    source: CheckoutSource,
    customer: OrderCustomerSnapshot,
    billing: mp_shared::Address,
    delivery: DeliveryOptionChoice,
    payment: PaymentMethod,
) -> SubmitCheckoutCmd {
    SubmitCheckoutCmd {
        source,
        customer,
        billing_address: billing,
        delivery_choice: delivery,
        payment_method: payment,
        promo_code: None,
        customer_note: None,
    }
}

fn quick(cmd: ConfigureProductCmd) -> CheckoutSource {
    CheckoutSource::QuickSingleLine {
        item: QuickOrderItem::new(cmd, Currency::CZK),
    }
}

fn flyers_cmd(qty: i32) -> ConfigureProductCmd {
    ConfigureProductCmd {
        configuration_id: ConfigurationId::unchecked(format!("cfg-flyers-{qty}")),
        category_id: mp_seed::ids::flyers(),
        components: nev(vec![ComponentSelection {
            key: ComponentKey::main(),
            material_id: mp_seed::ids::coated_glossy170gsm(),
            printing_method_id: Some(mp_seed::ids::digital()),
            ink_configuration: Some(InkConfiguration::cmyk4_4()),
            finishes: Vec::new(),
        }]),
        specs: ProductSpecs {
            orientation: Some(Orientation::Portrait),
            ..ProductSpecs::new(
                ProductDimensions::Flat2D {
                    size: Dimension2D::a5(),
                },
                Quantity::unchecked(qty),
            )
        },
    }
}

fn no_art() -> BTreeMap<ComponentKey, ArtworkId> {
    BTreeMap::new()
}

fn with_art(id: &ArtworkId) -> BTreeMap<ComponentKey, ArtworkId> {
    BTreeMap::from([(ComponentKey::main(), id.clone())])
}

async fn guest_token(sf: &dyn StorefrontFacade) -> SessionToken {
    sf.start_session().await.token().clone()
}

/// Signs a fresh guest session in: the storefront always upgrades the caller's existing session.
async fn sign_in(
    sf: &dyn StorefrontFacade,
    email_addr: &str,
    password: &mp_shared::NonEmptyString,
) -> mp_storefront::ShopperSession {
    let guest = sf.start_session().await;
    sf.login_with_password(guest.token(), &email(email_addr), password)
        .await
        .unwrap()
        .session
}

async fn add_to_cart(
    sf: &dyn StorefrontFacade,
    tok: &SessionToken,
    cmd: &ConfigureProductCmd,
    artworks: &BTreeMap<ComponentKey, ArtworkId>,
) -> Result<mp_ordering::CartView, StorefrontError> {
    sf.add_configured_product_to_cart(
        tok,
        cmd,
        Currency::CZK,
        ManufacturingSpeed::Standard,
        Quantity::ONE,
        artworks,
        None,
    )
    .await
}

fn demo_pass() -> mp_shared::NonEmptyString {
    sample_identity::demo_customer_password()
}

async fn staff_token(rt: &ShowcaseRuntime) -> SessionToken {
    rt.backoffice
        .login_staff(
            &sample_identity::admin_employee_principal().email,
            &sample_identity::demo_employee_password(),
        )
        .await
        .unwrap()
        .session
        .token
}

#[tokio::test]
async fn agency_otp_login_via_ico_customer_password_login_and_employee_password_login() {
    at_time(VALID_NOW, async {
        let rt = runtime(true).await;
        let facade = &*rt.storefront;
        // 1) Agency OTP login via the Czech company registration number (IČO 12345601 → Print Shop Pro)
        let ch = facade
            .request_customer_otp(
                LoginIdentifier::CompanyRegNo {
                    registration_number: nes("12345601"),
                },
                Language::En,
            )
            .await
            .unwrap();
        let code = rt.otp_inbox.code_for(&ch.challenge_id).await;
        let guest = facade.start_session().await;
        let otp_auth = facade
            .verify_otp(guest.token(), &ch.challenge_id, &code.unwrap())
            .await
            .unwrap()
            .session;
        // Signing in replaces the guest session: the old token stops working
        let old_guest = facade.current_session(guest.token()).await;
        // 2) Customer password login
        let pw_auth = sign_in(facade, "marie@graphicdesign.cz", &demo_pass()).await;
        // 3) Staff credentials are refused on the storefront; the caller keeps their guest session
        let guest2 = facade.start_session().await;
        let emp_auth = facade
            .login_with_password(
                guest2.token(),
                &sample_identity::admin_employee_principal().email,
                &sample_identity::demo_employee_password(),
            )
            .await;
        let kept = facade.current_session(guest2.token()).await.unwrap();
        // 4) A suspended customer is blocked from OTP login
        let susp = facade
            .request_customer_otp(
                LoginIdentifier::Email {
                    email: email("karel@suspendedco.cz"),
                },
                Language::En,
            )
            .await;

        assert!(otp_auth.customer.as_ref().is_some_and(|c| {
            c.company
                .as_ref()
                .is_some_and(|co| co.legal_name.value() == "Print Shop Pro s.r.o.")
        }));
        assert!(
            pw_auth
                .customer
                .as_ref()
                .is_some_and(|c| c.tier == CustomerTier::Silver)
        );
        assert_eq!(emp_auth.err(), Some(StorefrontError::NotAShopperSession {}));
        assert!(kept.token() == guest2.token() && !kept.is_signed_in());
        assert!(
            guest.customer.is_none()
                && matches!(guest.session.subject, SessionSubject::Guest { .. })
        );
        assert_eq!(
            old_guest.err(),
            Some(StorefrontError::IdentityFailure {
                error: IdentityError::SessionNotFound {}
            })
        );
        assert!(susp.is_err());
    })
    .await
}

#[tokio::test]
async fn configure_and_quote_returns_dual_pricing_en_cs_breakdown_speed_options_and_finish_limits()
{
    at_time(VALID_NOW, async {
        let rt = runtime(true).await;
        let facade = &*rt.storefront;
        let auth = sign_in(facade, "petr@megacorp.cz", &demo_pass()).await;
        // Flyers as a Platinum customer (MegaCorp) in CZK
        let quoted_cs = facade
            .configure_and_quote(
                &flyers_cmd(500),
                Currency::CZK,
                ManufacturingSpeed::Standard,
                Some(auth.token()),
                None,
                Language::Cs,
            )
            .await
            .unwrap();
        let quoted_en = facade
            .configure_and_quote(
                &flyers_cmd(500),
                Currency::CZK,
                ManufacturingSpeed::Standard,
                Some(auth.token()),
                None,
                Language::En,
            )
            .await
            .unwrap();
        // Finish parameter cap discovery (Scoring max creases on heavy 350gsm board on Digital)
        let limits = facade
            .finish_parameter_limits(
                &mp_seed::ids::brochures(),
                &ComponentKey::main(),
                &mp_seed::ids::coated_glossy350gsm(),
                Some(&mp_seed::ids::digital()),
            )
            .await
            .unwrap();

        // The MegaCorp Platinum agreement gives meaningful savings over the walk-in base price
        let base = quoted_cs
            .pricing
            .walk_in_base_quote
            .as_ref()
            .expect("walk-in base");
        assert!(quoted_cs.pricing.effective_quote.net_total < base.net_total);
        assert!(
            quoted_cs
                .pricing
                .savings_net
                .is_some_and(|s| s.is_positive())
        );
        assert!(
            quoted_cs
                .pricing
                .savings_percent
                .is_some_and(|p| p > Decimal::ZERO)
        );
        // Speed tier cards with surcharge labels
        let speeds: std::collections::BTreeSet<_> =
            quoted_cs.speed_options.iter().map(|o| o.speed).collect();
        assert_eq!(speeds, ManufacturingSpeed::ALL.iter().copied().collect());
        assert!(
            quoted_cs
                .speed_options
                .iter()
                .find(|o| o.speed == ManufacturingSpeed::Express)
                .is_some_and(|o| o.surcharge_percent > Decimal::ZERO)
        );
        assert!(
            quoted_cs
                .speed_options
                .iter()
                .find(|o| o.speed == ManufacturingSpeed::Economy)
                .is_some_and(|o| o.surcharge_percent < Decimal::ZERO)
        );
        // The localized breakdown differs between CS and EN
        assert!(!quoted_cs.localized_breakdown.is_empty());
        assert!(!quoted_en.localized_breakdown.is_empty());
        assert_ne!(
            quoted_cs
                .localized_breakdown
                .iter()
                .map(|l| l.label.clone())
                .collect::<Vec<_>>(),
            quoted_en
                .localized_breakdown
                .iter()
                .map(|l| l.label.clone())
                .collect::<Vec<_>>()
        );
        // The rule engine discovers the scoring crease cap before the user picks scoring
        assert_eq!(limits.get(&FinishType::Scoring), Some(&Decimal::from(4)));
    })
    .await
}

#[tokio::test]
async fn guest_checkout_with_cart_lifecycle_freeship_promo_qr_payment_and_cart_clearing() {
    at_time(VALID_NOW, async {
        let rt = runtime(true).await;
        let facade = &*rt.storefront;
        let guest = guest_token(facade).await;
        let added = add_to_cart(facade, &guest, &flyers_cmd(250), &no_art())
            .await
            .unwrap();
        let line_id = added.lines[0].line_id.clone();
        let doubled = facade
            .update_cart_line_copies(&guest, &line_id, Quantity::unchecked(2))
            .await
            .unwrap();
        // FREESHIP promo on the cart
        let with_free = facade.apply_cart_promo(&guest, "FREESHIP").await.unwrap();
        let opts = facade
            .get_checkout_options(&guest, &CheckoutSource::FromCart {}, Currency::CZK, None)
            .await
            .unwrap();
        let preview = facade
            .preview_checkout(
                &guest,
                &CheckoutSource::FromCart {},
                Currency::CZK,
                Some(&courier_prague()),
                None,
            )
            .await
            .unwrap();
        // A guest cannot choose InvoiceOnAccount
        let bad_inv = facade
            .submit_checkout(
                &guest,
                checkout(
                    CheckoutSource::FromCart {},
                    guest_customer(),
                    prague_address(),
                    courier_prague(),
                    PaymentMethod::InvoiceOnAccount,
                ),
            )
            .await;
        // BankTransferQR succeeds
        let confirm = facade
            .submit_checkout(
                &guest,
                SubmitCheckoutCmd {
                    customer_note: Some("Leave at reception".into()),
                    ..checkout(
                        CheckoutSource::FromCart {},
                        guest_customer(),
                        prague_address(),
                        courier_prague(),
                        PaymentMethod::BankTransferQR,
                    )
                },
            )
            .await
            .unwrap();
        let after_cart = facade.get_cart(&guest).await.unwrap();

        assert_eq!(
            doubled.lines_net_total,
            (added.lines_net_total * Decimal::from(2)).rounded()
        );
        assert!(
            with_free
                .applied_promo
                .as_ref()
                .is_some_and(|p| p.free_delivery)
        );
        // Guest options: InvoiceOnAccount unavailable, the standard courier fee waived by FREESHIP
        assert!(
            !opts
                .payment_options
                .iter()
                .find(|o| o.method == PaymentMethod::InvoiceOnAccount)
                .unwrap()
                .available
        );
        assert!(
            opts.delivery_options
                .iter()
                .find(|d| d.id == sample_delivery_catalog::courier_standard_id())
                .is_some_and(|d| d.fee_net == Money::ZERO && d.free_shipping_applied)
        );
        assert_eq!(preview.shipping_net, Money::ZERO);
        assert!(bad_inv.is_err());
        assert_eq!(confirm.order.status, OrderStatus::AwaitingPayment {});
        assert_eq!(confirm.order.totals.shipping_net, Money::ZERO);
        assert!(match &confirm.payment_instructions {
            PaymentInstructions::BankTransferQR {
                amount,
                currency: Currency::CZK,
                qr_payload,
                ..
            } =>
                *amount == confirm.order.totals.grand_total_gross
                    && qr_payload.starts_with("SPD*1.0*ACC:"),
            _ => false,
        });
        // Checkout ends the cart
        assert!(after_cart.is_none());
    })
    .await
}

#[tokio::test]
async fn corporate_invoice_on_account_single_use_promo_quick_checkout_and_order_history() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let facade = &*rt.storefront;
        let auth = sign_in(facade, "jan@printshoppro.cz", &demo_pass()).await;
        let token = auth.token().clone();
        let customer = auth.customer.clone().unwrap();
        let cust_snap = to_order_customer_snapshot(&customer);

        // An item in the persistent shopping cart
        add_to_cart(facade, &token, &flyers_cmd(500), &no_art())
            .await
            .unwrap();

        // Quick single-item checkout with the single-use promo ONEUSE (does NOT clear the cart)
        let catalog = facade.get_catalog().await;
        let quick_cmd = preset_cmd(
            &catalog,
            &mp_seed::ids::business_cards(),
            Some("preset-bc-basic"),
            "cfg-quick-1",
        );
        let quick_item = QuickOrderItem::new(quick_cmd.clone(), Currency::CZK);
        let server_q = facade
            .configure_and_quote(
                &quick_cmd,
                Currency::CZK,
                ManufacturingSpeed::Standard,
                Some(&token),
                None,
                Language::En,
            )
            .await
            .unwrap();
        let quick_source = CheckoutSource::QuickSingleLine {
            item: quick_item.clone(),
        };
        let opts = facade
            .get_checkout_options(&token, &quick_source, Currency::CZK, None)
            .await
            .unwrap();
        let confirm1 = facade
            .submit_checkout(
                &token,
                SubmitCheckoutCmd {
                    promo_code: Some("ONEUSE".into()),
                    ..checkout(
                        quick_source,
                        cust_snap.clone(),
                        customer.billing_address.clone(),
                        pickup_prague(),
                        PaymentMethod::InvoiceOnAccount,
                    )
                },
            )
            .await
            .unwrap();
        // The cart is STILL intact after the quick checkout
        let cart_still_full = facade.get_cart(&token).await.unwrap();
        // Reusing ONEUSE fails: the redemption used it up
        let reused = facade
            .submit_checkout(
                &token,
                SubmitCheckoutCmd {
                    promo_code: Some("ONEUSE".into()),
                    ..checkout(
                        CheckoutSource::FromCart {},
                        cust_snap.clone(),
                        customer.billing_address.clone(),
                        pickup_prague(),
                        PaymentMethod::InvoiceOnAccount,
                    )
                },
            )
            .await;
        // The cart checkout without ONEUSE succeeds
        let confirm2 = facade
            .submit_checkout(
                &token,
                checkout(
                    CheckoutSource::FromCart {},
                    cust_snap,
                    customer.billing_address.clone(),
                    pickup_prague(),
                    PaymentMethod::InvoiceOnAccount,
                ),
            )
            .await
            .unwrap();
        let history = facade.list_my_orders(&token).await.unwrap();

        assert!(opts.prefill.invoice_approved);
        assert_eq!(opts.prefill.invoice_due_days, Some(14));
        assert_eq!(confirm1.order.status, OrderStatus::Confirmed {});
        // The quick-order line is priced server-side from the configuration, not taken from the client
        let mut line_price = confirm1.order.lines.first().price.clone();
        line_price.quote_id = server_q.pricing.effective_quote.quote_id.clone();
        assert_eq!(
            line_price,
            to_line_price_snapshot(&server_q.pricing.effective_quote)
        );
        assert!(confirm1.order.totals.promo_discount_net.is_positive());
        assert_eq!(
            confirm1.payment_instructions,
            PaymentInstructions::InvoiceScheduled {
                due_days: 14,
                invoice_reference: nes(confirm1.order.order_number.value()),
            }
        );
        assert_eq!(cart_still_full.map(|c| c.lines.len()), Some(1));
        assert!(reused.is_err());
        assert_eq!(confirm2.order.status, OrderStatus::Confirmed {});
        assert_eq!(history.len(), 2);
        let ids: std::collections::BTreeSet<_> = history.iter().map(|o| o.id.clone()).collect();
        assert_eq!(
            ids,
            [confirm1.order.id.clone(), confirm2.order.id.clone()]
                .into_iter()
                .collect()
        );
    })
    .await
}

#[tokio::test]
async fn draft_artwork_flows_through_cart_and_checkout_post_checkout_upload_locks_once_accepted() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let bo = &rt.backoffice;
        let auth = sign_in(sf, "jan@printshoppro.cz", &demo_pass()).await;
        let tok = auth.token().clone();
        let customer = auth.customer.clone().unwrap();
        let emp_tok = staff_token(&rt).await;

        // 1. Draft artwork uploaded during configuration (owned by the signed-in customer)
        let original = stage_pdf(sf, &tok, "flyers-draft-press.pdf").await.unwrap();
        let preview = stage(
            sf,
            &tok,
            &svg_preview(),
            UploadPurpose::Preview,
            "preview.svg",
        )
        .await
        .unwrap();
        let draft_art = sf
            .upload_draft_artwork(
                &tok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                ArtworkUploadPayload {
                    resolution_dpi: 300,
                    bleed_mm: 3,
                    color_space: ColorSpace::CMYK,
                    page_count: Some(2),
                    ..ArtworkUploadPayload::new(FileUpload::with_preview(original, preview))
                },
            )
            .await
            .unwrap();

        // 2. Two cart items: line 0 with the draft artwork, line 1 without artwork yet
        add_to_cart(sf, &tok, &flyers_cmd(500), &with_art(&draft_art.id))
            .await
            .unwrap();
        add_to_cart(sf, &tok, &flyers_cmd(1000), &no_art())
            .await
            .unwrap();

        // 3. Checkout → the draft artwork's owner becomes OrderLineRef(order.id, 0)
        let cust_snap = OrderCustomerSnapshot {
            phone: customer.contact.phone.clone(),
            company_name: customer.company.as_ref().map(|c| c.legal_name.clone()),
            ..OrderCustomerSnapshot::new(
                Some(customer.id.clone()),
                customer.segment,
                nes(&format!(
                    "{} {}",
                    customer.contact.first_name.value(),
                    customer.contact.last_name.value()
                )),
                customer.contact.email.clone(),
            )
        };
        let confirm = sf
            .submit_checkout(
                &tok,
                checkout(
                    CheckoutSource::FromCart {},
                    cust_snap,
                    customer.billing_address.clone(),
                    pickup_prague(),
                    PaymentMethod::InvoiceOnAccount,
                ),
            )
            .await
            .unwrap();
        let order_id = confirm.order.id.clone();
        let mine = OrderAccess::Mine(order_id.clone());
        let arts1 = sf.list_order_artworks(&tok, &mine).await.unwrap();

        // 4. Before acceptance (Confirmed), the customer uploads the missing artwork of line 1
        let line1_up = pdf_payload(sf, &tok, "line2-artwork.pdf", Some(1))
            .await
            .unwrap();
        let line1_art = sf
            .upload_order_line_artwork(&tok, &mine, 1, &ComponentKey::main(), line1_up)
            .await
            .unwrap();

        // 5. Staff accepts → a further new upload is blocked with OrderAlreadyAcceptedForArtwork
        bo.accept_order(&emp_tok, &order_id, Some(nes("Accepted for prepress")))
            .await
            .unwrap();
        let late_up = pdf_payload(sf, &tok, "late-upload.pdf", Some(2))
            .await
            .unwrap();
        let blocked = sf
            .upload_order_line_artwork(&tok, &mine, 1, &ComponentKey::main(), late_up)
            .await;

        // 6. Staff requests changes → the customer's re-upload succeeds even after acceptance
        bo.request_artwork_changes(&emp_tok, &line1_art.id, nes("Please outline fonts"))
            .await
            .unwrap();
        let fixed_up = pdf_payload(sf, &tok, "line2-artwork-v2.pdf", Some(1))
            .await
            .unwrap();
        let fixed_art = sf
            .reupload_order_artwork(&tok, &mine, &line1_art.id, fixed_up)
            .await
            .unwrap();

        assert_eq!(
            draft_art.owner,
            ArtworkOwner::draft(Shopper::customer(customer.id.clone()))
        );
        assert_eq!(
            draft_art.latest_revision.file.file_name.value(),
            "flyers-draft-press.pdf"
        );
        assert_eq!(
            draft_art.latest_revision.file.original.format,
            FileFormat::Pdf
        );
        assert_eq!(
            draft_art
                .latest_revision
                .file
                .preview
                .as_ref()
                .map(|p| p.format),
            Some(FileFormat::Svg)
        );
        assert_eq!(arts1.len(), 1);
        assert_eq!(arts1[0].id, draft_art.id);
        assert_eq!(
            arts1[0].owner,
            ArtworkOwner::order_line(order_id.clone(), 0)
        );
        assert_eq!(
            confirm.order.lines.first().artwork_ids,
            with_art(&draft_art.id)
        );
        assert_eq!(
            line1_art.owner,
            ArtworkOwner::order_line(order_id.clone(), 1)
        );
        assert_eq!(
            blocked.err(),
            Some(StorefrontError::OrderAlreadyAcceptedForArtwork {
                order_id: order_id.clone(),
                status: OrderStatus::Accepted {}
            })
        );
        assert_eq!(fixed_art.revision_count, 2);
        assert_eq!(
            fixed_art.latest_revision.file.file_name.value(),
            "line2-artwork-v2.pdf"
        );
    })
    .await
}

#[tokio::test]
async fn a_guest_order_opens_by_its_emailed_link_from_any_session() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let bo = &rt.backoffice;
        let emp_tok = staff_token(&rt).await;

        async fn place_guest_order(
            sf: &dyn StorefrontFacade,
            tok: &SessionToken,
            mail: &str,
        ) -> mp_storefront::CheckoutConfirmation {
            sf.submit_checkout(
                tok,
                checkout(
                    quick(flyers_cmd(500)),
                    OrderCustomerSnapshot {
                        email: email(mail),
                        ..guest_customer()
                    },
                    prague_address(),
                    pickup_prague(),
                    PaymentMethod::BankTransferQR,
                ),
            )
            .await
            .unwrap()
        }

        let checkout_tok = guest_token(sf).await;
        let confirm = place_guest_order(sf, &checkout_tok, "anna@example.com").await;
        let other = place_guest_order(sf, &checkout_tok, "someone.else@example.com").await;
        let key = confirm.order.access_key.clone().unwrap();
        let link = OrderAccess::Link(key.clone());
        // The e-mail is opened later, in a new browser: a fresh guest session holding only the link
        let tok = guest_token(sf).await;
        let opened = sf.get_order(&tok, &link).await.unwrap();
        let instr = sf
            .get_order_payment_instructions(&tok, &link)
            .await
            .unwrap();
        let payload = pdf_payload(sf, &tok, "guest-flyer.pdf", Some(2))
            .await
            .unwrap();
        let art = sf
            .upload_order_line_artwork(&tok, &link, 0, &ComponentKey::main(), payload)
            .await
            .unwrap();
        let noted = sf
            .update_order_line_production_note(
                &tok,
                &link,
                &opened.lines.first().line_id,
                Some("Matte look please".into()),
            )
            .await
            .unwrap();
        let arts = sf.list_order_artworks(&tok, &link).await.unwrap();
        // Neither a wrong key, nor the id route without an account, nor this link on another order's artwork
        let unknown = sf
            .get_order(
                &tok,
                &OrderAccess::Link(OrderAccessKey::unchecked("not-the-right-order-key")),
            )
            .await;
        let by_id = sf
            .get_order(&tok, &OrderAccess::Mine(confirm.order.id.clone()))
            .await;
        let other_up = pdf_payload(sf, &tok, "other.pdf", Some(2)).await.unwrap();
        let other_art = sf
            .upload_order_line_artwork(
                &tok,
                &OrderAccess::Link(other.order.access_key.clone().unwrap()),
                0,
                &ComponentKey::main(),
                other_up,
            )
            .await
            .unwrap();
        let cross_up = pdf_payload(sf, &tok, "cross.pdf", Some(2)).await.unwrap();
        let cross = sf
            .reupload_order_artwork(&tok, &link, &other_art.id, cross_up)
            .await;
        // Prepress asks for a new file after acceptance: the guest revises it through the link
        bo.accept_order(&emp_tok, &confirm.order.id, None)
            .await
            .unwrap();
        let late_up = pdf_payload(sf, &tok, "late.pdf", Some(2)).await.unwrap();
        let late = sf
            .upload_order_line_artwork(&tok, &link, 0, &ComponentKey::main(), late_up)
            .await;
        bo.request_artwork_changes(&emp_tok, &art.id, nes("Please add 3 mm bleed"))
            .await
            .unwrap();
        let fixed_up = pdf_payload(sf, &tok, "guest-flyer-v2.pdf", Some(2))
            .await
            .unwrap();
        let fixed = sf
            .reupload_order_artwork(&tok, &link, &art.id, fixed_up)
            .await
            .unwrap();
        // A customer signing in with the same e-mail does not get the guest order into their history
        let signed_in = sign_in(sf, "jan@printshoppro.cz", &demo_pass()).await;
        let history = sf.list_my_orders(signed_in.token()).await.unwrap();
        let via_link = sf.get_order(signed_in.token(), &link).await.unwrap();

        assert!(opened.id == confirm.order.id && opened.access_key.as_ref() == Some(&key));
        assert!(other.order.access_key.as_ref().is_some_and(|k| *k != key));
        assert!(match &instr {
            PaymentInstructions::BankTransferQR { amount, .. } =>
                *amount == opened.totals.grand_total_gross,
            _ => false,
        });
        assert_eq!(art.owner, ArtworkOwner::order_line(opened.id.clone(), 0));
        assert_eq!(
            noted.lines.first().production_note.as_deref(),
            Some("Matte look please")
        );
        assert_eq!(
            noted.status_history.last().unwrap().actor,
            OrderActor::Customer {
                customer_id: None,
                name: guest_customer().full_name
            }
        );
        assert_eq!(
            arts.iter().map(|a| a.id.clone()).collect::<Vec<_>>(),
            vec![art.id.clone()]
        );
        assert_eq!(
            unknown.err(),
            Some(StorefrontError::OrderFailure {
                error: OrderError::OrderLinkNotFound {}
            })
        );
        assert_eq!(by_id.err(), Some(StorefrontError::NotACustomerSession {}));
        assert_eq!(
            cross.err(),
            Some(StorefrontError::OrderNotOwned {
                order_id: opened.id.clone()
            })
        );
        assert_eq!(
            late.err(),
            Some(StorefrontError::OrderAlreadyAcceptedForArtwork {
                order_id: opened.id.clone(),
                status: OrderStatus::Accepted {}
            })
        );
        assert!(
            fixed.revision_count == 2
                && fixed.latest_revision.file.file_name.value() == "guest-flyer-v2.pdf"
        );
        assert!(!history.iter().any(|o| o.id == opened.id));
        assert_eq!(via_link.id, opened.id);
    })
    .await
}

#[tokio::test]
async fn a_signed_in_customer_can_link_a_guest_order_to_their_account_via_its_private_link() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let checkout_tok = guest_token(sf).await;
        let confirm = sf
            .submit_checkout(
                &checkout_tok,
                checkout(
                    quick(flyers_cmd(500)),
                    OrderCustomerSnapshot {
                        email: email("guest.claim@example.com"),
                        ..guest_customer()
                    },
                    prague_address(),
                    pickup_prague(),
                    PaymentMethod::BankTransferQR,
                ),
            )
            .await
            .unwrap();
        let key = confirm.order.access_key.clone().unwrap();
        // A guest session cannot link an order without signing in first
        let as_guest = sf.link_guest_order_to_account(&checkout_tok, &key).await;
        let signed_in = sign_in(sf, "jan@printshoppro.cz", &demo_pass()).await;
        let cust_tok = signed_in.token().clone();
        let cust_id = signed_in.customer.clone().unwrap().id;
        // An unknown key fails cleanly
        let unknown = sf
            .link_guest_order_to_account(
                &cust_tok,
                &OrderAccessKey::unchecked("not-a-real-order-key"),
            )
            .await;
        // Linking attaches the order to the signed-in account and revokes the bearer link
        let linked = sf
            .link_guest_order_to_account(&cust_tok, &key)
            .await
            .unwrap();
        let my_orders = sf.list_my_orders(&cust_tok).await.unwrap();
        let as_mine = sf
            .get_order(&cust_tok, &OrderAccess::Mine(confirm.order.id.clone()))
            .await
            .unwrap();
        let after_link = sf
            .get_order(&cust_tok, &OrderAccess::Link(key.clone()))
            .await;
        let claim_again = sf.link_guest_order_to_account(&cust_tok, &key).await;

        let link_not_found = Some(StorefrontError::OrderFailure {
            error: OrderError::OrderLinkNotFound {},
        });
        assert_eq!(
            as_guest.err(),
            Some(StorefrontError::NotACustomerSession {})
        );
        assert_eq!(unknown.err(), link_not_found);
        assert_eq!(linked.id, confirm.order.id);
        assert_eq!(linked.customer.customer_id, Some(cust_id));
        assert!(linked.access_key.is_none());
        assert!(my_orders.iter().any(|o| o.id == confirm.order.id));
        assert_eq!(as_mine.id, confirm.order.id);
        assert_eq!(after_link.err(), link_not_found);
        assert_eq!(claim_again.err(), link_not_found);
    })
    .await
}

#[tokio::test]
async fn line_production_instructions_flow_from_cart_to_order_stay_editable_until_acceptance_then_lock()
 {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let bo = &rt.backoffice;
        let auth = sign_in(sf, "jan@printshoppro.cz", &demo_pass()).await;
        let tok = auth.token().clone();
        let customer = auth.customer.clone().unwrap();
        let emp_tok = staff_token(&rt).await;
        let added = sf
            .add_configured_product_to_cart(
                &tok,
                &flyers_cmd(500),
                Currency::CZK,
                ManufacturingSpeed::Standard,
                Quantity::ONE,
                &no_art(),
                Some("  Logo side is the front  "),
            )
            .await
            .unwrap();
        let line_id = added.lines[0].line_id.clone();
        let blanked = sf
            .update_cart_line_configuration(
                &tok,
                &line_id,
                &flyers_cmd(500),
                Currency::CZK,
                ManufacturingSpeed::Standard,
                &no_art(),
                Some("   "),
            )
            .await
            .unwrap();
        let edited = sf
            .update_cart_line_configuration(
                &tok,
                &line_id,
                &flyers_cmd(500),
                Currency::CZK,
                ManufacturingSpeed::Standard,
                &no_art(),
                Some("Match Pantone 286 C"),
            )
            .await
            .unwrap();

        let cust_snap = OrderCustomerSnapshot::new(
            Some(customer.id.clone()),
            customer.segment,
            nes(&format!(
                "{} {}",
                customer.contact.first_name.value(),
                customer.contact.last_name.value()
            )),
            customer.contact.email.clone(),
        );
        let confirm = sf
            .submit_checkout(
                &tok,
                checkout(
                    CheckoutSource::FromCart {},
                    cust_snap,
                    customer.billing_address.clone(),
                    pickup_prague(),
                    PaymentMethod::InvoiceOnAccount,
                ),
            )
            .await
            .unwrap();
        let order_id = confirm.order.id.clone();
        let order_line = confirm.order.lines.first().line_id.clone();
        let mine = OrderAccess::Mine(order_id.clone());
        let updated = sf
            .update_order_line_production_note(
                &tok,
                &mine,
                &order_line,
                Some("Match Pantone 286 C, cut tight to trim".into()),
            )
            .await
            .unwrap();
        let staff_sees = bo.get_order(&emp_tok, &order_id).await.unwrap();
        bo.accept_order(&emp_tok, &order_id, None).await.unwrap();
        let locked = sf
            .update_order_line_production_note(&tok, &mine, &order_line, Some("Too late".into()))
            .await;

        assert_eq!(
            added.lines[0].production_note.as_deref(),
            Some("Logo side is the front")
        );
        assert!(blanked.lines[0].production_note.is_none());
        assert_eq!(
            edited.lines[0].production_note.as_deref(),
            Some("Match Pantone 286 C")
        );
        assert_eq!(
            confirm.order.lines.first().production_note.as_deref(),
            Some("Match Pantone 286 C")
        );
        assert_eq!(
            updated.lines.first().production_note.as_deref(),
            Some("Match Pantone 286 C, cut tight to trim")
        );
        assert!(updated.status_history.iter().any(|e| {
            e.note
                .as_deref()
                .is_some_and(|n| n.starts_with("Production instructions updated"))
        }));
        assert_eq!(
            staff_sees.lines.first().production_note,
            updated.lines.first().production_note
        );
        assert_eq!(
            locked.err(),
            Some(StorefrontError::OrderFailure {
                error: OrderError::ProductionNoteLocked {
                    order_id: order_id.clone(),
                    status: OrderStatus::Accepted {}
                }
            })
        );
    })
    .await
}

#[tokio::test]
async fn the_full_product_configuration_is_frozen_on_cart_and_order_lines() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let catalog = mp_seed::catalog();
        let preset = catalog.categories[&mp_seed::ids::booklets()]
            .presets
            .iter()
            .find(|p| p.id == PresetId::unchecked("preset-booklet-a4-saddle"))
            .unwrap()
            .clone();
        let cmd = preset_to_configure_cmd(
            ConfigurationId::unchecked("cfg-booklet-full-spec"),
            mp_seed::ids::booklets(),
            &preset,
            Some(ProductSpecs {
                orientation: Some(Orientation::Landscape),
                bleed: Some(NonNegativeMm::unchecked_int(2)),
                ..preset.default_specs.clone()
            }),
        );
        let guest = guest_token(sf).await;
        let other = guest_token(sf).await;
        let added = add_to_cart(sf, &guest, &cmd, &no_art()).await.unwrap();
        let defaulted = add_to_cart(sf, &other, &flyers_cmd(500), &no_art())
            .await
            .unwrap();
        let confirm = sf
            .submit_checkout(
                &guest,
                checkout(
                    CheckoutSource::FromCart {},
                    OrderCustomerSnapshot::new(
                        None,
                        CustomerSegment::Individual,
                        nes("Eva Spec"),
                        email("eva.spec@email.cz"),
                    ),
                    addr("Korunní 1", "Praha", "12000", "CZ"),
                    pickup_prague(),
                    PaymentMethod::BankTransferQR,
                ),
            )
            .await
            .unwrap();

        let cart_product = added.lines[0].product.clone();
        let specs = &cart_product.specs;
        assert_eq!(
            specs.dimensions,
            product_spec_snapshot::Dimensions::Flat2D {
                size: Dimension2D::a4()
            }
        );
        assert_eq!(
            specs.orientation,
            Some(product_spec_snapshot::Orientation::Landscape)
        );
        assert_eq!(specs.bleed, NonNegativeMm::unchecked_int(2));
        assert_eq!(
            specs.binding,
            Some(product_spec_snapshot::Binding {
                method: product_spec_snapshot::BindingMethod::SaddleStitch,
                total_pages: 16,
                self_cover: false
            })
        );
        assert_eq!(
            specs.delivery_format,
            product_spec_snapshot::DeliveryFormat::CutSingles {}
        );
        let cover_finish = &cart_product.component(&ComponentKey::cover()).finishes;
        assert_eq!(
            cover_finish
                .iter()
                .map(|f| (f.finish_id.clone(), f.finish_type.clone(), f.side))
                .collect::<Vec<_>>(),
            vec![(
                mp_seed::ids::matte_lamination(),
                "Lamination".to_string(),
                Some(finish_snapshot::Side::Front)
            )]
        );
        // Artwork expectations follow the ordered binding: 16 pp minus a separate 4-page cover
        assert_eq!(
            cart_product.expected_artwork_pages(&ComponentKey::body()),
            12
        );
        assert_eq!(
            cart_product.expected_artwork_pages(&ComponentKey::cover()),
            2
        );
        // No bleed chosen: the digital-print default (3 mm) is frozen
        assert_eq!(
            defaulted.lines[0].product.specs.bleed,
            NonNegativeMm::unchecked_int(3)
        );
        // The order line keeps exactly what the cart line froze
        assert_eq!(confirm.order.lines.first().product, cart_product);
    })
    .await
}

#[tokio::test]
async fn storefront_currency_conversion_computes_eur_quotes_from_the_czk_pricelist() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let facade = &*rt.storefront;
        let rate_czk_eur = facade
            .get_exchange_rate(Currency::CZK, Currency::EUR)
            .await
            .unwrap();
        let rate_eur_czk = facade
            .get_exchange_rate(Currency::EUR, Currency::CZK)
            .await
            .unwrap();
        let unsupported = facade.get_exchange_rate(Currency::CZK, Currency::GBP).await;
        let quote = async |currency| {
            facade
                .configure_and_quote(
                    &flyers_cmd(500),
                    currency,
                    ManufacturingSpeed::Standard,
                    None,
                    None,
                    Language::En,
                )
                .await
                .unwrap()
        };
        let czk_quote = quote(Currency::CZK).await;
        let eur_quote = quote(Currency::EUR).await;
        // A custom adapter (e.g. a future external rate provider returning 1 EUR = 20 CZK)
        let custom = CurrencyConversionService::new(std::sync::Arc::new(
            HardcodedExchangeRates::new(dec!(20.00)),
        ));
        let custom_eur = custom
            .convert_quote_result(czk_quote.clone(), Currency::EUR)
            .await
            .unwrap();

        assert_eq!(rate_czk_eur.rate, dec!(0.04));
        assert_eq!(rate_eur_czk.rate, dec!(25.00));
        assert_eq!(
            unsupported.err(),
            Some(StorefrontError::UnsupportedCurrencyConversion {
                from: Currency::CZK,
                to: Currency::GBP
            })
        );
        let czk = &czk_quote.pricing.effective_quote;
        let eur = &eur_quote.pricing.effective_quote;
        assert_eq!(czk.currency, Currency::CZK);
        assert_eq!(eur.currency, Currency::EUR);
        assert_eq!(eur.net_total, (czk.net_total * rate_czk_eur.rate).rounded());
        assert_eq!(
            eur.gross_total,
            (eur.net_total + eur.tax.tax_amount).rounded()
        );
        assert_eq!(
            eur_quote.localized_breakdown.len(),
            czk_quote.localized_breakdown.len()
        );
        assert_eq!(
            eur_quote.localized_breakdown[0].total,
            (czk_quote.localized_breakdown[0].total * rate_czk_eur.rate).rounded()
        );
        assert_eq!(custom_eur.pricing.effective_quote.currency, Currency::EUR);
        assert_eq!(
            custom_eur.pricing.effective_quote.net_total,
            (czk.net_total * dec!(0.05)).rounded()
        );
    })
    .await
}

#[tokio::test]
async fn quantity_and_speed_price_matrix_volume_breaks_speed_tiers_b2b_discounts_and_eur() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let facade = &*rt.storefront;
        let tiers = PriceMatrixTiers::for_anchor(250);
        let czk = facade
            .quote_price_matrix(&flyers_cmd(250), &tiers, Currency::CZK, None, None)
            .await
            .unwrap();
        let eur = facade
            .quote_price_matrix(&flyers_cmd(250), &tiers, Currency::EUR, None, None)
            .await
            .unwrap();
        let ref500 = facade
            .configure_and_quote(
                &flyers_cmd(500),
                Currency::CZK,
                ManufacturingSpeed::Standard,
                None,
                None,
                Language::En,
            )
            .await
            .unwrap();
        let auth = sign_in(facade, "jan@printshoppro.cz", &nes("demo1234")).await;
        let b2b = facade
            .quote_price_matrix(
                &flyers_cmd(250),
                &tiers,
                Currency::CZK,
                Some(auth.token()),
                None,
            )
            .await
            .unwrap();

        let values = |qs: &[Quantity]| qs.iter().map(|q| q.value()).collect::<Vec<_>>();
        assert_eq!(values(&tiers), vec![100, 250, 500, 1000, 2500]);
        assert_eq!(
            values(&PriceMatrixTiers::for_anchor(1)),
            vec![1, 2, 5, 10, 25]
        );
        assert_eq!(czk.currency, Currency::CZK);
        assert_eq!(
            czk.speeds,
            vec![
                ManufacturingSpeed::Economy,
                ManufacturingSpeed::Standard,
                ManufacturingSpeed::Express
            ]
        );
        assert_eq!(
            czk.rows
                .iter()
                .map(|r| r.quantity.value())
                .collect::<Vec<_>>(),
            vec![100, 250, 500, 1000, 2500]
        );
        // The baseline row has no savings badge; the largest tier saves per piece vs the smallest
        assert!(czk.rows[0].savings_vs_smallest_percent.is_none());
        assert!(
            czk.rows
                .last()
                .unwrap()
                .savings_vs_smallest_percent
                .is_some_and(|p| p > Decimal::ZERO)
        );
        // The unit net price decreases from the smallest to the largest tier on Standard speed
        let cell = |m: &mp_storefront::PriceMatrix, qty: i32, speed: ManufacturingSpeed| {
            m.rows
                .iter()
                .find(|r| r.quantity.value() == qty)
                .unwrap()
                .cells
                .iter()
                .find(|c| c.speed == speed)
                .unwrap()
                .clone()
        };
        let std_units: Vec<Decimal> = czk
            .rows
            .iter()
            .filter_map(|r| {
                r.cells
                    .iter()
                    .find(|c| c.speed == ManufacturingSpeed::Standard)
            })
            .map(|c| c.unit_net.value())
            .collect();
        assert_eq!(std_units.len(), 5);
        assert!(std_units[0] > std_units[4]);
        // Economy <= Standard <= Express for the 500 row; the Standard cell matches configure_and_quote
        let eco500 = cell(&czk, 500, ManufacturingSpeed::Economy);
        let std500 = cell(&czk, 500, ManufacturingSpeed::Standard);
        let exp500 = cell(&czk, 500, ManufacturingSpeed::Express);
        assert!(eco500.net_total.value() <= std500.net_total.value());
        assert!(std500.net_total.value() <= exp500.net_total.value());
        assert_eq!(std500.net_total, ref500.pricing.effective_quote.net_total);
        assert_eq!(
            std500.gross_total,
            ref500.pricing.effective_quote.gross_total
        );
        // EUR conversion
        assert_eq!(eur.currency, Currency::EUR);
        assert!(
            cell(&eur, 500, ManufacturingSpeed::Standard)
                .net_total
                .value()
                < std500.net_total.value()
        );
        // A signed-in B2B customer gets lower prices
        assert!(
            cell(&b2b, 500, ManufacturingSpeed::Standard)
                .net_total
                .value()
                < std500.net_total.value()
        );
    })
    .await
}

#[tokio::test]
async fn draft_artwork_belongs_to_the_sessions_shopper_other_sessions_cannot_delete_attach_or_buy_it()
 {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        async fn upload(
            sf: &dyn StorefrontFacade,
            tok: &SessionToken,
        ) -> Result<mp_artwork::ArtworkSubmissionView, StorefrontError> {
            let payload = pdf_payload(sf, tok, "flyer.pdf", Some(2)).await?;
            sf.upload_draft_artwork(
                tok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                payload,
            )
            .await
        }

        let owner = sf.start_session().await;
        let thief = guest_token(sf).await;
        let art = upload(sf, owner.token()).await.unwrap();
        let second = upload(sf, owner.token()).await.unwrap();
        let no_session = upload(sf, &SessionToken::unchecked("forged-token")).await;
        let foreign_del = sf.delete_draft_artwork(&thief, &art.id).await;
        let foreign_add = add_to_cart(sf, &thief, &flyers_cmd(500), &with_art(&art.id)).await;
        let unknown_id = add_to_cart(
            sf,
            owner.token(),
            &flyers_cmd(500),
            &with_art(&ArtworkId::unchecked("art-999999")),
        )
        .await;
        let quick_item = QuickOrderItem {
            artwork_ids: with_art(&art.id),
            ..QuickOrderItem::new(flyers_cmd(500), Currency::CZK)
        };
        let foreign_buy = sf
            .submit_checkout(
                &thief,
                checkout(
                    CheckoutSource::QuickSingleLine { item: quick_item },
                    guest_customer(),
                    prague_address(),
                    pickup_prague(),
                    PaymentMethod::BankTransferQR,
                ),
            )
            .await;
        let still_draft = rt.artwork.get_by_id(&art.id).await.unwrap();
        let own_add = add_to_cart(sf, owner.token(), &flyers_cmd(500), &with_art(&art.id))
            .await
            .unwrap();
        let own_del = sf.delete_draft_artwork(owner.token(), &second.id).await;

        let owner_shopper = match &owner.session.subject {
            SessionSubject::Guest { guest_id } => Shopper::guest(guest_id.clone()),
            other => panic!("expected a guest session, got {other:?}"),
        };
        let not_owned = |id: &ArtworkId| {
            Some(StorefrontError::DraftArtworkNotOwned {
                artwork_id: id.clone(),
            })
        };
        assert_eq!(
            no_session.err(),
            Some(StorefrontError::IdentityFailure {
                error: IdentityError::SessionNotFound {}
            })
        );
        assert_eq!(foreign_del.err(), not_owned(&art.id));
        assert_eq!(foreign_add.err(), not_owned(&art.id));
        assert_eq!(
            unknown_id.err(),
            not_owned(&ArtworkId::unchecked("art-999999"))
        );
        assert_eq!(foreign_buy.err(), not_owned(&art.id));
        assert_eq!(still_draft.owner, ArtworkOwner::draft(owner_shopper));
        assert!(
            own_add
                .lines
                .iter()
                .any(|l| l.artwork_ids.get(&ComponentKey::main()) == Some(&art.id))
        );
        assert_eq!(own_del, Ok(()));
    })
    .await
}

#[tokio::test]
async fn staged_uploads_stream_verified_are_claimed_once_by_their_owner_only_and_bad_files_are_refused()
 {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        fn failure<A>(r: &Result<A, StorefrontError>) -> Option<ArtworkError> {
            match r {
                Err(StorefrontError::ArtworkFailure { error }) => Some(error.clone()),
                _ => None,
            }
        }
        async fn claim(
            sf: &dyn StorefrontFacade,
            tok: &SessionToken,
            file: FileUpload,
        ) -> Result<mp_artwork::ArtworkSubmissionView, StorefrontError> {
            sf.upload_draft_artwork(
                tok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                ArtworkUploadPayload {
                    page_count: Some(2),
                    ..ArtworkUploadPayload::new(file)
                },
            )
            .await
        }
        let policy = ArtworkStoragePolicy::default();
        let name = nes("flyer.pdf");
        let one = ByteSize::bytes(1);

        let owner = sf.start_session().await;
        let otok = owner.token().clone();
        let thief = guest_token(sf).await;
        let b2b = sign_in(sf, "jan@printshoppro.cz", &demo_pass()).await;
        let ticket = sf
            .begin_upload(
                &otok,
                UploadPurpose::Original,
                name.clone(),
                size_of(&pdf()),
            )
            .await
            .unwrap();
        // Someone else's upload looks missing, both when sending its bytes and when claiming it
        let foreign_put = sf
            .receive_upload(&thief, &ticket.id, PartNumber::FIRST, stream_of(pdf()))
            .await;
        let unsent = claim(sf, &otok, FileUpload::new(ticket.id.clone())).await;
        let received = send_parts(&ticket, &pdf(), async |part, body| {
            sf.receive_upload(&otok, &ticket.id, part, body).await
        })
        .await
        .unwrap();
        let resent = sf
            .receive_upload(&otok, &ticket.id, PartNumber::FIRST, stream_of(pdf()))
            .await;
        let foreign_use = claim(sf, &thief, FileUpload::new(ticket.id.clone())).await;
        let art = claim(sf, &otok, FileUpload::new(ticket.id.clone()))
            .await
            .unwrap();
        let twice = claim(sf, &otok, FileUpload::new(ticket.id.clone())).await;
        let stored = match rt
            .blobs
            .open(&art.latest_revision.file.original.key)
            .await
            .unwrap()
        {
            Some(c) => Some(collect(c.body).await.unwrap().to_vec()),
            None => None,
        };
        // Refused bytes: wrong format, fewer bytes than announced; refused announcements: over the limits
        let html_up = sf
            .begin_upload(
                &otok,
                UploadPurpose::Original,
                name.clone(),
                size_of(&html()),
            )
            .await
            .unwrap();
        let html_put = sf
            .receive_upload(&otok, &html_up.id, PartNumber::FIRST, stream_of(html()))
            .await;
        let short_up = sf
            .begin_upload(
                &otok,
                UploadPurpose::Original,
                name.clone(),
                ByteSize::from_bytes(pdf().len() as i64 + 10),
            )
            .await
            .unwrap();
        let short_put = sf
            .receive_upload(&otok, &short_up.id, PartNumber::FIRST, stream_of(pdf()))
            .await;
        let retried = sf
            .receive_upload(&otok, &html_up.id, PartNumber::FIRST, stream_of(html()))
            .await;
        let over_guest = sf
            .begin_upload(
                &otok,
                UploadPurpose::Original,
                name.clone(),
                policy.standard.max_file_bytes + one,
            )
            .await;
        let over_b2b = sf
            .begin_upload(
                b2b.token(),
                UploadPurpose::Original,
                name.clone(),
                policy.standard.max_file_bytes + one,
            )
            .await
            .unwrap();
        let big_preview = sf
            .begin_upload(
                &otok,
                UploadPurpose::Preview,
                name.clone(),
                policy.max_preview_bytes + one,
            )
            .await;
        // An original announced as a preview cannot be claimed as the original
        let as_preview = stage(sf, &otok, &svg_preview(), UploadPurpose::Preview, "p.svg")
            .await
            .unwrap();
        let mismatch = claim(sf, &otok, FileUpload::new(as_preview.clone())).await;

        assert_eq!(
            ticket.target,
            UploadTarget::ThroughApi {
                part_size: policy.upload_part_size
            }
        );
        assert_eq!(ticket.size, size_of(&pdf()));
        assert_eq!(
            failure(&foreign_put),
            Some(ArtworkError::UploadNotFound {
                id: ticket.id.clone()
            })
        );
        assert_eq!(
            failure(&unsent),
            Some(ArtworkError::UploadNotReceived {
                id: ticket.id.clone()
            })
        );
        assert_eq!(received.content.format, FileFormat::Pdf);
        assert_eq!(received.content.sha256, Sha256::digest(&pdf()));
        // The (only, so last) part sent again after completion: the same answer, as if its response was lost
        assert_eq!(
            resent,
            Ok(UploadProgress::Complete {
                upload: received.clone()
            })
        );
        assert_eq!(
            failure(&foreign_use),
            Some(ArtworkError::UploadNotFound {
                id: ticket.id.clone()
            })
        );
        assert_eq!(art.latest_revision.file.file_name, name);
        assert_eq!(
            art.latest_revision.file.original,
            StoredFile {
                key: art.latest_revision.file.original.key.clone(),
                format: FileFormat::Pdf,
                size: received.content.size,
                sha256: received.content.sha256.clone(),
            }
        );
        assert_eq!(
            failure(&twice),
            Some(ArtworkError::UploadNotFound {
                id: ticket.id.clone()
            })
        );
        assert_eq!(stored, Some(pdf()));
        assert!(matches!(
            failure(&html_put),
            Some(ArtworkError::FileRejected {
                reason: ContentRejection::UnsupportedFormat { detected: None, .. }
            })
        ));
        // A refused upload may be retried
        assert!(matches!(
            failure(&retried),
            Some(ArtworkError::FileRejected { .. })
        ));
        assert!(match failure(&short_put) {
            Some(ArtworkError::FileRejected {
                reason: ContentRejection::SizeMismatch { received, .. },
            }) => received == size_of(&pdf()),
            _ => false,
        });
        assert_eq!(
            failure(&over_guest),
            Some(ArtworkError::FileTooLarge {
                size: policy.standard.max_file_bytes + one,
                max: policy.standard.max_file_bytes
            })
        );
        assert!(
            b2b.customer.as_ref().is_some_and(|c| c.is_active_b2b())
                && over_b2b.size == policy.standard.max_file_bytes + one
        );
        assert_eq!(
            failure(&big_preview),
            Some(ArtworkError::FileTooLarge {
                size: policy.max_preview_bytes + one,
                max: policy.max_preview_bytes
            })
        );
        assert_eq!(
            failure(&mismatch),
            Some(ArtworkError::UploadPurposeMismatch {
                id: as_preview,
                expected: UploadPurpose::Original
            })
        );
    })
    .await
}

#[tokio::test]
async fn a_cart_line_reopens_as_its_exact_configuration_and_is_edited_in_place() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let arts = &rt.artwork;
        let session = sf.start_session().await;
        let tok = session.token().clone();
        let payload = pdf_payload(sf, &tok, "flyer.pdf", Some(2)).await.unwrap();
        let first = sf
            .upload_draft_artwork(
                &tok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                payload,
            )
            .await
            .unwrap();
        let other = add_to_cart(sf, &tok, &flyers_cmd(250), &no_art())
            .await
            .unwrap();
        let added = sf
            .add_configured_product_to_cart(
                &tok,
                &flyers_cmd(500),
                Currency::CZK,
                ManufacturingSpeed::Express,
                Quantity::unchecked(2),
                &with_art(&first.id),
                Some("logo side first"),
            )
            .await
            .unwrap();
        let line = added.lines.last().unwrap().clone();
        let config = sf
            .get_cart_line_configuration(&tok, &line.line_id)
            .await
            .unwrap();
        let reopened = rt.catalog.configure(&config.cmd).await.unwrap();
        // The configurator re-opening the line lets go of its artwork without deleting it
        sf.delete_draft_artwork(&tok, &first.id).await.unwrap();
        let kept = arts.get_by_id(&first.id).await;
        let payload2 = pdf_payload(sf, &tok, "flyer.pdf", Some(2)).await.unwrap();
        let second = sf
            .upload_draft_artwork(
                &tok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                payload2,
            )
            .await
            .unwrap();
        let edited = sf
            .update_cart_line_configuration(
                &tok,
                &line.line_id,
                &flyers_cmd(1000),
                Currency::CZK,
                ManufacturingSpeed::Standard,
                &with_art(&second.id),
                Some("new note"),
            )
            .await
            .unwrap();
        let replaced = arts.get_by_id(&first.id).await;
        let missing = sf
            .get_cart_line_configuration(&tok, &OrderLineId::unchecked("line-missing"))
            .await;

        assert_eq!(config.line_id, line.line_id);
        assert!(config.cmd.specs.bleed.is_none()); // the default bleed is not pinned
        assert_eq!(to_product_snapshot(&reopened.product, None), line.product);
        assert!(
            config.speed == ManufacturingSpeed::Express && config.copies == Quantity::unchecked(2)
        );
        assert_eq!(
            config
                .artworks
                .get(&ComponentKey::main())
                .map(|a| a.id.clone()),
            Some(first.id.clone())
        );
        assert_eq!(config.production_note.as_deref(), Some("logo side first"));
        assert!(kept.is_ok());

        let edited_line = edited
            .lines
            .iter()
            .find(|l| l.line_id == line.line_id)
            .unwrap();
        // the same line, in the same position
        assert_eq!(
            edited
                .lines
                .iter()
                .map(|l| l.line_id.clone())
                .collect::<Vec<_>>(),
            added
                .lines
                .iter()
                .map(|l| l.line_id.clone())
                .collect::<Vec<_>>()
        );
        assert_eq!(edited_line.run_quantity, Quantity::unchecked(1000));
        assert_eq!(edited_line.speed, ManufacturingSpeed::Standard);
        assert_eq!(edited_line.copies, Quantity::unchecked(2));
        assert_ne!(edited_line.price.net_amount, line.price.net_amount);
        assert_eq!(edited_line.artwork_ids, with_art(&second.id));
        assert_eq!(edited_line.production_note.as_deref(), Some("new note"));
        assert_eq!(edited.lines[0], other.lines[0]);
        assert!(replaced.is_err());
        assert_eq!(
            missing.err(),
            Some(StorefrontError::OrderFailure {
                error: OrderError::CartLineNotFound {
                    line_id: OrderLineId::unchecked("line-missing")
                }
            })
        );
    })
    .await
}

#[tokio::test]
async fn a_line_copied_as_an_alternative_gets_its_own_copy_of_the_artwork() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let arts = &rt.artwork;
        let session = sf.start_session().await;
        let tok = session.token().clone();
        let payload = pdf_payload(sf, &tok, "flyer.pdf", Some(2)).await.unwrap();
        let art = sf
            .upload_draft_artwork(
                &tok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                payload,
            )
            .await
            .unwrap();
        let original = add_to_cart(sf, &tok, &flyers_cmd(500), &with_art(&art.id))
            .await
            .unwrap();
        let config = sf
            .get_cart_line_configuration(&tok, &original.lines[0].line_id)
            .await
            .unwrap();
        let mut copy_cmd = config.cmd.clone();
        copy_cmd.specs.quantity = Quantity::unchecked(1000);
        let config_arts: BTreeMap<ComponentKey, ArtworkId> = config
            .artworks
            .iter()
            .map(|(k, v)| (k.clone(), v.id.clone()))
            .collect();
        let copied = add_to_cart(sf, &tok, &copy_cmd, &config_arts)
            .await
            .unwrap();
        let copy_art = copied.lines.last().unwrap().artwork_ids[&ComponentKey::main()].clone();
        let copy_view = arts.get_by_id(&copy_art).await.unwrap();
        let placed = sf
            .submit_checkout(
                &tok,
                checkout(
                    CheckoutSource::FromCart {},
                    guest_customer(),
                    prague_address(),
                    pickup_prague(),
                    PaymentMethod::BankTransferQR,
                ),
            )
            .await
            .unwrap();
        let claimed_a = arts.get_by_id(&art.id).await.unwrap();
        let claimed_b = arts.get_by_id(&copy_art).await.unwrap();

        assert_eq!(copied.lines.len(), 2);
        assert_ne!(copy_art, art.id);
        assert!(copy_view.component_key == ComponentKey::main() && copy_view.owner == art.owner);
        assert_eq!(copied.lines[0].artwork_ids[&ComponentKey::main()], art.id);
        assert_eq!(
            claimed_a.owner,
            ArtworkOwner::order_line(placed.order.id.clone(), 0)
        );
        assert_eq!(
            claimed_b.owner,
            ArtworkOwner::order_line(placed.order.id.clone(), 1)
        );
    })
    .await
}

#[tokio::test]
async fn signing_in_carries_the_guests_cart_drafts_and_uploads_over_failed_sign_in_keeps_the_guest_sign_out_starts_a_new_guest()
 {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let guest = sf.start_session().await;
        let gtok = guest.token().clone();
        let payload = pdf_payload(sf, &gtok, "flyer.pdf", Some(2)).await.unwrap();
        let art = sf
            .upload_draft_artwork(
                &gtok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                payload.clone(),
            )
            .await
            .unwrap();
        let guest_cart = add_to_cart(sf, &gtok, &flyers_cmd(250), &no_art())
            .await
            .unwrap();
        let pending = stage_pdf(sf, &gtok, "flyer.pdf").await.unwrap();
        let bad_login = sf
            .login_with_password(&gtok, &email("jan@printshoppro.cz"), &nes("wrong"))
            .await;
        let still_mine = sf.current_session(&gtok).await.unwrap();
        let signed_in = sf
            .login_with_password(&gtok, &email("jan@printshoppro.cz"), &demo_pass())
            .await
            .unwrap();
        let auth = signed_in.session.clone();
        let atok = auth.token().clone();
        let moved = rt.artwork.get_by_id(&art.id).await.unwrap();
        let claimed = sf
            .upload_draft_artwork(
                &atok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                ArtworkUploadPayload {
                    page_count: Some(2),
                    ..ArtworkUploadPayload::new(FileUpload::new(pending))
                },
            )
            .await
            .unwrap();
        let added = add_to_cart(sf, &atok, &flyers_cmd(500), &with_art(&art.id))
            .await
            .unwrap();
        let old_token = sf
            .upload_draft_artwork(
                &gtok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                payload,
            )
            .await;
        let signed_out = sf.logout(&atok).await;
        let after_out = sf.current_session(&atok).await;
        let new_guest = sf.get_cart(signed_out.token()).await.unwrap();

        let customer_id = auth.customer.as_ref().map(|c| c.id.clone()).unwrap();
        assert!(bad_login.is_err());
        assert_eq!(still_mine.token(), &gtok);
        assert!(atok != gtok && auth.is_signed_in());
        assert_eq!(
            moved.owner,
            ArtworkOwner::draft(Shopper::customer(customer_id.clone()))
        );
        assert_eq!(
            claimed.owner,
            ArtworkOwner::draft(Shopper::customer(customer_id.clone()))
        );
        assert_eq!(added.owner, Shopper::customer(customer_id));
        let mut expected_ids: Vec<_> = guest_cart.lines.iter().map(|l| l.line_id.clone()).collect();
        expected_ids.push(added.lines.last().unwrap().line_id.clone());
        assert_eq!(
            added
                .lines
                .iter()
                .map(|l| l.line_id.clone())
                .collect::<Vec<_>>(),
            expected_ids
        );
        assert_eq!(
            added
                .lines
                .last()
                .unwrap()
                .artwork_ids
                .get(&ComponentKey::main()),
            Some(&art.id)
        );
        assert_eq!(
            old_token.err(),
            Some(StorefrontError::IdentityFailure {
                error: IdentityError::SessionNotFound {}
            })
        );
        assert!(!signed_out.is_signed_in() && signed_out.token() != &atok);
        assert_eq!(
            after_out.err(),
            Some(StorefrontError::IdentityFailure {
                error: IdentityError::SessionNotFound {}
            })
        );
        assert!(signed_in.dropped_cart_lines.is_empty());
        assert!(new_guest.is_none());
    })
    .await
}

#[tokio::test]
async fn order_line_revisions_are_capped_per_customer_tier_and_a_capped_upload_is_left_staged() {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let auth = sign_in(sf, "jan@printshoppro.cz", &demo_pass()).await;
        let tok = auth.token().clone();
        let is_b2b = auth.customer.as_ref().is_some_and(|c| c.is_active_b2b());
        let limit = ArtworkStoragePolicy::default()
            .b2b
            .max_revisions_per_artwork;
        let confirm = sf
            .submit_checkout(
                &tok,
                checkout(
                    quick(flyers_cmd(500)),
                    OrderCustomerSnapshot {
                        customer_id: auth.customer.as_ref().map(|c| c.id.clone()),
                        ..guest_customer()
                    },
                    prague_address(),
                    pickup_prague(),
                    PaymentMethod::BankTransferQR,
                ),
            )
            .await
            .unwrap();
        let mine = OrderAccess::Mine(confirm.order.id.clone());
        let revision = async || pdf_payload(sf, &tok, "rev.pdf", Some(2)).await.unwrap();
        let first = sf
            .upload_order_line_artwork(&tok, &mine, 0, &ComponentKey::main(), revision().await)
            .await
            .unwrap();
        for _ in 2..=limit {
            sf.reupload_order_artwork(&tok, &mine, &first.id, revision().await)
                .await
                .unwrap();
        }
        let refused = revision().await;
        let capped = sf
            .reupload_order_artwork(&tok, &mine, &first.id, refused.clone())
            .await;
        let latest = rt.artwork.get_by_id(&first.id).await.unwrap();
        // The refused upload was not consumed: it can still be claimed elsewhere
        let reused = sf
            .upload_draft_artwork(
                &tok,
                &ComponentKey::main(),
                Dimension2D::a5(),
                Some(2),
                refused,
            )
            .await
            .unwrap();

        assert!(is_b2b);
        assert_eq!(
            capped.err(),
            Some(StorefrontError::ArtworkFailure {
                error: ArtworkError::TooManyRevisions {
                    id: first.id.clone(),
                    max: limit
                }
            })
        );
        assert_eq!(latest.revision_count, limit);
        assert_eq!(reused.latest_revision.file.file_name.value(), "rev.pdf");
    })
    .await
}

#[tokio::test]
async fn company_registry_lookup_needs_a_session_resolves_ico_dic_and_checkout_validates_company_ids()
 {
    at_time(VALID_NOW, async {
        let rt = runtime(false).await;
        let sf = &*rt.storefront;
        let guest = guest_token(sf).await;
        let by_ico = sf.lookup_company(&guest, "289 911 25").await.unwrap();
        let by_dic = sf.lookup_company(&guest, "cz28991125").await.unwrap();
        let missing = sf.lookup_company(&guest, "87654334").await;
        let bad_digit = sf.lookup_company(&guest, "28991126").await;
        let no_session = sf
            .lookup_company(&SessionToken::unchecked("nope"), "28991125")
            .await;
        let company = OrderCustomerSnapshot {
            segment: CustomerSegment::Business,
            company_name: Some(nes("Atelier Nova s.r.o.")),
            company_reg_no: Some(nes("289 911 26")),
            ..guest_customer()
        };
        let cmd = checkout(
            quick(flyers_cmd(250)),
            company.clone(),
            prague_address(),
            pickup_prague(),
            PaymentMethod::BankTransferQR,
        );
        let rejected = sf.submit_checkout(&guest, cmd.clone()).await;
        let placed = sf
            .submit_checkout(
                &guest,
                SubmitCheckoutCmd {
                    customer: OrderCustomerSnapshot {
                        company_reg_no: Some(nes("289 911 25")),
                        vat_id: Some(nes("cz28991125")),
                        ..company.clone()
                    },
                    ..cmd.clone()
                },
            )
            .await
            .unwrap();
        let foreign = sf
            .submit_checkout(
                &guest,
                SubmitCheckoutCmd {
                    billing_address: mp_shared::Address {
                        country_code: nes("DE"),
                        ..prague_address()
                    },
                    customer: OrderCustomerSnapshot {
                        company_reg_no: Some(nes("HRB 12345")),
                        ..company
                    },
                    ..cmd
                },
            )
            .await
            .unwrap();

        assert_eq!(by_ico.legal_name.value(), "Atelier Nova s.r.o.");
        assert_eq!(
            by_ico.address.as_ref().map(|a| a.city.value().to_string()),
            Some("Praha 10".to_string())
        );
        assert_eq!(by_dic, by_ico);
        assert_eq!(
            missing.err(),
            Some(StorefrontError::CompanyLookupFailure {
                error: CompanyLookupError::NotFound {
                    registration_number: "87654334".into()
                }
            })
        );
        assert!(matches!(
            bad_digit,
            Err(StorefrontError::CompanyLookupFailure { .. })
        ));
        assert!(matches!(
            no_session,
            Err(StorefrontError::IdentityFailure { .. })
        ));
        assert!(matches!(
            rejected,
            Err(StorefrontError::CustomerFailure {
                error: CustomerError::InvalidCompanyIdentifier { .. }
            })
        ));
        assert_eq!(
            placed
                .order
                .customer
                .company_reg_no
                .as_ref()
                .map(|v| v.value()),
            Some("28991125")
        );
        assert_eq!(
            placed.order.customer.vat_id.as_ref().map(|v| v.value()),
            Some("CZ28991125")
        );
        assert_eq!(
            foreign
                .order
                .customer
                .company_reg_no
                .as_ref()
                .map(|v| v.value()),
            Some("HRB12345")
        );
    })
    .await
}
