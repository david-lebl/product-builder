//! Port of `modules/pricing/01-c-core/src/test/scala/mpbuilder/pricing/PricingDomainSpec.scala`.

use std::collections::BTreeMap;

use mp_shared::*;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use rust_decimal_macros::dec;

use crate::core::engine;
use crate::models::*;

fn now() -> Instant {
    "2026-03-10T12:00:00Z".parse().unwrap()
}

fn flyer_cat() -> CategoryId {
    CategoryId::unchecked("flyers")
}
fn banner_cat() -> CategoryId {
    CategoryId::unchecked("banners")
}
fn art300() -> MaterialId {
    MaterialId::unchecked("art-300")
}
fn banner_mat() -> MaterialId {
    MaterialId::unchecked("frontlit-510")
}
fn digital() -> PrintingMethodId {
    PrintingMethodId::unchecked("digital")
}
fn offset() -> PrintingMethodId {
    PrintingMethodId::unchecked("offset")
}
fn uv_inkjet() -> PrintingMethodId {
    PrintingMethodId::unchecked("uv-inkjet")
}
fn scoring() -> FinishId {
    FinishId::unchecked("scoring")
}
fn grommets() -> FinishId {
    FinishId::unchecked("grommets")
}
fn hem() -> FinishId {
    FinishId::unchecked("hem")
}
fn matte_lam() -> FinishId {
    FinishId::unchecked("matte-lam")
}

fn m(s: &str) -> Money {
    Money::lit(s)
}

fn entry(id: &str, target: PricingTarget, rate: RateModel) -> PriceEntry {
    PriceEntry::new(PriceEntryId::unchecked(id), target, rate)
}

fn setup_entry(id: &str, target: PricingTarget, rate: RateModel) -> PriceEntry {
    PriceEntry {
        phase: ChargePhase::OneTimeSetup,
        ..entry(id, target, rate)
    }
}

fn material(id: MaterialId) -> PricingTarget {
    PricingTarget::MaterialRate {
        material_id: id,
        stock_format_id: None,
    }
}

fn ink(pm: PrintingMethodId, front: &str, back: &str) -> PricingTarget {
    PricingTarget::InkRate {
        printing_method_id: pm,
        ink_key: InkBillingKey::new(front, back),
    }
}

fn finish(id: FinishId, sides: bool) -> PricingTarget {
    PricingTarget::FinishRate {
        finish_id: id,
        multiply_by_sides: sides,
    }
}

fn tier(min: i64, max: Option<i64>, mult: Decimal) -> VolumeTier {
    VolumeTier {
        min_threshold: Decimal::from(min),
        max_threshold: max.map(Decimal::from),
        multiplier: mult,
    }
}

