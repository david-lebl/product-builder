//! Port of `SampleEndToEndShowcaseSpec`: one backend-less journey across every context of the in-memory runtime.

mod common;

use std::collections::{BTreeMap, BTreeSet};

use common::*;
use mp_artwork::{
    ArtworkOwner, ArtworkSource, ArtworkStatus, BeginUploadCmd, ColorSpace, ExtractedFileSpecs,
    FileUpload, UploadArtworkCmd, UploadOwner, UploadPurpose, Uploader,
};
use mp_catalog::{ConfigurationId, ConfigurationResult, PresetId};
use mp_customers::{
    CompanyProfile, ContactPerson, CustomerActor, CustomerRegistered, CustomerStatus, PaymentTerms,
    RegisterCustomerCmd,
};
use mp_demo_data::sample_manufacturing;
use mp_manufacturing::{
    FinishingOperation, ProductionJobCreated, StationType, StepStatus, WorkflowStatus,
    WorkflowStepCompleted,
};
use mp_ordering::{
    CartLine, DeliverySelection, OrderConfirmed, OrderCustomerSnapshot, OrderLine, OrderLineId,
    OrderNumber, OrderStatus, PaymentMethod, PlaceOrderCmd,
};
use mp_pricing::{PriceQuote, PriceQuoteCmd, QuoteIssued};
use mp_shared::{
    ArtworkId, ComponentKey, Currency, CustomerId, CustomerSegment, CustomerTier, GuestId, JobId,
    ManufacturingSpeed, Money, NonNegativeMm, OrderId, Price, Quantity, QuoteId, Shopper, TaxRate,
};
use mp_storefront::translators::{to_line_price_snapshot, to_pricing_subject, to_product_snapshot};
use mp_wiring::ShowcaseRuntime;
use rust_decimal::Decimal;

struct ConfiguredAndQuoted {
    configuration: ConfigurationResult,
    quote: PriceQuote,
}

/// `ShowcaseFacade.pricePreset` (catalog configure → `toPricingSubject` → pricing quote).
async fn price_preset(
    rt: &ShowcaseRuntime,
    category_id: &mp_shared::CategoryId,
    preset_id: &str,
    customer_id: Option<CustomerId>,
    tier: Option<CustomerTier>,
    segment: Option<CustomerSegment>,
    promo: Option<&str>,
) -> ConfiguredAndQuoted {
    let cat = rt.catalog.get_category(category_id).await.unwrap();
    let preset = cat
        .presets
        .iter()
        .find(|p| p.id == PresetId::unchecked(preset_id))
        .expect("preset");
    let cmd = mp_storefront::translators::preset_to_configure_cmd(
        ConfigurationId::unchecked(format!("cfg-{preset_id}")),
        category_id.clone(),
        preset,
        None,
    );
    let configuration = rt.catalog.configure(&cmd).await.unwrap();
    let subject = to_pricing_subject(&configuration.product, ManufacturingSpeed::Standard);
    let quote = rt
        .pricing
        .quote(&PriceQuoteCmd {
            customer_id,
            customer_tier: tier,
            customer_segment: segment,
            promo_code: promo.map(str::to_string),
            ..PriceQuoteCmd::new(
                QuoteId::unchecked(format!("q-{preset_id}")),
                subject,
                Currency::CZK,
            )
        })
        .await
        .unwrap();
    ConfiguredAndQuoted {
        configuration,
        quote,
    }
}

fn order_line(line: &CartLine) -> OrderLine {
    OrderLine {
        line_id: line.line_id.clone(),
        product: line.product.clone(),
        run_quantity: line.run_quantity,
        version_count: line.version_count,
        speed: line.speed,
        price: line.price.clone(),
        artwork_ids: line.artwork_ids.clone(),
        copies: Quantity::ONE,
        weight_grams: None,
        spec_note: None,
        production_note: None,
    }
}

