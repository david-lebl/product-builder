//! Port of `apps/runtime/showcase/src/test/scala/mpbuilder/sample/SamplePricingCalculationSpec.scala`, as far as
//! it is catalog-independent: the seed pricing (`rust/crates/seed/data/*.json`) through the public in-memory
//! `PricingService`, with the `PricingSubject`s the catalog's configuration + imposition would produce built by
//! hand. Left for the integration wave (needs `mp-catalog`): "every preset across all 15 categories prices
//! cleanly" and deriving the subjects from real `ConfigureProductCmd`s / presets.

use std::sync::Arc;

use mp_pricing::*;
use mp_shared::*;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use rust_decimal_macros::dec;
use serde::de::DeserializeOwned;

fn seed<T: DeserializeOwned>(file: &str) -> T {
    let path = format!("{}/../seed/data/{file}", env!("CARGO_MANIFEST_DIR"));
    serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap()
}

/// Scala `ShowcaseTestEnv.catalogAndPricing(useSheetCzk = true, capacityContext)` (pricing part).
fn pricing(capacity: DynamicPricingContext) -> Arc<dyn PricingService> {
    memory::service(
        EventBus::new(),
        constant_capacity(capacity),
        seed("pricelists-sheet-czk.json"),
        seed("agreements.json"),
        seed("promo-codes.json"),
        seed("cost-sheets.json"),
    )
}

fn m(s: &str) -> Money {
    Money::lit(s)
}

struct Comp {
    key: &'static str,
    material: &'static str,
    stock_format: Option<&'static str>,
    print: Option<(&'static str, &'static str, &'static str, &'static str)>, // method, process, front, back
    units: i32,
    sheets: i32,
    cuts: i32,
    size_mm: (i32, i32),
    finishes: Vec<PricingFinish>,
}

impl Comp {
    fn build(self) -> PricingComponent {
        let dim = Dimension2D::unchecked_mm(self.size_mm.0, self.size_mm.1);
        PricingComponent {
            key: ComponentKey::unchecked(self.key),
            material_id: MaterialId::unchecked(self.material),
            stock_format_id: self.stock_format.map(StockFormatId::unchecked),
            printing_method_id: self.print.map(|p| PrintingMethodId::unchecked(p.0)),
            printing_process_key: self.print.map(|p| p.1.to_string()),
            ink_key: self.print.map(|p| InkBillingKey::new(p.2, p.3)),
            units_per_product: 1,
            total_flat_units: self.units,
            sheets_used: self.sheets,
            guillotine_cuts_per_sheet: self.cuts,
            area_per_unit_sq_m: dim.area_sq_m(),
            perimeter_per_unit_m: dim.perimeter_meters(),
            finishes: self.finishes,
        }
    }
}

fn subject(category: &str, qty: i32, comps: Vec<Comp>) -> PricingSubject {
    PricingSubject::new(
        CategoryId::unchecked(category),
        Quantity::unchecked(qty),
        NonEmptyVec::from_vec(comps.into_iter().map(Comp::build).collect()).unwrap(),
    )
}

fn finish(id: &str, kind: &str) -> PricingFinish {
    PricingFinish::new(FinishId::unchecked(id), kind)
}

const DIGITAL_4_0: (&str, &str, &str, &str) = ("pm-digital", "Digital", "4", "0");
const DIGITAL_4_4: (&str, &str, &str, &str) = ("pm-digital", "Digital", "4", "4");
const SOLVENT_4_0: (&str, &str, &str, &str) = ("pm-solvent-inkjet", "SolventInkjet", "4", "0");

/// 85×55 mm business cards, 21-up on SRA3 with 20 guillotine cuts per sheet.
fn business_cards(
    qty: i32,
    sheets: i32,
    material: &'static str,
    ink: (&'static str, &'static str, &'static str, &'static str),
    finishes: Vec<PricingFinish>,
) -> PricingSubject {
    subject(
        "cat-business-cards",
        qty,
        vec![Comp {
            key: "main",
            material,
            stock_format: Some("fmt-sra3"),
            print: Some(ink),
            units: qty,
            sheets,
            cuts: 20,
            size_mm: (85, 55),
            finishes,
        }],
    )
}