fn base_pricelist() -> Pricelist {
    let speed =
        |speed, base: Decimal, thresholds: Vec<QueueThreshold>, surge| SpeedSurchargePolicy {
            speed,
            base_multiplier: base,
            queue_thresholds: thresholds,
            subject_to_surge: surge,
        };
    Pricelist {
        id: PricelistId::unchecked("czk-2026"),
        version: Version::unchecked("2026.1"),
        currency: Currency::CZK,
        entries: vec![
            // Sheet material per press sheet
            entry(
                "mat-art300",
                material(art300()),
                RateModel::PerSheet { rate: m("6.00") },
            ),
            // Banner material: TieredArea using TotalJobArea
            entry(
                "mat-banner",
                material(banner_mat()),
                RateModel::TieredArea {
                    tiers: nonempty![
                        AreaTier {
                            min_area: SquareMeters::unchecked(dec!(0)),
                            rate_per_sq_m: m("400.00")
                        },
                        AreaTier {
                            min_area: SquareMeters::unchecked(dec!(10)),
                            rate_per_sq_m: m("300.00")
                        }
                    ],
                    basis: AreaTierBasis::TotalJobArea,
                },
            ),
            // Distinct ink rates: 4+W/0 vs 4/1 vs 4/4
            entry(
                "ink-uv-4w0",
                ink(uv_inkjet(), "4+W", "0"),
                RateModel::PerSqMeter {
                    rate: m("150.00"),
                    min_billable_area: None,
                },
            ),
            entry(
                "ink-uv-41",
                ink(uv_inkjet(), "4", "1"),
                RateModel::PerSqMeter {
                    rate: m("90.00"),
                    min_billable_area: None,
                },
            ),
            entry(
                "ink-dig-44",
                ink(digital(), "4", "4"),
                RateModel::PerSheet { rate: m("4.00") },
            ),
            entry(
                "ink-off-44",
                ink(offset(), "4", "4"),
                RateModel::PerSheet { rate: m("2.00") },
            ),
            // Offset plate setup fee (OneTimeSetup — NOT discounted by volume or speed)
            setup_entry(
                "setup-offset",
                PricingTarget::PrintingMethodRate {
                    printing_method_id: offset(),
                },
                RateModel::FlatFee {
                    amount: m("1200.00"),
                },
            ),
            // Scoring finish: ByDiscreteParam (1 crease vs 2 creases) per unit
            entry(
                "fin-scoring",
                finish(scoring(), false),
                RateModel::ByDiscreteParam {
                    rates: BTreeMap::from([(1, m("1.00")), (2, m("1.80"))]),
                    scale_by_area: false,
                },
            ),
            // Grommets finish: ByDiscreteParam (spacing mm) scaled by area
            entry(
                "fin-grommets",
                finish(grommets(), false),
                RateModel::ByDiscreteParam {
                    rates: BTreeMap::from([(250, m("60.00")), (500, m("30.00"))]),
                    scale_by_area: true,
                },
            ),
            // Hem finish: PerPerimeterMeter
            entry(
                "fin-hem",
                finish(hem(), false),
                RateModel::PerPerimeterMeter { rate: m("20.00") },
            ),
            // Lamination: PerSheet multiplied by sides
            entry(
                "fin-lam",
                finish(matte_lam(), true),
                RateModel::PerSheet { rate: m("5.00") },
            ),
            // Version change fee (OneTimeSetup per extra artwork version)
            setup_entry(
                "ver-change",
                PricingTarget::VersionChange {},
                RateModel::PerUnit { rate: m("150.00") },
            ),
        ],
        volume_curves: vec![
            // Global curve
            VolumeCurve {
                scope: PricingScope::global(),
                basis: VolumeBasis::FinishedUnits,
                tiers: nonempty![tier(1, Some(499), dec!(1.00)), tier(500, None, dec!(0.85))],
            },
            // Method-scoped curve for Offset (more aggressive volume discount than Digital)
            VolumeCurve {
                scope: PricingScope::for_method(offset()),
                basis: VolumeBasis::FinishedUnits,
                tiers: nonempty![tier(1, Some(499), dec!(1.00)), tier(500, None, dec!(0.60))],
            },
        ],
        speed_policies: BTreeMap::from([
            (
                ManufacturingSpeed::Standard,
                speed(ManufacturingSpeed::Standard, dec!(1.00), vec![], false),
            ),
            (
                ManufacturingSpeed::Economy,
                speed(ManufacturingSpeed::Economy, dec!(0.90), vec![], false),
            ),
            (
                ManufacturingSpeed::Express,
                speed(
                    ManufacturingSpeed::Express,
                    dec!(1.35),
                    vec![QueueThreshold {
                        min_utilisation: dec!(0.80),
                        additional_multiplier: dec!(0.20),
                    }],
                    true,
                ),
            ),
        ]),
        minimum_order_net: Some(m("250.00")),
        tax_policy: TaxPolicy::new(TaxRate::CZ_STANDARD),
    }
}

fn banner_subject(qty: i32, ink_key: InkBillingKey) -> PricingSubject {
    PricingSubject::new(
        banner_cat(),
        Quantity::unchecked(qty),
        nonempty![PricingComponent {
            key: ComponentKey::main(),
            material_id: banner_mat(),
            stock_format_id: None,
            printing_method_id: Some(uv_inkjet()),
            printing_process_key: Some("UVCurableInkjet".into()),
            ink_key: Some(ink_key),
            units_per_product: 1,
            total_flat_units: qty,
            sheets_used: 0,
            guillotine_cuts_per_sheet: 0,
            area_per_unit_sq_m: SquareMeters::unchecked(dec!(1.50)), // 1.5 m² each
            perimeter_per_unit_m: dec!(5.00),                        // 5 m perimeter
            finishes: vec![
                PricingFinish {
                    discrete_param: Some(500),
                    ..PricingFinish::new(grommets(), "Grommets")
                },
                PricingFinish::new(hem(), "Hem"),
            ],
        }],
    )
}

