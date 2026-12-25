//! Port of `apps/runtime/showcase/src/test/scala/mpbuilder/sample/SamplePricingCalculationSpec.scala`: the seed
//! catalog configured by the real `CatalogService`, translated by the `DomainBridges.toPricingSubject` port
//! (`tests/common`) and quoted by the real `PricingService` over the seed pricing.

mod common;

use common::*;
use mp_catalog::{
    ComponentSelection, ConfigurationId, ConfigureProductCmd, FinishParams, FinishSelection,
    FinishSide, InkConfiguration, ProductDimensions, ProductSpecs,
};
use mp_pricing::{
    BusyPeriodMultiplier, ChargeKind, DEFAULT_LOW_MARGIN_THRESHOLD, DynamicPricingContext,
    PriceQuote, PriceQuoteCmd,
};
use mp_seed::ids;
use mp_shared::{
    ComponentKey, Currency, CustomerId, CustomerSegment, CustomerTier, Dimension2D, ManualClock,
    ManufacturingSpeed, Money, NonEmptyVec, Quantity, QuoteId, TaxRate,
};
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use rust_decimal_macros::dec;

fn m(s: &str) -> Money {
    Money::lit(s)
}

fn opts() -> QuoteOpts {
    QuoteOpts::default()
}

/// `priceAllPresets`: every preset of every category (sorted by id), priced in `currency`.
async fn price_all_presets(
    currency: Currency,
    use_sheet_czk: bool,
) -> Vec<(String, String, PriceQuote)> {
    let env = Env::new(use_sheet_czk, DynamicPricingContext::default());
    let catalog = env.catalog.get_catalog().await;
    let mut categories: Vec<_> = catalog.categories.values().collect();
    categories.sort_by(|a, b| a.id.value().cmp(b.id.value()));
    let mut quotes = Vec::new();
    for category in categories {
        for preset in &category.presets {
            let r = price_preset(&env, &category.id, preset.id.value(), currency, &opts())
                .await
                .unwrap_or_else(|e| panic!("{} / {}: {e:?}", category.id, preset.id));
            quotes.push((category.id.to_string(), preset.id.to_string(), r.quote));
        }
    }
    quotes
}

#[tokio::test]
async fn every_preset_across_all_15_categories_prices_cleanly_in_usd_czk_unit_and_czk_sra3_sheet_pricelists()
 {
    let usd = price_all_presets(Currency::USD, false).await;
    let czk_unit = price_all_presets(Currency::CZK, false).await;
    let czk_sheet = price_all_presets(Currency::CZK, true).await;

    assert!(usd.len() >= 20, "{} presets", usd.len());
    assert_eq!(czk_unit.len(), usd.len());
    assert_eq!(czk_sheet.len(), usd.len());
    for (cat, preset, q) in &usd {
        assert!(
            q.net_total.is_positive() && q.tax.tax_amount.is_zero() && q.gross_total == q.net_total,
            "USD {cat}/{preset}: {q:?}"
        );
    }
    for (cat, preset, q) in czk_unit.iter().chain(czk_sheet.iter()) {
        assert!(
            q.net_total.is_positive()
                && q.tax.rate == TaxRate::CZ_STANDARD
                && q.gross_total > q.net_total,
            "CZK {cat}/{preset}: {q:?}"
        );
    }
    // every category contributes at least one preset
    let categories: std::collections::BTreeSet<_> = usd.iter().map(|(c, _, _)| c.clone()).collect();
    assert_eq!(categories.len(), 15);
}

fn business_cards_cmd(id: &str, finishes: Vec<FinishSelection>) -> ConfigureProductCmd {
    ConfigureProductCmd {
        configuration_id: ConfigurationId::unchecked(id),
        category_id: ids::business_cards(),
        components: NonEmptyVec::of(ComponentSelection {
            key: ComponentKey::main(),
            material_id: ids::coated300gsm(),
            printing_method_id: Some(ids::digital()),
            ink_configuration: Some(InkConfiguration::cmyk4_0()),
            finishes,
        }),
        specs: ProductSpecs::new(
            ProductDimensions::Flat2D {
                size: Dimension2D::unchecked_mm(85, 55),
            },
            Quantity::unchecked(100),
        ),
    }
}