async fn quote(service: &Arc<dyn PricingService>, id: &str, subject: PricingSubject) -> PriceQuote {
    service
        .quote(&PriceQuoteCmd::new(
            QuoteId::unchecked(id),
            subject,
            Currency::CZK,
        ))
        .await
        .unwrap()
}

#[tokio::test]
async fn czk_sheet_pricelist_computes_imposition_cutting_setup_fees_double_sided_lamination_and_vat()
 {
    let service = pricing(DynamicPricingContext::default());
    let lam = |side: i32| PricingFinish {
        side_multiplier: side,
        ..finish("fin-matte-lamination", "Lamination")
    };
    // ceil(100 / 21) = 5 sheets
    let basic = quote(
        &service,
        "q-basic",
        business_cards(100, 5, "mat-coated-300gsm", DIGITAL_4_0, vec![]),
    )
    .await;
    let lam_front = quote(
        &service,
        "q-lam1",
        business_cards(100, 5, "mat-coated-300gsm", DIGITAL_4_0, vec![lam(1)]),
    )
    .await;
    let lam_both = quote(
        &service,
        "q-lam2",
        business_cards(100, 5, "mat-coated-300gsm", DIGITAL_4_0, vec![lam(2)]),
    )
    .await;

    let cq = basic.component_quotes.first();
    assert_eq!(cq.sheets_used, 5);
    assert_eq!(cq.material_line.total, m("70.00")); // 5 sheets * 14 CZK
    assert_eq!(cq.ink_line.as_ref().map(|l| l.total), Some(m("10.00"))); // 5 sheets * 2 CZK (4/0)
    assert_eq!(cq.cutting_line.as_ref().map(|l| l.total), Some(m("10.00"))); // 20 cuts * 0.10 * 5 sheets
    assert!(basic.setup_fees.iter().any(|l| l.total == m("200.00"))); // digital setup fee
    assert_eq!(basic.net_total, m("290.00")); // 70 + 10 + 10 + 200
    assert_eq!(basic.tax.tax_amount, m("60.90")); // 21% of 290
    assert_eq!(basic.gross_total, m("350.90"));
    // Double-sided lamination bills 2x single-sided lamination
    assert_eq!(
        lam_front.component_quotes.first().finish_lines[0].total,
        m("30.00")
    );
    assert_eq!(
        lam_both.component_quotes.first().finish_lines[0].total,
        m("60.00")
    );
    // Exact wire scales of the money values
    assert_eq!(serde_json::to_value(basic.net_total).unwrap(), "290.00");
    assert_eq!(
        serde_json::to_value(basic.volume_multiplier).unwrap(),
        "1.00"
    );
}

#[tokio::test]
async fn pvc_banner_uses_total_job_area_tiers_grommet_spacing_area_rates_and_rope_linear_meters() {
    let service = pricing(DynamicPricingContext::default());
    let banner = |w: i32, h: i32, qty: i32, spacing: i32, rope: Decimal| {
        subject(
            "cat-banners",
            qty,
            vec![Comp {
                key: "main",
                material: "mat-pvc-510g",
                stock_format: None,
                print: Some(SOLVENT_4_0),
                units: qty,
                sheets: 0,
                cuts: 0,
                size_mm: (w, h),
                finishes: vec![
                    PricingFinish {
                        discrete_param: Some(spacing),
                        ..finish("fin-grommets", "Grommets")
                    },
                    PricingFinish {
                        linear_meters: Some(rope),
                        ..finish("fin-gum-rope", "RopeAccessory")
                    },
                ],
            }],
        )
    };
    let small500 = quote(&service, "q-b1", banner(1000, 1000, 1, 500, dec!(4))).await;
    let small300 = quote(&service, "q-b2", banner(1000, 1000, 1, 300, dec!(4))).await;
    let large_job = quote(&service, "q-b3", banner(4000, 1500, 2, 500, dec!(6))).await;

    let line_of = |q: &PriceQuote, fin: &str, kind: &str| {
        q.component_quotes
            .first()
            .finish_lines
            .iter()
            .find(|l| {
                l.kind
                    == ChargeKind::FinishCharge {
                        finish_id: FinishId::unchecked(fin),
                        finish_type_key: kind.into(),
                    }
            })
            .cloned()
            .unwrap()
    };
    let c1 = small500.component_quotes.first();
    let c3 = large_job.component_quotes.first();
    assert_eq!(c1.material_line.unit_price, m("555.00")); // 1 m² -> tier 0
    assert_eq!(c3.material_line.unit_price, m("355.00")); // 12 m² -> tier >= 10
    assert_eq!(c3.material_line.total, m("4260.00"));
    assert_eq!(
        line_of(&small500, "fin-grommets", "Grommets").total,
        m("40.00")
    );
    assert_eq!(
        line_of(&small300, "fin-grommets", "Grommets").total,
        m("60.00")
    );
    assert_eq!(
        line_of(&small500, "fin-gum-rope", "RopeAccessory").total,
        m("72.00")
    ); // 4 m * 18
}

