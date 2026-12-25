//! Port of `modules/pricing/02-o-db/src/test/scala/mpbuilder/pricing/db/PricingRepositoryContractSpec.scala`:
//! the same scenarios against the in-memory, the PostgreSQL and the cached PostgreSQL repositories.

use std::sync::Arc;

use mp_platform_db::Database;
use mp_shared::*;
use pretty_assertions::assert_eq;
use rust_decimal_macros::dec;

use super::seed;
use crate::core::cached;
use crate::core::ports::*;
use crate::db;
use crate::memory::*;
use crate::models::*;

struct Repos {
    pricelists: Arc<dyn PricelistRepository>,
    agreements: Arc<dyn CustomerAgreementRepository>,
    promo_codes: Arc<dyn PromoCodeRepository>,
    cost_sheets: Arc<dyn CostSheetRepository>,
}

#[derive(Clone, Copy, Debug)]
enum Kind {
    InMemory,
    Postgres,
    CachedPostgres,
}

async fn postgres_db() -> Database {
    mp_platform_db::testing::fresh_database([db::migrations()]).await
}

async fn fresh(kind: Kind) -> Repos {
    match kind {
        Kind::InMemory => Repos {
            pricelists: Arc::new(InMemoryPricelistRepository::new(vec![])),
            agreements: Arc::new(InMemoryCustomerAgreementRepository::new(vec![])),
            promo_codes: Arc::new(InMemoryPromoCodeRepository::new(vec![])),
            cost_sheets: Arc::new(InMemoryCostSheetRepository::new(vec![])),
        },
        Kind::Postgres => {
            let r = db::repositories(postgres_db().await);
            Repos {
                pricelists: r.pricelists,
                agreements: r.agreements,
                promo_codes: r.promo_codes,
                cost_sheets: r.cost_sheets,
            }
        }
        // The decorators `db::service` uses: every write through them must be visible on the next read.
        Kind::CachedPostgres => {
            let r = db::repositories(postgres_db().await);
            Repos {
                pricelists: cached::pricelists(r.pricelists),
                agreements: cached::agreements(r.agreements),
                promo_codes: r.promo_codes,
                cost_sheets: cached::cost_sheets(r.cost_sheets),
            }
        }
    }
}

const KINDS: [Kind; 3] = [Kind::InMemory, Kind::Postgres, Kind::CachedPostgres];

#[tokio::test]
async fn pricelists_one_active_per_currency_missing_currency_fails() {
    for kind in KINDS {
        let repo = fresh(kind).await.pricelists;
        let missing = repo.find_active(Currency::USD).await;
        repo.save(&seed::pricelist_czk()).await;
        repo.save(&seed::pricelist_czk_sheet()).await;
        repo.save(&seed::pricelist_usd()).await;
        let czk = repo.find_active(Currency::CZK).await;
        let all = repo.list_all().await;
        assert!(missing.is_none(), "{kind:?}");
        assert_eq!(
            czk.as_deref(),
            Some(&seed::pricelist_czk_sheet()),
            "{kind:?}"
        );
        assert_eq!(all.len(), 2, "{kind:?}");
    }
}

#[tokio::test]
async fn agreements_upsert_by_target_and_currency_lookup_and_delete() {
    for kind in KINDS {
        let repo = fresh(kind).await.agreements;
        let samples = seed::agreements();
        for a in &samples {
            repo.save(a).await;
        }
        let all = repo.list_all().await;
        let first = samples[0].clone();
        repo.save(&CustomerPriceAgreement {
            global_discount: Some(Percentage::unchecked(dec!(42))),
            ..first.clone()
        })
        .await;
        let again = repo.list_all().await;
        let mut by_cust = Vec::new();
        let mut by_tier = Vec::new();
        for a in &samples {
            match &a.target {
                AgreementTarget::SpecificCustomer { customer_id } => {
                    by_cust.push(repo.find_for_customer(customer_id, a.currency).await)
                }
                AgreementTarget::TierDefault { tier } => {
                    by_tier.push(repo.find_for_tier(*tier, a.currency).await)
                }
            }
        }
        repo.delete(&first.target, first.currency).await;
        let after = repo.list_all().await;

        assert_eq!(all.len(), samples.len(), "{kind:?}");
        assert!(samples.iter().all(|s| all.contains(s)), "{kind:?}");
        assert_eq!(again.len(), all.len(), "{kind:?}");
        assert!(
            again
                .iter()
                .any(|a| a.global_discount == Some(Percentage::unchecked(dec!(42)))),
            "{kind:?}"
        );
        assert!(
            !by_cust.is_empty() && by_cust.iter().all(Option::is_some),
            "{kind:?}"
        );
        assert!(
            !by_tier.is_empty() && by_tier.iter().all(Option::is_some),
            "{kind:?}"
        );
        assert_eq!(after.len(), all.len() - 1, "{kind:?}");
    }
}