fn quote(id: &str, subject: &PricingSubject, ag: Option<&CustomerPriceAgreement>) -> PriceQuote {
    engine::calculate(
        &QuoteId::unchecked(id),
        subject,
        &base_pricelist(),
        &DynamicPricingContext::default(),
        ag,
        None,
        None,
        now(),
    )
    .unwrap()
}

#[test]
fn tiered_area_evaluates_total_job_area_and_prices_4w0_distinctly_from_4_1() {
    let s_white = banner_subject(10, InkBillingKey::new("4+W", "0"));
    let s41 = banner_subject(10, InkBillingKey::new("4", "1"));
    let q_white = quote("q-w", &s_white, None);
    let q41 = quote("q-41", &s41, None);

    // 15 m² @ 300 CZK/m² (hit the >=10 m² tier) = 4500 CZK material
    // 4+W/0 ink: 15 m² @ 150 = 2250 vs 4/1 ink: 15 m² @ 90 = 1350 -> diff = 900 CZK
    assert_eq!(
        q_white.component_quotes.first().material_line.total,
        m("4500.00")
    );
    assert_eq!(
        q_white
            .component_quotes
            .first()
            .ink_line
            .as_ref()
            .map(|l| l.total),
        Some(m("2250.00"))
    );
    assert_eq!(
        q41.component_quotes
            .first()
            .ink_line
            .as_ref()
            .map(|l| l.total),
        Some(m("1350.00"))
    );
    assert_eq!(q_white.net_total - q41.net_total, m("900.00"));
    assert_eq!(
        q_white.tax.tax_amount,
        TaxRate::CZ_STANDARD.tax_on_net(q_white.net_total)
    );
    assert_eq!(
        q_white.gross_total,
        q_white.net_total + q_white.tax.tax_amount
    );
}

#[test]
fn agreement_transforms_tiered_area_and_discrete_param_uniformly_leaving_setup_untouched() {
    let agreement = CustomerPriceAgreement {
        global_discount: Some(Percentage::unchecked(dec!(10))), // 10% off all variable rates
        ..CustomerPriceAgreement::new(
            AgreementTarget::SpecificCustomer {
                customer_id: CustomerId::unchecked("cust-vip"),
            },
            Currency::CZK,
        )
    };
    let subj = banner_subject(10, InkBillingKey::new("4+W", "0"));
    let base_q = quote("q-base", &subj, None);
    let vip_q = quote("q-vip", &subj, Some(&agreement));

    // Material (TieredArea 300 -> 270 -> 4050), Grommets (ByDiscreteParam 30 -> 27 -> 405)
    assert_eq!(
        vip_q.component_quotes.first().material_line.total,
        m("4050.00")
    );
    assert_eq!(
        vip_q
            .component_quotes
            .first()
            .finish_lines
            .iter()
            .find(|l| l.kind
                == ChargeKind::FinishCharge {
                    finish_id: grommets(),
                    finish_type_key: "Grommets".into()
                })
            .map(|l| l.total),
        Some(m("405.00"))
    );
    assert!(vip_q.net_total < base_q.net_total);
}

