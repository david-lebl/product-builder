//! Scala `02-o-db` `PostgresPricingRepositories` / `PricingDb`: pricing configuration (pricelists, agreements,
//! cost sheets) as JSONB documents (the serde wire format); promo codes as relational rows.

use std::sync::Arc;

use async_trait::async_trait;
use chrono::{DateTime, Utc};
use indexmap::IndexSet;
use mp_platform_db::columns::{corrupt, decoded};
use mp_platform_db::{Database, MigrationSet, Numeric};
use mp_shared::{
    CategoryId, Currency, CustomerId, CustomerSegment, CustomerTier, DiscountCodeId, EventBus,
    Money, NonEmptyString, Percentage, Price,
};
use rust_decimal::Decimal;
use sqlx::types::Json;

use crate::core::cached;
use crate::core::ports::*;
use crate::core::service_live::PricingServiceLive;
use crate::models::*;
use crate::service::{CapacitySupplier, PricingService};

/// The `pricing` schema migrations (`V1__pricing.sql`, identical to the Scala resource).
pub fn migrations() -> MigrationSet {
    mp_platform_db::migration_set!("pricing", ["V1__pricing.sql"])
}

/// `PricingService` backed by PostgreSQL, with shop-floor load supplied by any cross-context supplier.
///
/// Pricelists, customer agreements and cost sheets are cached in memory and invalidated by the service's own
/// writes (one application instance per database); promo codes are always read from the database.
pub fn service(
    db: Database,
    event_bus: EventBus,
    capacity: CapacitySupplier,
) -> Arc<dyn PricingService> {
    let r = repositories(db);
    PricingServiceLive::make(
        cached::pricelists(r.pricelists),
        cached::agreements(r.agreements),
        r.promo_codes,
        cached::cost_sheets(r.cost_sheets),
        capacity,
        event_bus,
    )
}

/// Seeds pricing master data when no pricelist exists yet. Returns `true` when seeded.
pub async fn seed_if_empty(
    db: &Database,
    pricelists: &[Pricelist],
    agreements: &[CustomerPriceAgreement],
    promo_codes: &[PromoCode],
    cost_sheets: &[ProductionCostSheet],
) -> bool {
    let r = repositories(db.clone());
    if !r.pricelists.list_all().await.is_empty() {
        return false;
    }
    for p in pricelists {
        r.pricelists.save(p).await;
    }
    for a in agreements {
        r.agreements.save(a).await;
    }
    for p in promo_codes {
        r.promo_codes.save(p).await;
    }
    for s in cost_sheets {
        r.cost_sheets.save(s).await;
    }
    true
}

/// The uncached PostgreSQL repositories.
pub(crate) struct PricingRepositories {
    pub pricelists: Arc<dyn PricelistRepository>,
    pub agreements: Arc<dyn CustomerAgreementRepository>,
    pub promo_codes: Arc<dyn PromoCodeRepository>,
    pub cost_sheets: Arc<dyn CostSheetRepository>,
}

pub(crate) fn repositories(db: Database) -> PricingRepositories {
    PricingRepositories {
        pricelists: Arc::new(PostgresPricelistRepository { db: db.clone() }),
        agreements: Arc::new(PostgresCustomerAgreementRepository { db: db.clone() }),
        promo_codes: Arc::new(PostgresPromoCodeRepository { db: db.clone() }),
        cost_sheets: Arc::new(PostgresCostSheetRepository { db }),
    }
}

fn normalize_code(raw: &str) -> String {
    raw.trim().to_uppercase()
}

fn target_key(t: &AgreementTarget) -> (&'static str, String) {
    match t {
        AgreementTarget::SpecificCustomer { customer_id } => {
            ("SpecificCustomer", customer_id.value().to_string())
        }
        AgreementTarget::TierDefault { tier } => ("TierDefault", tier_name(*tier).to_string()),
    }
}

fn tier_name(t: CustomerTier) -> &'static str {
    match t {
        CustomerTier::Standard => "Standard",
        CustomerTier::Silver => "Silver",
        CustomerTier::Gold => "Gold",
        CustomerTier::Platinum => "Platinum",
    }
}

fn segment_name(s: CustomerSegment) -> &'static str {
    match s {
        CustomerSegment::Individual => "Individual",
        CustomerSegment::Business => "Business",
        CustomerSegment::Agency => "Agency",
    }
}

fn sorted_strings<'a>(values: impl Iterator<Item = &'a str>) -> Vec<String> {
    let mut v: Vec<String> = values.map(str::to_string).collect();
    v.sort();
    v
}