fn lamination(side: FinishSide) -> FinishSelection {
    FinishSelection {
        requested_side: Some(side),
        ..FinishSelection::new(ids::matte_lamination())
    }
}

#[tokio::test]
async fn czk_sra3_sheet_pricelist_computes_exact_imposition_guillotine_cutting_setup_fees_double_sided_lamination_and_vat()
 {
    let env = Env::new(true, DynamicPricingContext::default());
    let basic = configure_and_quote(
        &env,
        &business_cards_cmd("cfg-bc-100", vec![]),
        "q-basic",
        Currency::CZK,
        &opts(),
    )
    .await
    .unwrap();
    let lam_front = configure_and_quote(
        &env,
        &business_cards_cmd("cfg-bc-lam1", vec![lamination(FinishSide::Front)]),
        "q-lam1",
        Currency::CZK,
        &opts(),
    )
    .await
    .unwrap();
    let lam_both = configure_and_quote(
        &env,
        &business_cards_cmd("cfg-bc-lam2", vec![lamination(FinishSide::Both)]),
        "q-lam2",
        Currency::CZK,
        &opts(),
    )
    .await
    .unwrap();

    let cq = basic.quote.component_quotes.first();
    // 85x55mm + 3mm bleed (91x61mm) with 2mm gutter on SRA3 (320x450mm): 21 per sheet -> ceil(100/21) = 5 sheets
    assert_eq!(cq.sheets_used, 5);
    assert_eq!(cq.material_line.total, m("70.00")); // 5 sheets * 14 CZK
    assert_eq!(cq.ink_line.as_ref().unwrap().total, m("10.00")); // 5 sheets * 2 CZK (4/0)
    assert_eq!(cq.cutting_line.as_ref().unwrap().total, m("10.00")); // 20 cuts/sheet * 0.10 * 5 sheets
    assert!(
        basic
            .quote
            .setup_fees
            .iter()
            .any(|f| f.total == m("200.00"))
    ); // digital setup fee
    assert_eq!(basic.quote.net_total, m("290.00")); // 70 + 10 + 10 + 200
    assert_eq!(basic.quote.tax.tax_amount, m("60.90")); // 21% of 290
    assert_eq!(basic.quote.gross_total, m("350.90"));
    // Double-sided lamination bills 2x single-sided lamination
    let lam1 = lam_front.quote.component_quotes.first().finish_lines[0].total;
    let lam2 = lam_both.quote.component_quotes.first().finish_lines[0].total;
    assert_eq!(lam1, m("30.00")); // 5 sheets * 6 CZK
    assert_eq!(lam2, m("60.00")); // 5 sheets * 12 CZK
}

fn banner_cmd(
    w_mm: i32,
    h_mm: i32,
    qty: i32,
    spacing: i32,
    rope_meters: Decimal,
) -> ConfigureProductCmd {
    ConfigureProductCmd {
        configuration_id: ConfigurationId::unchecked(format!("cfg-ban-{w_mm}-{qty}-{spacing}")),
        category_id: ids::banners(),
        components: NonEmptyVec::of(ComponentSelection {
            key: ComponentKey::main(),
            material_id: ids::pvc510g(),
            printing_method_id: Some(ids::solvent_inkjet()),
            ink_configuration: Some(InkConfiguration::cmyk4_0()),
            finishes: vec![
                FinishSelection {
                    params: Some(FinishParams::Grommets {
                        spacing_mm: spacing,
                    }),
                    ..FinishSelection::new(ids::grommets())
                },
                FinishSelection {
                    params: Some(FinishParams::LinearLength {
                        length_meters: rope_meters,
                    }),
                    ..FinishSelection::new(ids::gum_rope())
                },
            ],
        }),
        specs: ProductSpecs::new(
            ProductDimensions::Flat2D {
                size: Dimension2D::unchecked_mm(w_mm, h_mm),
            },
            Quantity::unchecked(qty),
        ),
    }
}