#[test]
fn scoped_volume_curves_differentiate_offset_vs_digital_and_versions_add_setup_fees() {
    let flyer_subj = |method: PrintingMethodId, versions: i32| PricingSubject {
        version_count: VersionCount::unchecked(versions),
        ..PricingSubject::new(
            flyer_cat(),
            Quantity::unchecked(500),
            nonempty![PricingComponent {
                key: ComponentKey::main(),
                material_id: art300(),
                stock_format_id: Some(StockFormatId::unchecked("sra3")),
                printing_method_id: Some(method.clone()),
                printing_process_key: Some(
                    if method == offset() {
                        "Offset"
                    } else {
                        "Digital"
                    }
                    .into()
                ),
                ink_key: Some(InkBillingKey::new("4", "4")),
                units_per_product: 1,
                total_flat_units: 500,
                sheets_used: 125, // 4-up A5 on SRA3
                guillotine_cuts_per_sheet: 3,
                area_per_unit_sq_m: Dimension2D::a5().area_sq_m(),
                perimeter_per_unit_m: Dimension2D::a5().perimeter_meters(),
                finishes: vec![
                    PricingFinish {
                        discrete_param: Some(2),
                        ..PricingFinish::new(scoring(), "Scoring")
                    },
                    PricingFinish {
                        side_multiplier: 2,
                        ..PricingFinish::new(matte_lam(), "Lamination")
                    },
                ],
            }],
        )
    };

    let dig_q = quote("q-dig", &flyer_subj(digital(), 5), None);
    let off_q = quote("q-off", &flyer_subj(offset(), 5), None);

    // 5 versions = 4 extra versions × 150 CZK = 600 CZK setup fee
    let dig_version_fee = dig_q
        .setup_fees
        .iter()
        .find(|l| l.kind == ChargeKind::VersionChangeCharge { extra_versions: 4 })
        .map(|l| l.total);
    let off_plate_fee = off_q
        .setup_fees
        .iter()
        .find(|l| {
            l.kind
                == ChargeKind::SetupFee {
                    target: PricingTarget::PrintingMethodRate {
                        printing_method_id: offset(),
                    },
                }
        })
        .map(|l| l.total);

    assert_eq!(dig_q.volume_multiplier, dec!(0.85)); // global curve
    assert_eq!(off_q.volume_multiplier, dec!(0.60)); // method-scoped Offset curve
    assert_eq!(dig_version_fee, Some(m("600.00")));
    assert_eq!(off_plate_fee, Some(m("1200.00")));
    // Lamination Both sides: 125 sheets × 2 sides × 5 CZK = 1250 CZK
    assert_eq!(
        dig_q
            .component_quotes
            .first()
            .finish_lines
            .iter()
            .find(|l| l.kind
                == ChargeKind::FinishCharge {
                    finish_id: matte_lam(),
                    finish_type_key: "Lamination".into()
                })
            .map(|l| l.total),
        Some(m("1250.00"))
    );
}

#[test]
fn express_surge_respects_cap_minimum_floor_applies_and_promo_validates_constraints() {
    let small_subj = PricingSubject {
        speed: ManufacturingSpeed::Express,
        ..PricingSubject::new(
            flyer_cat(),
            Quantity::unchecked(10),
            nonempty![PricingComponent {
                key: ComponentKey::main(),
                material_id: art300(),
                stock_format_id: None,
                printing_method_id: Some(digital()),
                printing_process_key: Some("Digital".into()),
                ink_key: Some(InkBillingKey::new("4", "4")),
                units_per_product: 1,
                total_flat_units: 10,
                sheets_used: 5,
                guillotine_cuts_per_sheet: 2,
                area_per_unit_sq_m: Dimension2D::a5().area_sq_m(),
                perimeter_per_unit_m: Dimension2D::a5().perimeter_meters(),
                finishes: vec![],
            }],
        )
    };
    let busy_ctx = DynamicPricingContext {
        global_utilisation: dec!(0.90), // triggers +0.20
        busy_periods: vec![BusyPeriodMultiplier {
            name: "Christmas".into(),
            additional_multiplier: dec!(0.80),
        }],
        express_multiplier_cap: dec!(1.80), // 1.35 + 0.20 + 0.80 = 2.35 -> capped to 1.80
    };
    let promo = PromoCode {
        id: DiscountCodeId::unchecked("save10"),
        code: NonEmptyString::unchecked("SAVE10"),
        benefit: PromoBenefit::PercentageOff {
            percent: Percentage::unchecked(dec!(10)),
        },
        constraints: PromoConstraints {
            valid_until: Some(now() + chrono::Duration::seconds(3600)),
            ..PromoConstraints::default()
        },
        is_active: true,
        created_at: EPOCH,
    };
    let expired_promo = PromoCode {
        constraints: PromoConstraints {
            valid_until: Some(now() - chrono::Duration::seconds(60)),
            ..PromoConstraints::default()
        },
        ..promo.clone()
    };
    let p_ctx = PromoContext::at(now());
    let calc = |id: &str, promo: &PromoCode| {
        engine::calculate(
            &QuoteId::unchecked(id),
            &small_subj,
            &base_pricelist(),
            &busy_ctx,
            None,
            Some(promo),
            Some(&p_ctx),
            now(),
        )
    };

    let ok_q = calc("q-min", &promo).unwrap();
    let bad_q = calc("q-exp", &expired_promo);

    assert!(ok_q.speed_adjustment.as_ref().is_some_and(|l| l.kind
        == ChargeKind::SpeedAdjustment {
            speed: ManufacturingSpeed::Express,
            effective_multiplier: dec!(1.80)
        }));
    // Variable = 5*(6+4)=50, ×1.80 = 90 -> bumped to min floor 250.00 -> 10% promo = -25.00 -> net 225.00
    assert!(ok_q.minimum_adjustment.is_some());
    assert_eq!(
        ok_q.promo_discount.as_ref().map(|l| l.total),
        Some(m("-25.00"))
    );
    assert_eq!(ok_q.net_total, m("225.00"));
    assert!(bad_q.is_err());
}

