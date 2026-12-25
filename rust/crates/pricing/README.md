# mp-pricing

Rust port of `modules/pricing/01-c-core` (models, errors, `PricingService`, `PricingEngine`, `AgreementResolver`,
`CachedPricingRepositories`, ports, `PricingServiceLive`), `02-o-memory` (`PricingMemory`), `02-o-db`
(`PostgresPricingRepositories` / `PricingDb`, migration `V1__pricing.sql` copied verbatim) and the serde encodings of
`modules/json/PricingCodecs.scala`. Depends only on `mp-shared` and `mp-platform-db`.

| Module | Scala source |
|---|---|
| `models` (re-exported at the root) | `PricingModels.scala` |
| `error` (`PricingError`) | `PricingError.scala` |
| `service` (`PricingService`, commands, `QuoteIssued`, capacity supplier) | `PricingService.scala`, `ShopCapacityPort` |
| `core::{engine, agreement_resolver, ports, cached, service_live}` (crate-private) | `core/*` |
| `memory` | `02-o-memory/PricingMemory.scala` |
| `db` | `02-o-db/PostgresPricingRepositories.scala` |

## Public API

### Constructors

```rust
// Scala PricingMemory.service(bus, capacity, pricelists, agreements, promoCodes, costSheets)
pub fn mp_pricing::memory::service(
    event_bus: EventBus,
    capacity: CapacitySupplier,
    pricelists: Vec<Pricelist>,
    agreements: Vec<CustomerPriceAgreement>,
    promo_codes: Vec<PromoCode>,
    cost_sheets: Vec<ProductionCostSheet>,
) -> Arc<dyn PricingService>;

// Scala PricingDb.service(db, bus, capacity): pricelists / agreements / cost sheets cached in memory
// (CachedValue, invalidated by the service's own writes); promo codes always read from PostgreSQL.
pub fn mp_pricing::db::service(db: Database, event_bus: EventBus, capacity: CapacitySupplier) -> Arc<dyn PricingService>;
pub fn mp_pricing::db::migrations() -> mp_platform_db::MigrationSet;          // schema "pricing", V1__pricing.sql
pub async fn mp_pricing::db::seed_if_empty(db: &Database, pricelists: &[Pricelist],
    agreements: &[CustomerPriceAgreement], promo_codes: &[PromoCode], cost_sheets: &[ProductionCostSheet]) -> bool;
```

Both constructors are synchronous (the Scala `UIO` only allocated `Ref`s / `CachedValue`s; the caches load lazily).

### Capacity supplier (Scala by-name `capacity: => UIO[DynamicPricingContext]`)

```rust
pub type CapacitySupplier = Arc<dyn Fn() -> BoxFuture<'static, DynamicPricingContext> + Send + Sync>;
pub fn capacity_from<F, Fut>(f: F) -> CapacitySupplier          // F: Fn() -> Fut + Send + Sync + 'static,
                                                                // Fut: Future<Output = DynamicPricingContext> + Send + 'static
pub fn constant_capacity(ctx: DynamicPricingContext) -> CapacitySupplier
```

Called once per `quote` / `analyze_margin` / `speed_multipliers` (re-evaluated every time, like the by-name
parameter). `DynamicPricingContext::default()` = utilisation 0, no busy periods, cap 2 (no surge).

### `PricingService` (`#[async_trait]`, `Send + Sync`, shared as `Arc<dyn PricingService>`)

```rust
async fn quote(&self, cmd: &PriceQuoteCmd) -> Result<PriceQuote, PricingError>;
async fn analyze_margin(&self, cmd: &PriceQuoteCmd, low_margin_threshold: Percentage) -> Result<MarginAnalysis, PricingError>;
async fn evaluate_promo_code(&self, cmd: &EvaluatePromoCmd) -> Result<PromoEvaluation, PricingError>;
async fn redeem_promo_code(&self, code_id: &DiscountCodeId) -> Result<(), PricingError>;   // never fails
async fn speed_multipliers(&self, currency: Currency) -> Result<Vec<SpeedMultiplierSummary>, PricingError>; // only PricelistNotFound
async fn list_pricelists(&self) -> Vec<Pricelist>;                                   // sorted by currency name
async fn save_pricelist(&self, pricelist: Pricelist) -> Result<Pricelist, PricingError>;
async fn list_agreements(&self) -> Vec<CustomerPriceAgreement>;
async fn save_agreement(&self, agreement: CustomerPriceAgreement) -> Result<CustomerPriceAgreement, PricingError>;
async fn delete_agreement(&self, target: &AgreementTarget, currency: Currency);
async fn list_promo_codes(&self) -> Vec<PromoCode>;                                  // newest createdAt first, then code
async fn save_promo_code(&self, promo: PromoCode) -> Result<PromoCode, PricingError>;  // stamps createdAt == EPOCH
async fn set_promo_code_active(&self, id: &DiscountCodeId, active: bool) -> Result<PromoCode, PricingError>;
async fn delete_promo_code(&self, id: &DiscountCodeId);
async fn list_cost_sheets(&self) -> Vec<ProductionCostSheet>;                        // sorted by currency name
async fn save_cost_sheet(&self, sheet: ProductionCostSheet) -> Result<ProductionCostSheet, PricingError>;
```