fn finish_line(q: &PriceQuote, finish: mp_shared::FinishId, kind: &str) -> Money {
    q.component_quotes
        .first()
        .finish_lines
        .iter()
        .find(|l| {
            l.kind
                == ChargeKind::FinishCharge {
                    finish_id: finish.clone(),
                    finish_type_key: kind.to_string(),
                }
        })
        .unwrap_or_else(|| panic!("no {kind} line"))
        .total
}

#[tokio::test]
async fn pvc_510g_banner_uses_total_job_area_tiers_grommet_spacing_area_rates_and_gum_rope_linear_meters()
 {
    let env = Env::new(true, DynamicPricingContext::default());
    let small500 = configure_and_quote(
        &env,
        &banner_cmd(1000, 1000, 1, 500, dec!(4)),
        "q-b1",
        Currency::CZK,
        &opts(),
    )
    .await
    .unwrap()
    .quote;
    let small300 = configure_and_quote(
        &env,
        &banner_cmd(1000, 1000, 1, 300, dec!(4)),
        "q-b2",
        Currency::CZK,
        &opts(),
    )
    .await
    .unwrap()
    .quote;
    let large_job = configure_and_quote(
        &env,
        &banner_cmd(4000, 1500, 2, 500, dec!(6)),
        "q-b3",
        Currency::CZK,
        &opts(),
    )
    .await
    .unwrap()
    .quote;

    // 1 m² -> tier 0: 555 CZK/m²
    assert_eq!(
        small500.component_quotes.first().material_line.unit_price,
        m("555.00")
    );
    // 12 m² (4×1.5m × 2) -> tier >=10: 355 CZK/m²
    let c3 = large_job.component_quotes.first();
    assert_eq!(c3.material_line.unit_price, m("355.00"));
    assert_eq!(c3.material_line.total, m("4260.00"));
    // Grommets: 300mm (60 CZK/m²) > 500mm (40 CZK/m²)
    assert_eq!(
        finish_line(&small500, ids::grommets(), "Grommets"),
        m("40.00")
    );
    assert_eq!(
        finish_line(&small300, ids::grommets(), "Grommets"),
        m("60.00")
    );
    // Gum rope: 4m * 18 CZK/m = 72 CZK
    assert_eq!(
        finish_line(&small500, ids::gum_rope(), "RopeAccessory"),
        m("72.00")
    );
}

#[tokio::test]
async fn roll_up_bills_graphic_per_m2_and_unprinted_stand_per_unit_with_zero_ink_cups_uv_ink_uses_category_scoped_per_unit_rate()
 {
    let env = Env::new(true, DynamicPricingContext::default());
    let econ = price_preset(
        &env,
        &ids::roll_ups(),
        "preset-rollup-economy-85x200",
        Currency::CZK,
        &opts(),
    )
    .await
    .unwrap()
    .quote;
    let prem = price_preset(
        &env,
        &ids::roll_ups(),
        "preset-rollup-premium-100x200",
        Currency::CZK,
        &opts(),
    )
    .await
    .unwrap()
    .quote;
    let mug = price_preset(
        &env,
        &ids::cups(),
        "preset-cup-travel-uv",
        Currency::CZK,
        &opts(),
    )
    .await
    .unwrap()
    .quote;

    let comp = |key: ComponentKey| {
        econ.component_quotes
            .iter()
            .find(|c| c.key == key)
            .unwrap()
            .clone()
    };
    let main = comp(ComponentKey::main());
    let stand = comp(ComponentKey::stand());
    // 0.85 * 2.0 = 1.70 m² * 235 CZK/m² = 399.50 CZK
    assert_eq!(main.material_line.total, m("399.50"));
    assert!(main.ink_line.is_some());
    assert_eq!(stand.material_line.total, m("590.00"));
    assert!(stand.ink_line.is_none());
    assert!(prem.net_total > econ.net_total);
    // Travel mug uses category-scoped UV flatbed per-unit 4+W/0 rate (28 CZK/unit × 20 = 560 CZK)
    let ink = mug.component_quotes.first().ink_line.clone().unwrap();
    assert_eq!((ink.unit_price, ink.total), (m("28.00"), m("560.00")));
}