#[tokio::test]
async fn rollup_bills_graphic_per_sqm_and_stand_per_unit_cups_use_category_scoped_uv_rate() {
    let service = pricing(DynamicPricingContext::default());
    let rollup = |w: i32, qty: i32, print, stand: &'static str, finishes: Vec<PricingFinish>| {
        subject(
            "cat-roll-ups",
            qty,
            vec![
                Comp {
                    key: "main",
                    material: "mat-rollup-banner-film",
                    stock_format: None,
                    print: Some(print),
                    units: qty,
                    sheets: 0,
                    cuts: 0,
                    size_mm: (w, 2000),
                    finishes,
                },
                Comp {
                    key: "stand",
                    material: stand,
                    stock_format: None,
                    print: None,
                    units: qty,
                    sheets: 0,
                    cuts: 0,
                    size_mm: (w, 2000),
                    finishes: vec![],
                },
            ],
        )
    };
    let econ = quote(
        &service,
        "q-r1",
        rollup(850, 1, SOLVENT_4_0, "mat-rollup-stand-economy", vec![]),
    )
    .await;
    let prem = quote(
        &service,
        "q-r2",
        rollup(
            1000,
            2,
            ("pm-epson-8color", "LatexInkjet", "4", "0"),
            "mat-rollup-stand-premium",
            vec![finish("fin-overlamination", "Overlamination")],
        ),
    )
    .await;
    let mug = quote(
        &service,
        "q-mug",
        subject(
            "cat-cups",
            20,
            vec![Comp {
                key: "main",
                material: "mat-stainless-travel-mug",
                stock_format: None,
                print: Some(("pm-uv-inkjet", "UVCurableInkjet", "4+W", "0")),
                units: 20,
                sheets: 0,
                cuts: 0,
                size_mm: (180, 100),
                finishes: vec![finish("fin-gift-box", "ProtectivePackaging")],
            }],
        ),
    )
    .await;

    let main = econ
        .component_quotes
        .iter()
        .find(|c| c.key == ComponentKey::main())
        .unwrap();
    let stand = econ
        .component_quotes
        .iter()
        .find(|c| c.key == ComponentKey::stand())
        .unwrap();
    assert_eq!(main.material_line.total, m("399.50")); // 0.85 * 2.0 = 1.70 m² * 235
    assert!(main.ink_line.is_some());
    assert_eq!(stand.material_line.total, m("590.00"));
    assert!(stand.ink_line.is_none());
    assert!(prem.net_total > econ.net_total);
    // Category-scoped UV per-unit 4+W/0 rate (28 CZK/unit × 20 = 560 CZK)
    let ink = mug.component_quotes.first().ink_line.clone().unwrap();
    assert_eq!((ink.unit_price, ink.total), (m("28.00"), m("560.00")));
}