// ── Pricelists ───────────────────────────────────────────────────────────────

struct PostgresPricelistRepository {
    db: Database,
}

#[async_trait]
impl PricelistRepository for PostgresPricelistRepository {
    async fn find_active(&self, currency: Currency) -> Option<Arc<Pricelist>> {
        self.db
            .run(async |c| {
                sqlx::query_scalar::<_, Json<Pricelist>>(
                    "SELECT doc FROM pricing.pricelists WHERE currency = $1",
                )
                .bind(currency.name())
                .fetch_optional(&mut *c)
                .await
            })
            .await
            .map(|j| Arc::new(j.0))
    }

    async fn list_all(&self) -> Vec<Pricelist> {
        self.db
            .run(async |c| {
                sqlx::query_scalar::<_, Json<Pricelist>>(
                    "SELECT doc FROM pricing.pricelists ORDER BY currency",
                )
                .fetch_all(&mut *c)
                .await
            })
            .await
            .into_iter()
            .map(|j| j.0)
            .collect()
    }

    async fn save(&self, p: &Pricelist) {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO pricing.pricelists (currency, id, version, doc)
                     VALUES ($1, $2, $3, $4)
                     ON CONFLICT (currency) DO UPDATE SET
                       id = EXCLUDED.id, version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()",
                )
                .bind(p.currency.name())
                .bind(p.id.value())
                .bind(p.version.value())
                .bind(Json(p))
                .execute(&mut *c)
                .await
            })
            .await;
    }
}

// ── Customer agreements ──────────────────────────────────────────────────────

struct PostgresCustomerAgreementRepository {
    db: Database,
}

impl PostgresCustomerAgreementRepository {
    async fn find(
        &self,
        kind: &str,
        reference: &str,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        self.db
            .run(async |c| {
                sqlx::query_scalar::<_, Json<CustomerPriceAgreement>>(
                    "SELECT doc FROM pricing.customer_agreements
                     WHERE target_kind = $1 AND target_ref = $2 AND currency = $3",
                )
                .bind(kind)
                .bind(reference)
                .bind(currency.name())
                .fetch_optional(&mut *c)
                .await
            })
            .await
            .map(|j| Arc::new(j.0))
    }
}

#[async_trait]
impl CustomerAgreementRepository for PostgresCustomerAgreementRepository {
    async fn find_for_customer(
        &self,
        customer_id: &CustomerId,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        self.find("SpecificCustomer", customer_id.value(), currency)
            .await
    }

    async fn find_for_tier(
        &self,
        tier: CustomerTier,
        currency: Currency,
    ) -> Option<Arc<CustomerPriceAgreement>> {
        self.find("TierDefault", tier_name(tier), currency).await
    }

    async fn list_all(&self) -> Vec<CustomerPriceAgreement> {
        self.db
            .run(async |c| {
                sqlx::query_scalar::<_, Json<CustomerPriceAgreement>>(
                    "SELECT doc FROM pricing.customer_agreements ORDER BY position",
                )
                .fetch_all(&mut *c)
                .await
            })
            .await
            .into_iter()
            .map(|j| j.0)
            .collect()
    }

    async fn save(&self, a: &CustomerPriceAgreement) {
        let (kind, reference) = target_key(&a.target);
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO pricing.customer_agreements (target_kind, target_ref, currency, doc)
                     VALUES ($1, $2, $3, $4)
                     ON CONFLICT (target_kind, target_ref, currency) DO UPDATE SET
                       doc = EXCLUDED.doc, updated_at = now()",
                )
                .bind(kind)
                .bind(&reference)
                .bind(a.currency.name())
                .bind(Json(a))
                .execute(&mut *c)
                .await
            })
            .await;
    }

    async fn delete(&self, target: &AgreementTarget, currency: Currency) {
        let (kind, reference) = target_key(target);
        self.db
            .tx(async |c| {
                sqlx::query(
                    "DELETE FROM pricing.customer_agreements
                     WHERE target_kind = $1 AND target_ref = $2 AND currency = $3",
                )
                .bind(kind)
                .bind(&reference)
                .bind(currency.name())
                .execute(&mut *c)
                .await
            })
            .await;
    }
}

// ── Promo codes (relational) ─────────────────────────────────────────────────