#[tokio::test]
async fn b2b_customer_agreements_promo_code_constraints_express_dynamic_surge_and_margin_analysis_work_accurately()
 {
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
    let t0 = "2026-06-01T10:00:00Z".parse().unwrap();
    ManualClock::run(t0, |_| async move {
        let env = Env::new(true, busy);
        let cards = ids::business_cards();
        let bc = "preset-bc-premium";
        let promo = |code: &str| QuoteOpts {
            promo_code: Some(code.to_string()),
            ..opts()
        };
        let price = |preset: &'static str, o: QuoteOpts| {
            let env = &env;
            let cards = cards.clone();
            async move { price_preset(env, &cards, preset, Currency::CZK, &o).await }
        };

        let walk_in = price(bc, opts()).await.unwrap();
        let mega_corp = price(
            bc,
            QuoteOpts {
                customer_id: Some(ids::mega_corp()),
                customer_tier: Some(CustomerTier::Platinum),
                customer_segment: Some(CustomerSegment::Agency),
                ..opts()
            },
        )
        .await
        .unwrap();
        let with_save10 = price(bc, promo("SAVE10")).await.unwrap();
        let with_flat100 = price(bc, promo("FLAT100")).await.unwrap();
        let flat100_low = price("preset-bc-basic", promo("FLAT100")).await;
        let with_cards = price(bc, promo("CARDS10")).await.unwrap();
        let cards_on_flyer = price_preset(
            &env,
            &ids::flyers(),
            "preset-flyers-standard",
            Currency::CZK,
            &promo("CARDS10"),
        )
        .await;
        let vip_ok = price(
            bc,
            QuoteOpts {
                customer_id: Some(ids::print_shop_pro()),
                ..promo("VIP25")
            },
        )
        .await
        .unwrap();
        let vip_denied = price(
            bc,
            QuoteOpts {
                customer_id: Some(CustomerId::unchecked("cust-local-print")),
                ..promo("VIP25")
            },
        )
        .await;
        let expired = price(bc, promo("OLDCODE")).await;
        let future = price(bc, promo("UPCOMING")).await;
        let used_up = price(bc, promo("USED100")).await;
        let disabled = price(bc, promo("DISABLED")).await;
        let express = price(
            bc,
            QuoteOpts {
                speed: Some(ManufacturingSpeed::Express),
                ..opts()
            },
        )
        .await
        .unwrap();
        let subject =
            to_pricing_subject(&walk_in.configuration.product, ManufacturingSpeed::Standard);
        let margin = env
            .pricing
            .analyze_margin(
                &PriceQuoteCmd::new(QuoteId::unchecked("q-margin"), subject, Currency::CZK),
                DEFAULT_LOW_MARGIN_THRESHOLD,
            )
            .await
            .unwrap();

        assert!(mega_corp.quote.net_total < walk_in.quote.net_total);
        assert!(with_save10.quote.net_total < walk_in.quote.net_total);
        assert_eq!(
            with_flat100.quote.promo_discount.as_ref().unwrap().total,
            m("-100.00")
        );
        assert!(flat100_low.is_err());
        assert!(with_cards.quote.promo_discount.is_some());
        assert!(cards_on_flyer.is_err());
        assert!(vip_ok.quote.promo_discount.is_some());
        assert!(vip_denied.is_err());
        assert!(expired.is_err());
        assert!(future.is_err());
        assert!(used_up.is_err());
        assert!(disabled.is_err());
        // Express surge: 1.35 base + 0.10 (>0.50) + 0.15 (>0.70) + 0.10 busy = 1.70
        assert_eq!(
            express.quote.speed_adjustment.as_ref().unwrap().kind,
            ChargeKind::SpeedAdjustment {
                speed: ManufacturingSpeed::Express,
                effective_multiplier: dec!(1.70),
            }
        );
        assert!(express.quote.net_total > walk_in.quote.net_total);
        assert!(!margin.is_below_cost);
        assert!(margin.margin_net.is_positive());
    })
    .await;
}