#[tokio::test]
async fn agreements_promo_constraints_express_surge_and_margin_analysis() {
    let busy = DynamicPricingContext {
        // triggers 0.50 (+0.10) and 0.70 (+0.15) on Express -> 1.35 + 0.25 = 1.60
        global_utilisation: dec!(0.75),
        // -> 1.70
        busy_periods: vec![BusyPeriodMultiplier {
            name: "Pre-Christmas".into(),
            additional_multiplier: dec!(0.10),
        }],
        ..DynamicPricingContext::default()
    };
    let service = pricing(busy);
    let t0: Instant = "2026-06-01T10:00:00Z".parse().unwrap();
    ManualClock::run(t0, |_| async move {
        let lam_both = PricingFinish {
            side_multiplier: 2,
            ..finish("fin-matte-lamination", "Lamination")
        };
        let round = PricingFinish {
            discrete_param: Some(4),
            ..finish("fin-round-corners", "RoundCorners")
        };
        // preset-bc-premium: 250 × matte 350 g, 4/4, lamination both sides, 4 rounded corners → 12 SRA3 sheets
        let premium = business_cards(250, 12, "mat-coated-matte-350gsm", DIGITAL_4_4, vec![lam_both, round]);
        let basic = business_cards(100, 5, "mat-coated-300gsm", DIGITAL_4_0, vec![]);
        let flyers = subject(
            "cat-flyers",
            500,
            vec![Comp {
                key: "main",
                material: "mat-coated-glossy-130gsm",
                stock_format: Some("fmt-sra3"),
                print: Some(DIGITAL_4_0),
                units: 500,
                sheets: 125,
                cuts: 8,
                size_mm: (148, 210),
                finishes: vec![],
            }],
        );
        let cmd = |id: &str, subj: &PricingSubject| {
            PriceQuoteCmd::new(QuoteId::unchecked(id), subj.clone(), Currency::CZK)
        };
        let with_promo = |id: &str, subj: &PricingSubject, code: &str| PriceQuoteCmd {
            promo_code: Some(code.into()),
            ..cmd(id, subj)
        };
        let customer = |id: &str| Some(CustomerId::unchecked(id));

        let walk_in = service.quote(&cmd("q1", &premium)).await.unwrap();
        let mega_corp = service
            .quote(&PriceQuoteCmd {
                customer_id: customer("cust-mega-corp"),
                customer_tier: Some(CustomerTier::Platinum),
                customer_segment: Some(CustomerSegment::Agency),
                ..cmd("q2", &premium)
            })
            .await
            .unwrap();
        let with_save10 = service.quote(&with_promo("q3", &premium, "SAVE10")).await.unwrap();
        let with_flat100 = service.quote(&with_promo("q4", &premium, "FLAT100")).await.unwrap();
        let flat100_low = service.quote(&with_promo("q5", &basic, "FLAT100")).await;
        let with_cards = service.quote(&with_promo("q6", &premium, "CARDS10")).await.unwrap();
        let cards_on_flyer = service.quote(&with_promo("q7", &flyers, "CARDS10")).await;
        let vip_ok = service
            .quote(&PriceQuoteCmd {
                customer_id: customer("cust-print-shop-pro"),
                ..with_promo("q8", &premium, "VIP25")
            })
            .await
            .unwrap();
        let vip_denied = service
            .quote(&PriceQuoteCmd {
                customer_id: customer("cust-local-print"),
                ..with_promo("q9", &premium, "VIP25")
            })
            .await;
        let expired = service.quote(&with_promo("q10", &premium, "OLDCODE")).await;
        let future = service.quote(&with_promo("q11", &premium, "UPCOMING")).await;
        let used_up = service.quote(&with_promo("q12", &premium, "USED100")).await;
        let disabled = service.quote(&with_promo("q13", &premium, "DISABLED")).await;
        let express = service
            .quote(&cmd(
                "q14",
                &PricingSubject {
                    speed: ManufacturingSpeed::Express,
                    ..premium.clone()
                },
            ))
            .await
            .unwrap();
        let margin = service
            .analyze_margin(&cmd("q-margin", &premium), DEFAULT_LOW_MARGIN_THRESHOLD)
            .await
            .unwrap();

        assert!(mega_corp.net_total < walk_in.net_total);
        assert!(with_save10.net_total < walk_in.net_total);
        assert_eq!(with_flat100.promo_discount.map(|l| l.total), Some(m("-100.00")));
        assert!(matches!(
            flat100_low,
            Err(PricingError::PromoCodeNotEligible { ref reason, .. }) if reason == "Order net total below minimum"
        ));
        assert!(with_cards.promo_discount.is_some());
        assert!(matches!(
            cards_on_flyer,
            Err(PricingError::PromoCodeNotEligible { ref reason, .. }) if reason == "Categories 'cat-flyers' not eligible"
        ));
        assert!(vip_ok.promo_discount.is_some());
        assert!(matches!(vip_denied, Err(PricingError::PromoCodeNotEligible { .. })));
        assert!(matches!(expired, Err(PricingError::PromoCodeExpired { .. })));
        assert!(matches!(future, Err(PricingError::PromoCodeExpired { .. })));
        assert!(matches!(used_up, Err(PricingError::PromoCodeUsageLimitReached { .. })));
        assert!(matches!(disabled, Err(PricingError::PromoCodeInactive { .. })));
        // Express surge: 1.35 base + 0.10 (>0.50) + 0.15 (>0.70) + 0.10 busy = 1.70
        assert!(express.speed_adjustment.as_ref().is_some_and(|l| l.kind
            == ChargeKind::SpeedAdjustment {
                speed: ManufacturingSpeed::Express,
                effective_multiplier: dec!(1.70)
            }));
        assert!(express.net_total > walk_in.net_total);
        assert!(!margin.is_below_cost);
        assert!(margin.margin_net.is_positive());
        assert_eq!(walk_in.calculated_at, t0);
    })
    .await;
}