- `pub const DEFAULT_LOW_MARGIN_THRESHOLD: Percentage` (15) = the Scala default argument of `analyzeMargin`.
- `quote`: pricelist of `cmd.currency` (else `PricelistNotFound`), capacity, agreement (specific customer first,
  then tier default), promo by code (case-insensitive; else `PromoCodeNotFound(code)`), engine. One engine error is
  returned as itself, several as `PricingValidationFailed { errors }` (Scala order). Publishes `QuoteIssued`.
  Time comes from `mp_shared::time::now()` (pin with `ManualClock`).
- `analyze_margin`: no cost sheet for the currency → `PricelistNotFound` (as in Scala).

Commands (serde camelCase like everything else):

```rust
pub struct PriceQuoteCmd { quote_id: QuoteId, subject: PricingSubject, currency: Currency,
    customer_id: Option<CustomerId>, customer_tier: Option<CustomerTier>,
    customer_segment: Option<CustomerSegment>, promo_code: Option<String> }   // PriceQuoteCmd::new(id, subject, currency)
pub struct EvaluatePromoCmd { code: String, order_net_total: Money, category_ids: IndexSet<CategoryId>,
    currency: Currency, customer_id: Option<CustomerId>, customer_segment: Option<CustomerSegment> }
```

### Domain event

```rust
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QuoteIssued { quote_id: QuoteId, pricelist_id: PricelistId, currency: Currency,
    net_total: Money, gross_total: Money, occurred_at: Instant }   // impl mp_shared::DomainEvent
```

### Key model types (all `pub` fields, `Clone + PartialEq + Eq + Serialize + Deserialize`)

- Ids: `PriceEntryId` (`string_id!`).
- Pricelist: `Pricelist { id, version, currency, entries: Vec<PriceEntry>, volume_curves: Vec<VolumeCurve>,
  speed_policies: BTreeMap<ManufacturingSpeed, SpeedSurchargePolicy>, minimum_order_net: Option<Money>, tax_policy:
  TaxPolicy }`, `PriceEntry { id, target: PricingTarget, scope: PricingScope, phase: ChargePhase, rate: RateModel }`
  (`PriceEntry::new` = global scope, `VariableDiscountable`), `PricingScope` (`global()`, `for_category`,
  `for_method`, `for_category_and_method`, `matches`, `specificity`), `RateModel` (`PerUnit{rate}`, `PerSheet{rate}`,
  `PerSqMeter{rate, min_billable_area}`, `TieredArea{tiers: NonEmptyVec<AreaTier>, basis}`, `PerLinearMeter{rate}`,
  `PerPerimeterMeter{rate}`, `ByDiscreteParam{rates: BTreeMap<i32, Money>, scale_by_area}`, `FlatFee{amount}`;
  `map_money`), `PricingTarget` (`MaterialRate{material_id, stock_format_id}`, `InkRate{printing_method_id, ink_key}`,
  `FinishRate{finish_id, multiply_by_sides}`, `FinishTypeRate{finish_type_key, multiply_by_sides}`,
  `PrintingMethodRate`, `PrintingProcessRate`, `FoldRate`, `BindingRate`, `CategoryRate`, `GuillotineCutting {}`,
  `VersionChange {}`; `Display` = Scala `toString`), `InkBillingKey::new(front, back)`, `AreaTier`,
  `AreaTierBasis`, `ChargePhase`, `VolumeBasis`, `VolumeTier`, `VolumeCurve`, `QueueThreshold`,
  `BusyPeriodMultiplier`, `SpeedSurchargePolicy`, `TaxPolicy` (`new`, `rate_for`).
- Subject (ACL input built by the BFFs from a configured product): `PricingSubject { category_id, quantity,
  version_count, components: NonEmptyVec<PricingComponent>, fold_key, binding_key, speed }` (`PricingSubject::new(cat,
  qty, comps)` = 1 version, no fold/binding, `Standard`), `PricingComponent { key, material_id, stock_format_id,
  printing_method_id, printing_process_key, ink_key, units_per_product, total_flat_units, sheets_used,
  guillotine_cuts_per_sheet, area_per_unit_sq_m, perimeter_per_unit_m, finishes }`, `PricingFinish { finish_id,
  finish_type_key, side_multiplier, discrete_param, linear_meters }` (`PricingFinish::new(id, type_key)`),
  `DynamicPricingContext`.
- Agreements: `AgreementTarget::{SpecificCustomer{customer_id}, TierDefault{tier}}`, `CustomerPriceAgreement`
  (`new(target, currency)` = no discounts).