#[derive(sqlx::FromRow)]
struct PromoRow {
    id: String,
    code: String,
    is_active: bool,
    benefit_kind: String,
    benefit_percent: Option<Numeric>,
    benefit_amount: Option<Numeric>,
    benefit_currency: Option<String>,
    valid_from: Option<DateTime<Utc>>,
    valid_until: Option<DateTime<Utc>>,
    max_uses: Option<i32>,
    current_uses: i32,
    minimum_order_net: Option<Numeric>,
    allowed_categories: Vec<String>,
    allowed_segments: Vec<String>,
    allowed_customer_ids: Vec<String>,
    created_at: DateTime<Utc>,
}

impl PromoRow {
    fn into_domain(self) -> PromoCode {
        let benefit = match self.benefit_kind.as_str() {
            "PercentageOff" => {
                let pct = self.benefit_percent.unwrap_or_else(|| {
                    corrupt(
                        "PromoBenefit",
                        &self.benefit_kind,
                        "missing benefit_percent",
                    )
                });
                PromoBenefit::PercentageOff {
                    percent: decoded("Percentage", pct.0, Percentage::new(pct.0)),
                }
            }
            "FixedAmountOff" => {
                let (Some(amount), Some(cur)) = (self.benefit_amount, &self.benefit_currency)
                else {
                    corrupt(
                        "PromoBenefit",
                        &self.benefit_kind,
                        "missing benefit_amount / currency",
                    )
                };
                PromoBenefit::FixedAmountOff {
                    amount: Price::new(
                        Money::new(amount.0),
                        decoded("Currency", cur, Currency::from_name(cur).ok_or("unknown")),
                    ),
                }
            }
            _ => PromoBenefit::FreeDelivery {},
        };
        let segments: IndexSet<CustomerSegment> = self
            .allowed_segments
            .iter()
            .map(|s| {
                mp_platform_db::columns::enum_name(
                    "CustomerSegment",
                    s,
                    &CustomerSegment::ALL,
                    |v| segment_name(*v),
                )
            })
            .collect();
        PromoCode {
            id: decoded(
                "DiscountCodeId",
                &self.id,
                DiscountCodeId::new(self.id.clone()),
            ),
            code: decoded(
                "NonEmptyString",
                &self.code,
                NonEmptyString::new(self.code.clone()),
            ),
            benefit,
            constraints: PromoConstraints {
                valid_from: self.valid_from,
                valid_until: self.valid_until,
                max_uses: self.max_uses,
                current_uses: self.current_uses,
                minimum_order_net: Numeric::unwrap_opt(self.minimum_order_net).map(Money::new),
                allowed_categories: self
                    .allowed_categories
                    .iter()
                    .map(|c| decoded("CategoryId", c, CategoryId::new(c.clone())))
                    .collect(),
                allowed_segments: segments,
                allowed_customer_ids: self
                    .allowed_customer_ids
                    .iter()
                    .map(|c| decoded("CustomerId", c, CustomerId::new(c.clone())))
                    .collect(),
            },
            is_active: self.is_active,
            created_at: self.created_at,
        }
    }
}

const PROMO_SELECT: &str =
    "SELECT id, code, is_active, benefit_kind, benefit_percent, benefit_amount,
       benefit_currency, valid_from, valid_until, max_uses, current_uses, minimum_order_net,
       allowed_categories, allowed_segments, allowed_customer_ids, created_at
  FROM pricing.promo_codes";

struct PostgresPromoCodeRepository {
    db: Database,
}

impl PostgresPromoCodeRepository {
    async fn query(&self, where_clause: &str, arg: Option<String>) -> Vec<PromoCode> {
        let sql = format!("{PROMO_SELECT}{where_clause}");
        self.db
            .run(async |c| {
                let mut q = sqlx::query_as::<_, PromoRow>(&sql);
                if let Some(a) = &arg {
                    q = q.bind(a);
                }
                q.fetch_all(&mut *c).await
            })
            .await
            .into_iter()
            .map(PromoRow::into_domain)
            .collect()
    }
}

#[async_trait]
impl PromoCodeRepository for PostgresPromoCodeRepository {
    async fn find_by_code(&self, code: &str) -> Option<PromoCode> {
        self.query(" WHERE upper(btrim(code)) = $1", Some(normalize_code(code)))
            .await
            .into_iter()
            .next()
    }

    async fn find_by_id(&self, id: &DiscountCodeId) -> Option<PromoCode> {
        self.query(" WHERE id = $1", Some(id.value().to_string()))
            .await
            .into_iter()
            .next()
    }