// ── Service-level behaviour (Scala `PricingServiceLive`) ────────────────────

#[tokio::test]
async fn service_publishes_quote_issued_and_wraps_multiple_errors() {
    let bus = EventBus::new();
    let sub = bus.subscribe();
    let service = memory::service(
        bus.clone(),
        constant_capacity(DynamicPricingContext::default()),
        seed("pricelists-sheet-czk.json"),
        vec![],
        vec![],
        vec![],
    );
    let q = quote(
        &service,
        "q-ev",
        business_cards(100, 5, "mat-coated-300gsm", DIGITAL_4_0, vec![]),
    )
    .await;
    let events = sub.drain_of::<QuoteIssued>();
    assert_eq!(events.len(), 1);
    assert_eq!(events[0].quote_id, q.quote_id);
    assert_eq!(events[0].net_total, q.net_total);

    let missing = service
        .quote(&PriceQuoteCmd::new(
            QuoteId::unchecked("q-x"),
            business_cards(100, 5, "mat-coated-300gsm", DIGITAL_4_0, vec![]),
            Currency::EUR,
        ))
        .await;
    assert_eq!(
        missing,
        Err(PricingError::PricelistNotFound {
            currency: Currency::EUR
        })
    );

    let two_bad = subject(
        "cat-business-cards",
        10,
        vec![
            Comp {
                key: "main",
                material: "mat-nope",
                stock_format: None,
                print: None,
                units: 10,
                sheets: 0,
                cuts: 0,
                size_mm: (10, 10),
                finishes: vec![],
            },
            Comp {
                key: "cover",
                material: "mat-nope-2",
                stock_format: None,
                print: None,
                units: 10,
                sheets: 0,
                cuts: 0,
                size_mm: (10, 10),
                finishes: vec![],
            },
        ],
    );
    let err = service
        .quote(&PriceQuoteCmd::new(
            QuoteId::unchecked("q-y"),
            two_bad,
            Currency::CZK,
        ))
        .await
        .unwrap_err();
    assert_eq!(
        err.message(),
        "Pricing failed with 2 error(s): No rate found for material 'mat-nope' on component 'main'; \
         No rate found for material 'mat-nope-2' on component 'cover'"
    );
    let unknown_promo = service
        .quote(&PriceQuoteCmd {
            promo_code: Some("NOPE".into()),
            ..PriceQuoteCmd::new(
                QuoteId::unchecked("q-z"),
                business_cards(100, 5, "mat-coated-300gsm", DIGITAL_4_0, vec![]),
                Currency::CZK,
            )
        })
        .await;
    assert_eq!(
        unknown_promo,
        Err(PricingError::PromoCodeNotFound {
            code: "NOPE".into()
        })
    );
}

