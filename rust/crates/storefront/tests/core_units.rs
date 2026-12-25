//! Storefront-only unit specs: `CartLineConfigurationRoundTripSpec` (apps/runtime/showcase tests, exercising
//! `StorefrontTranslators` over the seed catalog), plus the pure parts of `StorefrontFacadeSpec` that need no full
//! runtime: `PriceMatrixTiers`, the hard-coded exchange rates and `CurrencyConversionService` on a real quote, and
//! `ChargeFormatter` labels.

use std::sync::Arc;

use indexmap::IndexSet;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use rust_decimal_macros::dec;

use mp_catalog::{
    CatalogService, ConfigurationId, InkConfiguration, ProcessInk, SideInk, SpecialInk,
};
use mp_pricing::{ChargeKind, PriceQuoteCmd, PricingService, PricingTarget};
use mp_shared::{Currency, EventBus, Language, ManufacturingSpeed, Money, QuoteId};
use mp_storefront::translators as tr;
use mp_storefront::*;

fn catalog() -> Arc<dyn CatalogService> {
    mp_catalog::memory::service(mp_seed::catalog(), mp_seed::ruleset())
}

fn pricing() -> Arc<dyn PricingService> {
    mp_pricing::memory::service(
        EventBus::new(),
        mp_pricing::constant_capacity(Default::default()),
        mp_seed::default_pricelists(true),
        mp_seed::agreements(),
        mp_seed::promo_codes(),
        mp_seed::cost_sheets(),
    )
}

// ── CartLineConfigurationRoundTripSpec ───────────────────────────────────────

#[tokio::test]
async fn every_sample_preset_survives_snapshot_configuration_snapshot_unchanged() {
    let catalog = catalog();
    let doc = catalog.get_catalog().await;
    let mut categories: Vec<_> = doc.categories.values().cloned().collect();
    categories.sort_by(|a, b| a.id.value().cmp(b.id.value()));
    let mut checked = 0;
    for cat in categories {
        for preset in &cat.presets {
            let cmd = tr::preset_to_configure_cmd(
                ConfigurationId::unchecked("cfg-a"),
                cat.id.clone(),
                preset,
                None,
            );
            let first = catalog.configure(&cmd).await.expect("preset configures");
            let snapshot = tr::to_product_snapshot(&first.product, None);
            let back = tr::to_configure_cmd(
                ConfigurationId::unchecked("cfg-b"),
                &snapshot,
                first.product.specs.quantity,
                first.product.specs.version_count,
            );
            let second = catalog
                .configure(&back)
                .await
                .expect("re-opened preset configures");
            assert_eq!(
                snapshot,
                tr::to_product_snapshot(&second.product, None),
                "preset {} changed when re-opened",
                preset.id
            );
            checked += 1;
        }
    }
    assert!(checked >= 20, "only {checked} presets");
}

#[test]
fn ink_keeps_cmyk_and_spot_colours_apart_even_though_both_notate_as_4() {
    let pms4 = InkConfiguration::new(SideInk::pms(4), SideInk::blank());
    let cmyk = InkConfiguration::cmyk4_0();
    let snap_pms = tr::to_ink_snapshot(&pms4);
    let snap_cmyk = tr::to_ink_snapshot(&cmyk);
    assert!(snap_pms.notation() == "4/0" && snap_cmyk.notation() == "4/0");
    assert_eq!(tr::from_ink_snapshot(&snap_pms), pms4);
    assert_eq!(tr::from_ink_snapshot(&snap_cmyk), cmyk);
    let special = InkConfiguration::new(
        SideInk::cmyk_white(),
        SideInk {
            special_inks: IndexSet::from([SpecialInk::MetallicGold]),
            ..SideInk::new(ProcessInk::CMYK {})
        },
    );
    assert_eq!(tr::to_ink_snapshot(&special).notation(), special.notation());
    assert_eq!(
        tr::from_ink_snapshot(&tr::to_ink_snapshot(&special)),
        special
    );
}

// ── PriceMatrixTiers ─────────────────────────────────────────────────────────

fn values(qs: Vec<mp_shared::Quantity>) -> Vec<i32> {
    qs.into_iter().map(|q| q.value()).collect()
}

#[test]
fn price_matrix_tiers_pick_five_tiers_around_the_anchor() {
    assert_eq!(
        values(PriceMatrixTiers::for_anchor(250)),
        vec![100, 250, 500, 1000, 2500]
    );
    assert_eq!(
        values(PriceMatrixTiers::for_anchor(1)),
        vec![1, 2, 5, 10, 25]
    );
    assert_eq!(
        values(PriceMatrixTiers::for_anchor(0)),
        vec![1, 2, 5, 10, 25]
    );
    // log-space neighbours of an off-ladder anchor, the anchor itself included
    assert_eq!(
        values(PriceMatrixTiers::for_anchor(30)),
        vec![10, 25, 30, 50, 100]
    );
    assert_eq!(
        values(PriceMatrixTiers::for_anchor(5000)),
        vec![500, 1000, 2500, 5000, 10000]
    );
}

// ── Currency conversion ──────────────────────────────────────────────────────