#[tokio::test]
async fn promo_codes_every_benefit_kind_and_constraint_round_trips() {
    let t0: Instant = "2026-05-01T00:00:00Z".parse().unwrap();
    let restricted = PromoCode {
        id: DiscountCodeId::unchecked("promo-full"),
        code: NonEmptyString::unchecked("B2B-ONLY"),
        benefit: PromoBenefit::FixedAmountOff {
            amount: Price::new(Money::lit("250.00"), Currency::CZK),
        },
        constraints: PromoConstraints {
            valid_from: Some(t0),
            valid_until: Some(t0 + chrono::Duration::seconds(86400)),
            max_uses: Some(50),
            current_uses: 7,
            minimum_order_net: Some(Money::lit("1000")),
            allowed_categories: [
                CategoryId::unchecked("cat-flyers"),
                CategoryId::unchecked("cat-cards"),
            ]
            .into_iter()
            .collect(),
            allowed_segments: [CustomerSegment::Business, CustomerSegment::Agency]
                .into_iter()
                .collect(),
            allowed_customer_ids: [CustomerId::unchecked("cust-1")].into_iter().collect(),
        },
        is_active: false,
        created_at: t0,
    };
    let mut promos = vec![restricted];
    promos.extend(seed::promo_codes());
    for kind in KINDS {
        let repo = fresh(kind).await.promo_codes;
        for p in &promos {
            repo.save(p).await;
        }
        let mut back = Vec::new();
        for p in &promos {
            back.push(repo.find_by_id(&p.id).await);
        }
        assert_eq!(
            back,
            promos.iter().cloned().map(Some).collect::<Vec<_>>(),
            "{kind:?}"
        );
    }
}

#[tokio::test]
async fn promo_codes_keep_the_scale_of_zero_amounts() {
    // Not in the Scala spec: `NUMERIC` round trips keep the scale of zero (`mp_platform_db::Numeric`), so the wire
    // JSON after a database round trip is the one of the in-memory adapter (`"0.00"`, not `"0"`).
    let t0: Instant = "2026-05-01T00:00:00Z".parse().unwrap();
    let promo = |id: &str, benefit: PromoBenefit| PromoCode {
        id: DiscountCodeId::unchecked(id),
        code: NonEmptyString::unchecked(id.to_uppercase()),
        benefit,
        constraints: PromoConstraints {
            valid_from: None,
            valid_until: None,
            max_uses: None,
            current_uses: 0,
            minimum_order_net: Some(Money::lit("0.00")),
            allowed_categories: Default::default(),
            allowed_segments: Default::default(),
            allowed_customer_ids: Default::default(),
        },
        is_active: true,
        created_at: t0,
    };
    let promos = [
        promo(
            "promo-zero-percent",
            PromoBenefit::PercentageOff {
                percent: Percentage::new(dec!(0.00)).unwrap(),
            },
        ),
        promo(
            "promo-zero-amount",
            PromoBenefit::FixedAmountOff {
                amount: Price::new(Money::lit("0.000"), Currency::EUR),
            },
        ),
    ];
    for kind in KINDS {
        let repo = fresh(kind).await.promo_codes;
        for p in &promos {
            repo.save(p).await;
        }
        for p in &promos {
            let back = repo.find_by_id(&p.id).await.expect("saved promo");
            assert_eq!(
                serde_json::to_value(&back).unwrap(),
                serde_json::to_value(p).unwrap(),
                "{kind:?}"
            );
        }
    }
}