#[tokio::test]
async fn service_admin_promo_stamping_sorting_activation_and_speed_multipliers() {
    let service = pricing(DynamicPricingContext::default());
    let t0: Instant = "2026-06-01T10:00:00Z".parse().unwrap();
    ManualClock::run(t0, |clock| {
        let service = service.clone();
        async move {
            let fresh = PromoCode {
                id: DiscountCodeId::unchecked("dc-new"),
                code: NonEmptyString::unchecked("NEW5"),
                benefit: PromoBenefit::PercentageOff {
                    percent: Percentage::unchecked(dec!(5)),
                },
                constraints: PromoConstraints::default(),
                is_active: true,
                created_at: EPOCH,
            };
            let saved = service.save_promo_code(fresh.clone()).await.unwrap();
            assert_eq!(saved.created_at, t0);
            clock.advance(chrono::Duration::hours(1));
            let resaved = service.save_promo_code(fresh.clone()).await.unwrap();
            assert_eq!(resaved.created_at, t0, "keeps the existing createdAt");

            let all = service.list_promo_codes().await;
            assert_eq!(all[0].id, fresh.id, "newest first");
            for w in all.windows(2) {
                assert!(
                    (std::cmp::Reverse(w[0].created_at), w[0].code.value())
                        <= (std::cmp::Reverse(w[1].created_at), w[1].code.value())
                );
            }

            let off = service
                .set_promo_code_active(&fresh.id, false)
                .await
                .unwrap();
            assert!(!off.is_active);
            assert_eq!(
                off.lifecycle_status(clock.now()),
                PromoLifecycleStatus::Inactive
            );
            let unknown = service
                .set_promo_code_active(&DiscountCodeId::unchecked("nope"), true)
                .await;
            assert_eq!(
                unknown,
                Err(PricingError::PromoCodeNotFound {
                    code: "nope".into()
                })
            );

            service
                .redeem_promo_code(&DiscountCodeId::unchecked("dc-single-use"))
                .await
                .unwrap();
            let one_use = service
                .evaluate_promo_code(&EvaluatePromoCmd {
                    code: "oneuse".into(),
                    order_net_total: m("100"),
                    category_ids: [CategoryId::unchecked("cat-flyers")].into_iter().collect(),
                    currency: Currency::CZK,
                    customer_id: None,
                    customer_segment: None,
                })
                .await;
            assert_eq!(
                one_use,
                Err(PricingError::PromoCodeUsageLimitReached {
                    code: "ONEUSE".into()
                })
            );

            let speeds = service.speed_multipliers(Currency::CZK).await.unwrap();
            assert_eq!(
                speeds.iter().map(|s| s.speed).collect::<Vec<_>>(),
                ManufacturingSpeed::ALL.to_vec()
            );
            assert_eq!(speeds[0].effective_multiplier, dec!(1.35));
            assert_eq!(speeds[0].surcharge_percent.to_string(), "35");
            assert_eq!(
                service.speed_multipliers(Currency::EUR).await,
                Err(PricingError::PricelistNotFound {
                    currency: Currency::EUR
                })
            );

            let currencies: Vec<Currency> = service
                .list_pricelists()
                .await
                .iter()
                .map(|p| p.currency)
                .collect();
            assert_eq!(currencies, vec![Currency::CZK, Currency::USD]);
            let first = service.list_agreements().await[0].clone();
            service
                .delete_agreement(&first.target, first.currency)
                .await;
            assert!(!service.list_agreements().await.contains(&first));
        }
    })
    .await;
}