#[tokio::test]
async fn hardcoded_rates_convert_czk_and_eur_only() {
    let svc = CurrencyConversionService::default();
    let czk_eur = svc
        .get_exchange_rate(Currency::CZK, Currency::EUR)
        .await
        .unwrap();
    let eur_czk = svc
        .get_exchange_rate(Currency::EUR, Currency::CZK)
        .await
        .unwrap();
    assert_eq!(czk_eur.rate.to_string(), "0.04");
    assert_eq!(eur_czk.rate.to_string(), "25.00");
    assert_eq!(
        svc.get_exchange_rate(Currency::EUR, Currency::EUR)
            .await
            .unwrap()
            .rate,
        Decimal::ONE
    );
    assert_eq!(
        svc.get_exchange_rate(Currency::CZK, Currency::GBP).await,
        Err(StorefrontError::UnsupportedCurrencyConversion {
            from: Currency::CZK,
            to: Currency::GBP
        })
    );
    let price = svc
        .convert_money(Money::lit("100.005"), Currency::CZK, Currency::CZK)
        .await
        .unwrap();
    assert_eq!(price.amount.value().to_string(), "100.01");
    let eur = svc
        .convert_money(Money::lit("1000"), Currency::CZK, Currency::EUR)
        .await
        .unwrap();
    assert_eq!(
        (eur.amount.value().to_string(), eur.currency),
        ("40.00".to_string(), Currency::EUR)
    );
}

/// `StorefrontFacadeSpec` "currency conversion computes EUR quotes from CZK pricelist via ExchangeRateProvider
/// adapter", on a quote built from the seed catalog and pricelists.
#[tokio::test]
async fn currency_conversion_converts_every_amount_of_a_quote() {
    let catalog = catalog();
    let pricing = pricing();
    let doc = catalog.get_catalog().await;
    let flyers = doc
        .categories
        .values()
        .find(|c| c.id.value() == "cat-flyers")
        .unwrap()
        .clone();
    let cmd = tr::preset_to_configure_cmd(
        ConfigurationId::unchecked("cfg-flyers"),
        flyers.id.clone(),
        &flyers.presets[0],
        None,
    );
    let cfg = catalog.configure(&cmd).await.unwrap();
    let quote = pricing
        .quote(&PriceQuoteCmd::new(
            QuoteId::unchecked("q-1"),
            tr::to_pricing_subject(&cfg.product, ManufacturingSpeed::Standard),
            Currency::CZK,
        ))
        .await
        .unwrap();
    let localized = ChargeFormatter::format_quote(&quote, &doc, Language::En);
    let czk = ProductBuilderQuoteResult {
        configuration: cfg,
        pricing: DualPriceQuote {
            effective_quote: quote.clone(),
            walk_in_base_quote: None,
            savings_net: None,
            savings_percent: None,
        },
        speed_options: vec![],
        localized_breakdown: localized,
    };
    let rate = dec!(0.04);
    let eur = CurrencyConversionService::default()
        .convert_quote_result(czk.clone(), Currency::EUR)
        .await
        .unwrap();
    let e = &eur.pricing.effective_quote;
    assert_eq!(e.currency, Currency::EUR);
    assert_eq!(e.net_total, (quote.net_total * rate).rounded());
    assert_eq!(e.gross_total, (e.net_total + e.tax.tax_amount).rounded());
    assert_eq!(eur.localized_breakdown.len(), czk.localized_breakdown.len());
    assert_eq!(
        eur.localized_breakdown[0].total,
        (czk.localized_breakdown[0].total * rate).rounded()
    );
    // a custom adapter (1 EUR = 20 CZK)
    let custom = CurrencyConversionService::new(Arc::new(HardcodedExchangeRates::new(dec!(20.00))))
        .convert_quote_result(czk.clone(), Currency::EUR)
        .await
        .unwrap();
    assert_eq!(custom.pricing.effective_quote.currency, Currency::EUR);
    assert_eq!(
        custom.pricing.effective_quote.net_total,
        (quote.net_total * dec!(0.05)).rounded()
    );
    // same currency: unchanged
    let same = CurrencyConversionService::default()
        .convert_quote_result(czk.clone(), Currency::CZK)
        .await
        .unwrap();
    assert_eq!(same, czk);
}

// ── ChargeFormatter ──────────────────────────────────────────────────────────

#[tokio::test]
async fn charge_formatter_labels_in_both_languages() {
    let doc = catalog().get_catalog().await;
    let label = |kind: ChargeKind, lang| ChargeFormatter::label_for(&kind, &doc, lang);
    assert_eq!(
        label(
            ChargeKind::CuttingCharge { cuts_per_sheet: 7 },
            Language::En
        ),
        "Guillotine cutting (7 cuts/sheet)"
    );
    assert_eq!(
        label(
            ChargeKind::CuttingCharge { cuts_per_sheet: 7 },
            Language::Cs
        ),
        "Řezání (7 řezů/arch)"
    );
    assert_eq!(
        label(
            ChargeKind::SpeedAdjustment {
                speed: ManufacturingSpeed::Express,
                effective_multiplier: dec!(1.355)
            },
            Language::En
        ),
        "Production speed (Express, +36%)"
    );
    assert_eq!(
        label(
            ChargeKind::SpeedAdjustment {
                speed: ManufacturingSpeed::Economy,
                effective_multiplier: dec!(0.85)
            },
            Language::Cs
        ),
        "Rychlost výroby (Economy, -15%)"
    );
    assert_eq!(
        label(
            ChargeKind::SetupFee {
                target: PricingTarget::GuillotineCutting {}
            },
            Language::En
        ),
        "Setup fee — GuillotineCutting"
    );
    assert_eq!(
        label(
            ChargeKind::MinimumOrderAdjustment {
                floor_net: Money::lit("500.00"),
                calculated_net: Money::lit("120")
            },
            Language::En
        ),
        "Minimum order adjustment (500.00)"
    );
    assert_eq!(
        label(
            ChargeKind::PromoDiscount {
                code_id: mp_shared::DiscountCodeId::unchecked("p"),
                code: "SAVE10".into()
            },
            Language::Cs
        ),
        "Slevový kód SAVE10"
    );
}