- Promo codes: `PromoCode { id, code: NonEmptyString, benefit, constraints, is_active, created_at }`
  (`lifecycle_status(now)`), `PromoBenefit::{PercentageOff{percent}, FixedAmountOff{amount: Price}, FreeDelivery {}}`,
  `PromoConstraints` (`Default`; sets are `IndexSet`s), `PromoLifecycleStatus`, `PromoContext`, `PromoEvaluation`,
  `pub const EPOCH: Instant` (Scala `Instant.EPOCH`, the "unstamped" `createdAt`).
- Quote output: `PriceQuote`, `ComponentQuote` (`total_net()`), `ChargeLine`, `ChargeKind` (14 cases),
  `TaxSummary`, `SpeedMultiplierSummary`.
- Margin: `ProductionCostSheet { currency, entries: Vec<CostEntry>, overhead_factor }`, `CostEntry`,
  `MarginAnalysis`, `MarginWarning::{BelowProductionCost{shortfall}, LowMargin{actual_percent, threshold_percent}}`.

### Errors

`PricingError` (wrapped JSON sum, `thiserror`, `message()` = `Display` = the exact Scala text): `PricelistNotFound
{currency}`, `MissingMaterialRate {material_id, component_key}`, `NoMatchingAreaTier {material_id, area_sq_m}`,
`MissingDiscreteParam {target, component_key}`, `MissingDiscreteRate {target, param_value}`, `MissingLinearLength
{target, component_key}`, `CurrencyMismatch {expected, actual}`, `PromoCodeNotFound {code}`, `PromoCodeInactive
{code}`, `PromoCodeExpired {code}`, `PromoCodeUsageLimitReached {code}`, `PromoCodeNotEligible {code, reason}`,
`PricingValidationFailed {errors: NonEmptyVec<PricingError>}`.

## Wire format

Matches `PricingCodecs.scala` (proved by `tests/wire_format.rs`: every file of `rust/fixtures/pricing/` incl.
`PricingError.messages.json`, and decode → re-encode equality of `crates/seed/data/{pricelists-sheet-czk,
pricelists-unit-czk,agreements,promo-codes,cost-sheets}.json`). Fields with Scala defaults are always written and
default when missing (`scope: {}`, `phase`, `multiplyBySides`, `basis: "TotalJobArea"`, `scaleByArea`,
`sideMultiplier`, `versionCount`, `speed`, `subjectToSurge`, `currentUses`, `createdAt`, `overheadFactor`, the
`DynamicPricingContext` fields). `ByDiscreteParam.rates` is an object keyed by the integer as a string.

## Tests

- `src/tests/domain.rs` — `PricingDomainSpec` (5 scenarios) + error-accumulation order and decimal-scale checks.
- `src/tests/contract.rs` — `PricingRepositoryContractSpec`: every scenario against in-memory, PostgreSQL and cached
  PostgreSQL repositories, the "cached documents are read once" block-count check, plus `seed_if_empty` / `db::service`.
- `tests/wire_format.rs` — fixtures + seed round trips, defaults, `PricingTarget` `Display`.
- `tests/sample_pricing.rs` — `SamplePricingCalculationSpec` over the seed JSON with hand-built subjects (business
  cards imposition/cutting/setup/lamination/VAT, PVC banner tiers/grommets/rope, roll-up & cup, agreements + all promo
  constraint cases + Express surge 1.70 + margin), plus service behaviour (`QuoteIssued`, error wrapping, promo
  stamping/sorting/activation, `speed_multipliers`).

## Deviations / left out

- Repository ports are `pub(crate)` with no default methods; `find_active` returns `Option` and the service maps it to
  `PricelistNotFound` (Scala: `IO[PricelistNotFound, Pricelist]`). The in-memory adapter types are crate-private too
  (only `memory::service` is public, like the Scala API used by wiring).
- `speed_multipliers` returns `Result<_, PricingError>` (Scala narrows the error type to `PricelistNotFound`).
- Scala default arguments become explicit parameters / helper constructors (`DEFAULT_LOW_MARGIN_THRESHOLD`,
  `PriceQuoteCmd::new`, `PricingSubject::new`, …); commands are passed by reference.
- `Set`s are `indexmap::IndexSet` (decode order kept, order-insensitive equality); PostgreSQL stores them sorted
  like Scala.
- Scala `maxBy` / `BigDecimal.min` / `max` tie-breaking (first element / receiver) is reproduced explicitly since it
  decides which decimal scale reaches the wire; `NoMatchingAreaTier` prints the area like Java `BigDecimal.toString`.
- Cached repositories hold `Arc<Vec<_>>` copies; invalidation happens when the write finishes (also on panic /
  cancellation, = Scala `ensuring`).
- Left for the integration wave (needs `mp-catalog`): the "every preset across all 15 categories prices cleanly"
  scenario of `SamplePricingCalculationSpec` and building subjects from real configurations (the BFF translator
  `toPricingSubject` lives in `mp-storefront` / `mp-backoffice`).