#[tokio::test]
async fn promo_codes_case_insensitive_lookup_atomic_increment_replace_by_id_delete() {
    let samples = seed::promo_codes();
    let promo = samples[0].clone();
    for kind in KINDS {
        let repo = fresh(kind).await.promo_codes;
        for p in &samples {
            repo.save(p).await;
        }
        let by_code = repo
            .find_by_code(&format!("  {} ", promo.code.value().to_lowercase()))
            .await;
        repo.increment_usage(&promo.id).await;
        repo.increment_usage(&promo.id).await;
        let used = repo.find_by_id(&promo.id).await;
        let renamed = PromoCode {
            code: NonEmptyString::unchecked("RENAMED-CODE"),
            ..promo.clone()
        };
        repo.save(&renamed).await;
        let old = repo.find_by_code(promo.code.value()).await;
        let newer = repo.find_by_code("renamed-code").await;
        repo.delete(&promo.id).await;
        let gone = repo.find_by_id(&promo.id).await;
        let all = repo.list_all().await;

        assert_eq!(by_code.map(|p| p.id), Some(promo.id.clone()), "{kind:?}");
        assert_eq!(
            used.map(|p| p.constraints.current_uses),
            Some(promo.constraints.current_uses + 2),
            "{kind:?}"
        );
        assert!(old.is_none(), "{kind:?}");
        assert_eq!(newer.map(|p| p.id), Some(promo.id.clone()), "{kind:?}");
        assert!(gone.is_none(), "{kind:?}");
        assert_eq!(all.len(), samples.len() - 1, "{kind:?}");
    }
}

#[tokio::test]
async fn cost_sheets_one_per_currency() {
    let sheets = seed::cost_sheets();
    let (usd_sheet, czk_sheet) = (sheets[0].clone(), sheets[1].clone());
    assert_eq!(usd_sheet.currency, Currency::USD);
    for kind in KINDS {
        let repo = fresh(kind).await.cost_sheets;
        repo.save(&usd_sheet).await;
        repo.save(&czk_sheet).await;
        let usd = repo.find_active(Currency::USD).await;
        let all = repo.list_all().await;
        assert_eq!(usd.as_deref(), Some(&usd_sheet), "{kind:?}");
        assert_eq!(all.len(), 2, "{kind:?}");
    }
}

#[tokio::test]
async fn cached_pricing_documents_are_read_once_and_reread_only_after_a_write() {
    let database = postgres_db().await;
    let r = db::repositories(database.clone());
    r.pricelists.save(&seed::pricelist_czk()).await;
    let cached = cached::pricelists(r.pricelists);
    let first = cached.find_active(Currency::CZK).await;
    let before = database.block_count();
    for _ in 0..5 {
        cached.find_active(Currency::CZK).await;
    }
    let hits = database.block_count() - before;
    cached.save(&seed::pricelist_czk_sheet()).await;
    let after = cached.find_active(Currency::CZK).await;
    assert_eq!(first.as_deref(), Some(&seed::pricelist_czk()));
    assert_eq!(hits, 0);
    assert_eq!(after.as_deref(), Some(&seed::pricelist_czk_sheet()));
}

#[tokio::test]
async fn seed_if_empty_seeds_once() {
    let database = postgres_db().await;
    let pricelists = seed::load::<Vec<Pricelist>>("pricelists-sheet-czk.json");
    let seeded = db::seed_if_empty(
        &database,
        &pricelists,
        &seed::agreements(),
        &seed::promo_codes(),
        &seed::cost_sheets(),
    )
    .await;
    let again = db::seed_if_empty(&database, &pricelists, &[], &[], &[]).await;
    assert!(seeded);
    assert!(!again);
    let service = db::service(
        database,
        EventBus::new(),
        crate::constant_capacity(DynamicPricingContext::default()),
    );
    assert_eq!(service.list_pricelists().await.len(), 2);
    assert_eq!(
        service.list_agreements().await.len(),
        seed::agreements().len()
    );
    assert_eq!(
        service.list_promo_codes().await.len(),
        seed::promo_codes().len()
    );
    assert_eq!(service.list_cost_sheets().await.len(), 2);
}