    async fn list_all(&self) -> Vec<PromoCode> {
        self.query(" ORDER BY upper(btrim(code))", None).await
    }

    /// Mirrors the in-memory semantics: a promo replaces any existing one with the same id OR code.
    async fn save(&self, p: &PromoCode) {
        let (kind, percent, amount): (&str, Option<Decimal>, Option<&Price>) = match &p.benefit {
            PromoBenefit::PercentageOff { percent } => {
                ("PercentageOff", Some(percent.value()), None)
            }
            PromoBenefit::FixedAmountOff { amount } => ("FixedAmountOff", None, Some(amount)),
            PromoBenefit::FreeDelivery {} => ("FreeDelivery", None, None),
        };
        let c = &p.constraints;
        let categories = sorted_strings(c.allowed_categories.iter().map(|x| x.value()));
        let segments = sorted_strings(c.allowed_segments.iter().map(|s| segment_name(*s)));
        let customers = sorted_strings(c.allowed_customer_ids.iter().map(|x| x.value()));
        self.db
            .tx(async |conn| {
                sqlx::query(
                    "DELETE FROM pricing.promo_codes WHERE id = $1 OR upper(btrim(code)) = $2",
                )
                .bind(p.id.value())
                .bind(normalize_code(p.code.value()))
                .execute(&mut *conn)
                .await?;
                sqlx::query(
                    "INSERT INTO pricing.promo_codes
                       (id, code, is_active, benefit_kind, benefit_percent, benefit_amount, benefit_currency,
                        valid_from, valid_until, max_uses, current_uses, minimum_order_net, allowed_categories,
                        allowed_segments, allowed_customer_ids, created_at)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16)",
                )
                .bind(p.id.value())
                .bind(p.code.value())
                .bind(p.is_active)
                .bind(kind)
                .bind(Numeric::opt(percent))
                .bind(amount.map(|a| Numeric(a.amount.value())))
                .bind(amount.map(|a| a.currency.name()))
                .bind(c.valid_from)
                .bind(c.valid_until)
                .bind(c.max_uses)
                .bind(c.current_uses)
                .bind(c.minimum_order_net.map(|m| Numeric(m.value())))
                .bind(&categories)
                .bind(&segments)
                .bind(&customers)
                .bind(p.created_at)
                .execute(&mut *conn)
                .await?;
                Ok(())
            })
            .await
    }

    async fn delete(&self, id: &DiscountCodeId) {
        self.db
            .tx(async |c| {
                sqlx::query("DELETE FROM pricing.promo_codes WHERE id = $1")
                    .bind(id.value())
                    .execute(&mut *c)
                    .await
            })
            .await;
    }

    /// Atomic, race-free redemption counter (no read-modify-write in the application).
    async fn increment_usage(&self, code_id: &DiscountCodeId) {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "UPDATE pricing.promo_codes SET current_uses = current_uses + 1, updated_at = now()
                     WHERE id = $1",
                )
                .bind(code_id.value())
                .execute(&mut *c)
                .await
            })
            .await;
    }
}

// ── Cost sheets ──────────────────────────────────────────────────────────────

struct PostgresCostSheetRepository {
    db: Database,
}

#[async_trait]
impl CostSheetRepository for PostgresCostSheetRepository {
    async fn find_active(&self, currency: Currency) -> Option<Arc<ProductionCostSheet>> {
        self.db
            .run(async |c| {
                sqlx::query_scalar::<_, Json<ProductionCostSheet>>(
                    "SELECT doc FROM pricing.cost_sheets WHERE currency = $1",
                )
                .bind(currency.name())
                .fetch_optional(&mut *c)
                .await
            })
            .await
            .map(|j| Arc::new(j.0))
    }

    async fn list_all(&self) -> Vec<ProductionCostSheet> {
        self.db
            .run(async |c| {
                sqlx::query_scalar::<_, Json<ProductionCostSheet>>(
                    "SELECT doc FROM pricing.cost_sheets ORDER BY currency",
                )
                .fetch_all(&mut *c)
                .await
            })
            .await
            .into_iter()
            .map(|j| j.0)
            .collect()
    }

    async fn save(&self, s: &ProductionCostSheet) {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO pricing.cost_sheets (currency, doc) VALUES ($1, $2)
                     ON CONFLICT (currency) DO UPDATE SET doc = EXCLUDED.doc, updated_at = now()",
                )
                .bind(s.currency.name())
                .bind(Json(s))
                .execute(&mut *c)
                .await
            })
            .await;
    }
}