#[test]
fn margin_analysis_detects_below_cost_selling_prices() {
    let subj = banner_subject(10, InkBillingKey::new("4", "1"));
    let q = quote("q-m", &subj, None);
    let expensive = ProductionCostSheet {
        currency: Currency::CZK,
        entries: vec![CostEntry {
            target: material(banner_mat()),
            rate: RateModel::PerSqMeter {
                rate: m("500.00"),
                min_billable_area: None,
            },
        }],
        overhead_factor: dec!(1.10),
    };
    let analysis =
        engine::analyze_margin(&subj, &q, &expensive, crate::DEFAULT_LOW_MARGIN_THRESHOLD).unwrap();
    assert!(analysis.is_below_cost);
    assert!(analysis.margin_net.is_negative());
    assert!(
        analysis
            .warnings
            .iter()
            .any(|w| matches!(w, MarginWarning::BelowProductionCost { .. }))
    );
}

// ── Additional engine checks (Scala semantics that show on the wire) ────────

#[test]
fn errors_accumulate_across_components_in_scala_order() {
    let comp = |key: &str, mat: &str| PricingComponent {
        key: ComponentKey::unchecked(key),
        material_id: MaterialId::unchecked(mat),
        stock_format_id: None,
        printing_method_id: None,
        printing_process_key: None,
        ink_key: None,
        units_per_product: 1,
        total_flat_units: 1,
        sheets_used: 0,
        guillotine_cuts_per_sheet: 0,
        area_per_unit_sq_m: SquareMeters::unchecked(dec!(1)),
        perimeter_per_unit_m: dec!(4),
        finishes: vec![PricingFinish::new(scoring(), "Scoring")],
    };
    let subj = PricingSubject::new(
        flyer_cat(),
        Quantity::unchecked(1),
        nonempty![comp("main", "nope-1"), comp("cover", "nope-2")],
    );
    let errs = engine::calculate(
        &QuoteId::unchecked("q"),
        &subj,
        &base_pricelist(),
        &DynamicPricingContext::default(),
        None,
        None,
        None,
        now(),
    )
    .unwrap_err();
    let scoring_target = finish(scoring(), false);
    assert_eq!(
        errs.into_vec(),
        vec![
            PricingError::MissingMaterialRate {
                material_id: MaterialId::unchecked("nope-1"),
                component_key: ComponentKey::main()
            },
            PricingError::MissingDiscreteParam {
                target: scoring_target.clone(),
                component_key: ComponentKey::main()
            },
            PricingError::MissingMaterialRate {
                material_id: MaterialId::unchecked("nope-2"),
                component_key: ComponentKey::cover()
            },
            PricingError::MissingDiscreteParam {
                target: scoring_target,
                component_key: ComponentKey::cover()
            },
        ]
    );
}

#[test]
fn speed_summary_scales_follow_scala_big_decimal() {
    let pl = base_pricelist();
    let busy = DynamicPricingContext {
        global_utilisation: dec!(0.90),
        busy_periods: vec![],
        express_multiplier_cap: dec!(2),
    };
    let express = engine::speed_multiplier_summary(ManufacturingSpeed::Express, &pl, &busy);
    assert_eq!(express.effective_multiplier.to_string(), "1.55");
    assert_eq!(express.surcharge_percent.to_string(), "55");
    let missing = engine::speed_multiplier_summary(
        ManufacturingSpeed::Economy,
        &Pricelist {
            speed_policies: BTreeMap::new(),
            ..pl
        },
        &busy,
    );
    assert_eq!(missing.effective_multiplier.to_string(), "1");
    assert_eq!(missing.surcharge_percent.to_string(), "0");
}

use crate::error::PricingError;