#[tokio::test]
async fn complete_backend_less_showcase_journey() {
    let rt = runtime(true).await;
    let event_queue = rt.event_bus.subscribe();

    // 1. Browse showcase catalog (15 categories ordered 1..15)
    let mut listings: Vec<_> = rt
        .catalog
        .get_catalog()
        .await
        .showcases
        .values()
        .cloned()
        .collect();
    listings.sort_by_key(|l| l.sort_order);

    // 2. Register a new B2B agency customer, approve, upgrade to Gold, grant NetInvoice terms
    let cust = &rt.customers;
    let new_cust_id = CustomerId::unchecked("cust-new-agency");
    let pending = cust
        .register(RegisterCustomerCmd::new(
            new_cust_id.clone(),
            CustomerSegment::Agency,
            Some(CompanyProfile {
                legal_name: nes("Pixel Craft s.r.o."),
                registration_number: nes("22334459"),
                vat_id: Some(nes("CZ22334459")),
                contact_person: nes("Ondřej Marek"),
            }),
            ContactPerson {
                phone: Some(nes("+420 601 234 567")),
                ..ContactPerson::new(nes("Ondřej"), nes("Marek"), email("ondrej@pixelcraft.cz"))
            },
            addr("Korunní 45", "Praha", "12000", "CZ"),
        ))
        .await
        .unwrap();
    let approved = cust
        .approve(&new_cust_id, CustomerActor::System {})
        .await
        .unwrap();
    let gold = cust
        .change_tier(&new_cust_id, CustomerTier::Gold, CustomerActor::System {})
        .await
        .unwrap();
    let credit = cust
        .grant_payment_terms(
            &new_cust_id,
            PaymentTerms::NetInvoice {
                due_days: 14,
                credit_limit: Price::new(Money::lit("200000"), Currency::CZK),
            },
            CustomerActor::System {},
        )
        .await
        .unwrap();

    // 3. Configure & quote a Premium Roll-Up (Main + Stand) and an A4 16pp Saddle-Stitched Booklet
    let rollup = price_preset(
        &rt,
        &mp_seed::ids::roll_ups(),
        "preset-rollup-premium-100x200",
        Some(gold.id.clone()),
        Some(gold.tier),
        Some(gold.segment),
        Some("AGENCY15"),
    )
    .await;
    let booklet = price_preset(
        &rt,
        &mp_seed::ids::booklets(),
        "preset-booklet-a4-saddle",
        Some(gold.id.clone()),
        Some(gold.tier),
        Some(gold.segment),
        None,
    )
    .await;

    // 4. Preflight requirement for the Roll-Up Main graphic, upload & pass preflight, operator-approve
    let art_svc = &rt.artwork;
    let req = to_preflight_requirement(&rollup.configuration.product, &ComponentKey::main());
    let art_id = ArtworkId::unchecked("art-rollup-main-1");
    let guest = Shopper::guest(GuestId::unchecked("guest-1"));
    let owner = UploadOwner::shopper(guest.clone());
    let ticket = art_svc
        .begin_upload(BeginUploadCmd {
            owner: owner.clone(),
            purpose: UploadPurpose::Original,
            file_name: nes("rollup-banner-100x200.pdf"),
            size: size_of(&pdf()),
            uploader: Uploader::B2b,
        })
        .await
        .unwrap();
    send_parts(&ticket, &pdf(), async |part, body| {
        art_svc.receive_upload(&ticket.id, &owner, part, body).await
    })
    .await
    .unwrap();
    let art_sub = art_svc
        .upload(UploadArtworkCmd {
            artwork_id: art_id.clone(),
            owner: ArtworkOwner::draft(guest.clone()),
            component_key: ComponentKey::main(),
            file: FileUpload::new(ticket.id.clone()),
            extracted_specs: ExtractedFileSpecs {
                resolution_dpi: 180, // >= 150 DPI for large format!
                trim_size: mp_shared::Dimension2D::unchecked_mm(1000, 2000),
                bleed: NonNegativeMm::unchecked_int(5),
                color_space: ColorSpace::CMYK,
                page_count: 1,
                fonts_embedded: true,
                has_unflattened_transparency: false,
            },
            requirement: req,
            uploader: Uploader::B2b,
            uploaded_by: owner.clone(),
            version_index: 1,
            source: ArtworkSource::CustomerUpload {},
        })
        .await
        .unwrap();
    let art_approved = art_svc
        .approve(&art_id, &sample_manufacturing::emp_prepress_id(), false)
        .await
        .unwrap();

    // 5. Add both lines to the cart & place a B2B InvoiceOnAccount order
    let shopper = Shopper::guest(GuestId::unchecked("guest-showcase"));
    let line1 = CartLine {
        artwork_ids: BTreeMap::from([(ComponentKey::main(), art_approved.id.clone())]),
        ..CartLine::new(
            OrderLineId::unchecked("line-1"),
            to_product_snapshot(&rollup.configuration.product, None),
            rollup.configuration.product.specs.quantity,
            rollup.configuration.product.specs.version_count,
            ManufacturingSpeed::Standard,
            to_line_price_snapshot(&rollup.quote),
        )
    };
    let line2 = CartLine::new(
        OrderLineId::unchecked("line-2"),
        to_product_snapshot(&booklet.configuration.product, None),
        booklet.configuration.product.specs.quantity,
        booklet.configuration.product.specs.version_count,
        ManufacturingSpeed::Standard,
        to_line_price_snapshot(&booklet.quote),
    );
    rt.carts.add_line(&shopper, line1.clone()).await.unwrap();
    let cart_view = rt.carts.add_line(&shopper, line2.clone()).await.unwrap();

    let order = rt
        .orders
        .place_order(PlaceOrderCmd {
            order_id: OrderId::unchecked("ord-2026-0001"),
            order_number: OrderNumber::unchecked("2026-0001"),
            customer: OrderCustomerSnapshot {
                phone: credit.contact.phone.clone(),
                company_name: credit.company.as_ref().map(|c| c.legal_name.clone()),
                company_reg_no: credit
                    .company
                    .as_ref()
                    .map(|c| c.registration_number.clone()),
                vat_id: credit.company.as_ref().and_then(|c| c.vat_id.clone()),
                ..OrderCustomerSnapshot::new(
                    Some(credit.id.clone()),
                    credit.segment,
                    nes("Ondřej Marek"),
                    credit.contact.email.clone(),
                )
            },
            billing_address: credit.billing_address.clone(),
            delivery: DeliverySelection::Courier {
                service_id: nes("ppl-cz"),
                shipping_address: credit.billing_address.clone(),
                shipping_fee_net: Money::lit("149.00"),
                shipping_tax_rate: TaxRate::CZ_STANDARD,
            },
            payment_method: PaymentMethod::InvoiceOnAccount,
            invoice_approved: credit.payment_terms != PaymentTerms::PrepaidOnly {},
            lines: nev(vec![order_line(&line1), order_line(&line2)]),
            customer_note: None,
            applied_promo: None,
        })
        .await
        .unwrap();

    // 6. Speed availability & the shop-floor production DAG
    let mfg = &rt.manufacturing;
    let coated = BTreeSet::from([mp_seed::ids::coated300gsm()]);
    let express_too_many = mfg
        .check_speed_availability(
            &mp_seed::ids::business_cards(),
            ManufacturingSpeed::Express,
            Quantity::unchecked(5000),
            1,
            &coated,
            &BTreeSet::new(),
        )
        .await;
    let express_emboss = mfg
        .check_speed_availability(
            &mp_seed::ids::business_cards(),
            ManufacturingSpeed::Express,
            Quantity::unchecked(100),
            1,
            &coated,
            &BTreeSet::from([FinishingOperation::EmbossingOrFoil]),
        )
        .await;
    let cap_before = mfg.current_capacity().await;
    let spec1 = to_production_spec(
        order.id.clone(),
        0,
        &rollup.configuration.product,
        ManufacturingSpeed::Standard,
    );
    let spec2 = to_production_spec(
        order.id.clone(),
        1,
        &booklet.configuration.product,
        ManufacturingSpeed::Standard,
    );
    let job = mfg
        .create_job(
            JobId::unchecked("job-2026-0001"),
            nev(vec![spec1, spec2]),
            None,
        )
        .await
        .unwrap();
    let cap_after = mfg.current_capacity().await;

    // The Roll-Up Stand routes ONLY to Assembly (no print/cut); claim & complete the Stand assembly step
    let rollup_wf = job.workflows.first().clone();
    let stand_steps: Vec<_> = rollup_wf
        .steps
        .iter()
        .filter(|s| s.component_key == Some(ComponentKey::stand()))
        .cloned()
        .collect();
    let main_steps: Vec<_> = rollup_wf
        .steps
        .iter()
        .filter(|s| s.component_key == Some(ComponentKey::main()))
        .cloned()
        .collect();
    let claimed_job = mfg
        .claim_step(
            &job.id,
            &rollup_wf.id,
            &stand_steps[0].id,
            &sample_manufacturing::emp_large_fmt_id(),
            None,
        )
        .await
        .unwrap();
    let done_stand = mfg
        .complete_step(
            &job.id,
            &rollup_wf.id,
            &stand_steps[0].id,
            "Stand checked & loaded",
        )
        .await
        .unwrap();
    // A machine under maintenance is rejected
    let maint_rejected = mfg
        .claim_step(
            &job.id,
            &rollup_wf.id,
            &rollup_wf.ready_steps()[0].id,
            &sample_manufacturing::emp_lead_all_id(),
            Some(&sample_manufacturing::mach_maintenance_id()),
        )
        .await;

    let events = event_queue.drain();

    assert_eq!(listings.len(), 15);
    assert_eq!(
        listings.iter().map(|l| l.sort_order).collect::<Vec<_>>(),
        (1..=15).collect::<Vec<_>>()
    );
    assert_eq!(pending.status, CustomerStatus::PendingApproval);
    assert_eq!(approved.status, CustomerStatus::Active);
    assert_eq!(gold.tier, CustomerTier::Gold);
    assert!(rollup.quote.promo_discount.is_some());
    assert_eq!(art_sub.status, ArtworkStatus::PreflightPassed {});
    assert!(matches!(
        art_approved.status,
        ArtworkStatus::OperatorApproved { .. }
    ));
    assert_eq!(cart_view.lines.len(), 2);
    // An approved InvoiceOnAccount B2B order starts immediately in Confirmed status
    assert_eq!(order.status, OrderStatus::Confirmed {});
    assert_eq!(
        order.totals.lines_net_total,
        (rollup.quote.net_total + booklet.quote.net_total).rounded()
    );
    assert!(express_too_many.is_err());
    assert!(express_emboss.is_err());
    // Roll-Up Stand has ONLY an Assembly step; Main has LargeFormatPrinter + Laminator
    assert_eq!(
        stand_steps
            .iter()
            .map(|s| s.station_type)
            .collect::<Vec<_>>(),
        vec![StationType::Assembly]
    );
    assert_eq!(
        main_steps
            .iter()
            .map(|s| s.station_type)
            .collect::<Vec<_>>(),
        vec![StationType::LargeFormatPrinter, StationType::Laminator]
    );
    // The Stand step was Ready immediately in parallel with Prepress and completed cleanly
    assert_eq!(
        claimed_job.workflows.first().status,
        WorkflowStatus::InProgress
    );
    assert!(
        done_stand
            .workflows
            .first()
            .steps
            .iter()
            .find(|s| s.id == stand_steps[0].id)
            .is_some_and(|s| s.status == StepStatus::Completed)
    );
    assert!(maint_rejected.is_err());
    // Live capacity increased when the job entered the shop floor
    assert_eq!(cap_before.global_utilisation, Decimal::ZERO);
    assert!(cap_after.global_utilisation >= cap_before.global_utilisation);
    // Cross-context events all recorded on the shared EventBus
    assert!(events.iter().any(|e| e.is::<CustomerRegistered>()));
    assert!(events.iter().any(|e| e.is::<QuoteIssued>()));
    assert!(events.iter().any(|e| e.is::<mp_artwork::ArtworkApproved>()));
    assert!(events.iter().any(|e| e.is::<OrderConfirmed>()));
    assert!(events.iter().any(|e| e.is::<ProductionJobCreated>()));
    assert!(events.iter().any(|e| e.is::<WorkflowStepCompleted>()));
}
