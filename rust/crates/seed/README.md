# mp-seed

Rust port of `apps/runtime/seed` — the bootstrap data every runtime starts from, production included: product
catalog, compatibility rules, pricelists, B2B price agreements, promo codes, production cost sheets and the
manufacturing speed policies.

The data is **not** re-declared in Rust. `data/*.json` is what the Scala exporter wrote from the Scala objects
(`./mill apps.server.dev.test.runMain mpbuilder.rustfixtures.ExportRustFixtures rust`, see
`rust/fixtures/README.md`); the files are embedded with `include_str!`, decoded once (`LazyLock`) with the context
crates' serde types, and every accessor returns an owned clone. Depends on `mp-shared`, `mp-catalog`, `mp-pricing`,
`mp-manufacturing`.

## API

| Function | Scala | Value |
|---|---|---|
| `catalog() -> ProductCatalog` | `SampleCatalog.catalog` | version `2026.1`; 15 categories (all with presets), 50 materials, 29 finishes, 9 printing methods, 15 showcases |
| `ruleset() -> CompatibilityRuleset` | `SampleRules.ruleset` | 40 rules |
| `default_pricelists(use_sheet_czk: bool) -> Vec<Pricelist>` | `SamplePricelist.defaultPricelists(useSheetCzk).values.toList` | `[pl-usd-standard, pl-czk-sheet]` (true: production & showcase default) / `[pl-usd-standard, pl-czk-unit]` |
| `pricelist_usd()`, `pricelist_czk()`, `pricelist_czk_sheet() -> Pricelist` | `SamplePricelist.pricelistUsd` / `pricelistCzk` / `pricelistCzkSheet` | |
| `agreements() -> Vec<CustomerPriceAgreement>` | `SampleAgreements.all` | 20 |
| `promo_codes() -> Vec<PromoCode>` | `SamplePromoCodes.all` | 21 (SAVE5…, FLAT100, VIP25, OLDCODE, UPCOMING, USED100, DISABLED, CARDS10, …) |
| `cost_sheets() -> Vec<ProductionCostSheet>` | `List(SampleCostSheets.costSheetUsd, costSheetCzk)` | USD, CZK |
| `cost_sheet_usd()`, `cost_sheet_czk() -> ProductionCostSheet` | `SampleCostSheets.costSheetUsd` / `costSheetCzk` | |
| `speed_policies() -> Vec<SpeedAvailabilityPolicy>` | `SampleSpeedPolicies.all` | 10 Express policies |

`ids` — well-known ids as typed constructors (Scala `SampleCatalog.*Id`, `SampleAgreements.*Id`):
`ids::business_cards() -> CategoryId` (= `businessCardsId`), all 15 categories (`flyers`, `brochures`, `banners`,
`packaging`, `booklets`, `calendars`, `postcards`, `stickers`, `roll_ups`, `tshirts`, `eco_bags`, `pin_badges`,
`cups`, `free`), all 50 materials (`coated300gsm`, `coated_glossy170gsm`, `pvc510g`, `roll_up_stand_premium`, …),
9 printing methods (`digital`, `offset`, `uv_inkjet`, `solvent_inkjet`, `epson8_color`, …), 29 finishes
(`matte_lamination`, `grommets`, `gum_rope`, …), 3 stock formats (`sra3_format`, `b2_format`, `roll1600_format`),
the 7 agreement customers (`print_shop_pro`, `graphic_design_co`, `mega_corp`, `event_agency`, `ad_studio`,
`startup_hub`, `packaging_ltd`), and the pricelist id strings `ids::PRICELIST_USD` / `PRICELIST_CZK` /
`PRICELIST_CZK_SHEET`. Entities themselves come from the catalog (`catalog().materials[&ids::kraft()]`).

### Wiring (Scala `MemoryAdapters` / `PostgresRuntime.seedCatalogAndPricingIfEmpty` / `PostgresAdapters`)

```rust
let catalog = mp_catalog::memory::service(mp_seed::catalog(), mp_seed::ruleset());
let pricing = mp_pricing::memory::service(bus.clone(), capacity,
    mp_seed::default_pricelists(true), mp_seed::agreements(), mp_seed::promo_codes(), mp_seed::cost_sheets());
let manufacturing = mp_manufacturing::memory::service(bus, employees, machines, mp_seed::speed_policies());

// production bootstrap (only when empty)
mp_catalog::db::seed_if_empty(&db, &mp_seed::catalog(), &mp_seed::ruleset()).await;
mp_pricing::db::seed_if_empty(&db, &mp_seed::default_pricelists(true), &mp_seed::agreements(),
    &mp_seed::promo_codes(), &mp_seed::cost_sheets()).await;
```

## Tests

- `tests/seed_data.rs` — every file decodes and re-encodes to the same JSON value (proves no field is lost), every
  data file is exposed, counts and spot checks against the Scala sources (catalog sizes, every `ids::` category /
  sample ids present, 40 rules, pricelist ids & currencies per mode, 20 agreements, 21 promo codes, cost-sheet
  currencies, speed-policy limits).
- `tests/sample_pricing.rs` — full port of `SamplePricingCalculationSpec` through the real services: **every preset
  of all 15 categories prices cleanly** in USD, CZK unit and CZK SRA3 sheet pricelists; business cards SRA3
  imposition / cutting / setup / lamination / VAT; PVC banner tiers, grommets, rope; roll-up & travel mug; B2B
  agreements, every promo constraint case, Express surge 1.70 under `ManualClock` and margin analysis. Products are
  configured by `mp_catalog`'s `CatalogService` and translated with the test-only port of
  `DomainBridges.presetToConfigureCmd` / `toPricingSubject` (+ `ShowcaseFacade.configureAndQuote` /
  `pricePreset`, `ShowcaseTestEnv.catalogAndPricing`) in `tests/common/mod.rs`. (Production code translates in the
  storefront BFF, `StorefrontTranslators`.)

## Left out

- The Scala `Sample*` objects also expose individual entities (`SampleCatalog.coated300gsm`, `allCoatedPapers`,
  `SamplePromoCodes.save10`, …); only ids and the documents are exposed here — look entities up in the documents.
- `DomainBridges.toProductSnapshot` / `toLinePriceSnapshot` / `toPreflightRequirement` / `toProductionSpec` /
  `toFinishingOperation` (ordering / artwork / manufacturing bridges) are not needed by these specs and belong with
  the showcase / BFF specs.
