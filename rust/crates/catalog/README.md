# mp-catalog

Rust port of the Product Catalog & Configuration bounded context:

| Rust | Scala |
|---|---|
| crate root (`lib.rs` + model files) | `modules/catalog/01-c-core` `mpbuilder.catalog` (models, `CatalogError`, `CatalogService`, `CatalogPublished`) |
| `core` (crate-private) | `mpbuilder.catalog.core` (`CatalogServiceLive`, `ConfigurationEngine`, `RuleEngine`, `GeometryResolver`, `CatalogRepository` + `cached`) |
| `memory` | `modules/catalog/02-o-memory` `CatalogMemory` |
| `db` + `migrations/V1__catalog.sql` (verbatim) | `modules/catalog/02-o-db` `CatalogDb` / `PostgresCatalogRepository` |
| serde derives | `modules/json/CatalogCodecs.scala` |

## Public API

### Constructors (wiring)

```rust
// In-memory (Scala CatalogMemory.service): starts from the given documents, supports live admin edits.
mp_catalog::memory::service(catalog: ProductCatalog, ruleset: CompatibilityRuleset) -> Arc<dyn CatalogService>

// PostgreSQL (Scala CatalogDb): JSONB documents in catalog.documents (+ append-only catalog.document_history).
mp_catalog::db::migrations() -> mp_platform_db::MigrationSet                       // schema "catalog"
mp_catalog::db::service(db: mp_platform_db::Database) -> Arc<dyn CatalogService>   // cached; reads panic if never seeded
mp_catalog::db::seed_if_empty(db: &Database, catalog: &ProductCatalog, ruleset: &CompatibilityRuleset) -> bool  // async
```

Both constructors are plain (non-async) functions. The seed documents are `rust/crates/seed/data/catalog.json`
(`ProductCatalog`) and `ruleset.json` (`CompatibilityRuleset`). Decode them with `serde_json`.

### `CatalogService` (`#[async_trait]`, `Send + Sync`, shared as `Arc<dyn CatalogService>`)

```rust
async fn get_catalog(&self) -> Arc<ProductCatalog>;
async fn get_category(&self, id: &CategoryId) -> Result<ProductCategory, CatalogError>;          // CategoryNotFound
async fn get_material(&self, id: &MaterialId) -> Result<Material, CatalogError>;                 // MaterialNotFound
async fn get_finish(&self, id: &FinishId) -> Result<Finish, CatalogError>;                       // FinishNotFound
async fn get_printing_method(&self, id: &PrintingMethodId) -> Result<PrintingMethod, CatalogError>; // PrintingMethodNotFound
async fn compatible_finishes(&self, category_id: &CategoryId, component_key: &ComponentKey, material_id: &MaterialId,
    printing_method_id: Option<&PrintingMethodId>, already_selected_finish_ids: &IndexSet<FinishId>)
    -> Result<Vec<Finish>, CatalogError>;            // Scala default Set.empty → &IndexSet::new()
async fn finish_parameter_limits(&self, category_id: &CategoryId, component_key: &ComponentKey, material_id: &MaterialId,
    printing_method_id: Option<&PrintingMethodId>) -> Result<IndexMap<FinishType, Decimal>, CatalogError>;
async fn configure(&self, cmd: &ConfigureProductCmd) -> Result<ConfigurationResult, CatalogError>;
async fn get_ruleset(&self) -> Arc<CompatibilityRuleset>;
async fn upsert_category(&self, category: ProductCategory) -> Result<ProductCatalog, CatalogError>;
async fn delete_category(&self, id: &CategoryId) -> Result<ProductCatalog, CatalogError>;      // also drops its showcase
async fn upsert_material(&self, material: Material) -> Result<ProductCatalog, CatalogError>;
async fn delete_material(&self, id: &MaterialId) -> Result<ProductCatalog, CatalogError>;      // EntityInUse("Material", …)
async fn upsert_finish(&self, finish: Finish) -> Result<ProductCatalog, CatalogError>;
async fn delete_finish(&self, id: &FinishId) -> Result<ProductCatalog, CatalogError>;          // EntityInUse("Finish", …)
async fn upsert_printing_method(&self, method: PrintingMethod) -> Result<ProductCatalog, CatalogError>;
async fn delete_printing_method(&self, id: &PrintingMethodId) -> Result<ProductCatalog, CatalogError>;
async fn upsert_showcase_listing(&self, listing: ShowcaseListing) -> Result<ProductCatalog, CatalogError>; // CategoryNotFound
async fn delete_showcase_listing(&self, category_id: &CategoryId) -> Result<ProductCatalog, CatalogError>;
async fn upsert_rule(&self, rule: CompatibilityRule) -> Result<CompatibilityRuleset, CatalogError>;
async fn delete_rule(&self, id: &RuleId) -> Result<CompatibilityRuleset, CatalogError>;         // RuleNotFound
```

- `configure` returns a single error as is and wraps several in `ConfigurationValidationFailed { errors }` (in
  Scala `Validation` order: duplicates, roles, spec requirements, then per component material / print / finishes,
  then geometry, then rule violations).
- Every admin write bumps the document version (`"2026.1"` → `"2026.2"`, `"7"` → `"8"`, `"x"` → `"x.1"`) and
  returns the new document.

### Model types (all `pub`, re-exported at the crate root)

- Ids: `RuleId`, `PresetId`, `ConfigurationId` (`string_id!`: `new` trims and rejects blank, `unchecked`, `value()`).
  Shared ids/measurements come from `mp_shared` (`CategoryId`, `MaterialId`, `FinishId`, `PrintingMethodId`,
  `StockFormatId`, `ComponentKey`, `Dimension2D`, `PositiveMm`, `Quantity`, `Grams`, …).
- String enums (`named_enum!`, `name()` / `from_name()` / `ALL`): `MaterialFamily`, `SurfaceCoating`,
  `MaterialProperty`, `PrintingProcessType` (`is_large_format_inkjet()`), `SpecialInk`, `FinishCategory`,
  `FinishType` (`category()`; also a JSON map key), `FinishSide`, `FoilColor`, `Orientation`, `FoldType`
  (`panel_layout() -> (i32, i32)`), `BindingMethod`, `CatalogGroup`, `RuleSeverity`.
- Wrapped sums (`{"Case":{…}}`; singleton cases are empty struct variants, e.g. `ProcessInk::CMYK {}`):
  `MaterialWeight` (`grammage_gsm()`), `MediaFormat`, `ProcessInk` (`channel_count()`), `FinishSidePolicy`,
  `FinishParamSchema`, `FinishParams` (`numeric_metric()`), `ProductDimensions` (`finished_bounding_box()`,
  `fold_type_opt()`; Scala field `box` is `box_size`), `DeliveryFormat`, `RuleScope`, `DimensionPredicate`,
  `QuantityPredicate`, `BindingPredicate`, `FoldPredicate`, `ComponentPredicate`, `ConfigPredicate` (both predicate
  types combine with `&`, `|`, `!`), `ImpositionResult`, `CatalogError`.
- Structs (`pub` fields, camelCase JSON): `Material` (`Material::new(...)`), `SideInk` (`new`, `blank()`,
  `grayscale()`, `cmyk()`, `cmyk_white()`, `pms(n)`, `total_channels()`, `is_blank()`, `notation()`),
  `InkConfiguration` (`new`, `unprinted()`, `cmyk4_0()`, `cmyk4_4()`, `cmyk4_1()`, `cmyk4w_0()`, `cmyk4w_4w()`,
  `mono1_0()`, `mono1_1()`, `notation()`, `is_single_sided()`, `is_double_sided()`, `max_channels_per_side()`,
  `all_special_inks()`, `uses_process()`), `PrintingMethod`, `Finish` (`Finish::new`), `FinishSelection`
  (`FinishSelection::new(id)`), `SelectedFinish` (`id()`, `finish_type()`, `side_multiplier()`), `BindingSpec`,
  `ProductSpecs` (`ProductSpecs::new(dimensions, quantity)`), `ComponentTemplate` (`new`), `SpecRequirements`
  (`Default`), `ComponentPreset`, `CategoryPreset`, `ProductCategory` (`new`, `template_for(&key)`,
  `is_multi_component()`), `ShowcaseListing`, `ProductCatalog`, `CompatibilityRule`, `CompatibilityRuleset`,
  `PrintSpec`, `ComponentSelection` (`printed(...)`, `unprinted(...)`), `ConfigureProductCmd`, `ComponentGeometry`,
  `ComponentWeight`, `WeightSummary`, `ConfiguredComponent`, `ConfiguredProduct`, `ConfigurationWarning`,
  `ConfigurationResult`.
- Scala `Set[A]` → `IndexSet<A>`, `Map[K, V]` → `IndexMap<K, V>` (re-exported: `mp_catalog::{IndexMap, IndexSet}`);
  `NonEmptyChunk` → `mp_shared::NonEmptyVec`; `BigDecimal` → `rust_decimal::Decimal`.
- Fields with Scala defaults decode when missing (`enabled` → `true`, `versionCount` → 1, `deliveryFormat` →
  `CutSingles`, `paramSchema` → `NoParams`, collections → empty); `None` is omitted when encoding.

### Errors

`CatalogError` (wrapped JSON, `PartialEq`, `thiserror`): `message()` = the Scala text (also `Display`),
`case_name()` = the Scala case name / JSON key (for `ApiConventions.statusOf`-style mapping: `*NotFound` → 404,
`EntityInUse` → 409, the rest → 400, see `rust/fixtures/catalog/CatalogError.messages.json`). Cases:
`CategoryNotFound`, `MaterialNotFound`, `FinishNotFound`, `PrintingMethodNotFound`, `CategoryDisabled`,
`MaterialDisabled`, `FinishDisabled`, `PrintingMethodDisabled`, `MissingRequiredComponent`, `UnexpectedComponent`,
`DuplicateComponent`, `MaterialNotAllowed`, `FinishNotAllowed`, `PrintingMethodNotAllowed`, `MissingPrintSpec`,
`UnexpectedPrintSpec`, `InkExceedsMethodColorLimit`, `DoubleSidedNotSupported`, `UnsupportedSpecialInk`,
`InvalidFinishSide`, `InvalidFinishParameters`, `MissingRequiredSpecification`, `FlatSizeExceedsAllStockFormats`,
`RuleViolation`, `RuleNotFound`, `EntityInUse`, `ConfigurationValidationFailed`. Implements
`IntoErrors<CatalogError>` for `validate_all!`.

### Events

`CatalogPublished { catalog_version, ruleset_version, occurred_at }` implements `mp_shared::DomainEvent`. Like in
Scala it is declared but never published.

## Tests

- `src/tests/domain_spec.rs`: `CatalogDomainSpec`, plus admin-operation and version-bump checks.
- `src/tests/contract_spec.rs`: `CatalogRepositoryContractSpec` (in-memory, PostgreSQL and cached PostgreSQL;
  load-once cache; append-only history), plus `db::service` reading its own writes.
- `src/tests/sample_catalog_validation.rs`: `SampleCatalogValidationSpec` over the seed JSON (read from
  `crates/seed/data`, no `mp-seed` dependency), plus the Scala `EntityInUse` category order.
- `src/tests/engine_details.rs`: Scala `toString` messages, decimal scales, roll/sheet imposition, defaults.
- `tests/wire_format.rs`: every file in `rust/fixtures/catalog/` (52, order-sensitive), the `CatalogError`
  messages, and byte-identical decode → re-encode of the seed `catalog.json` / `ruleset.json`.

## Deviations from Scala

- **Narrowed error types**: Scala `IO[CatalogError.CategoryNotFound, _]` getters return `Result<_, CatalogError>`.
- **Shared documents**: `get_catalog` / `get_ruleset` return `Arc<…>` (no copy per call); mutations return owned
  documents.
- **Set / Map order**: `IndexSet` / `IndexMap` keep decode or insertion order. For documents that came from the Scala
  codecs, this is Scala's iteration order, so `compatible_finishes` order, `EntityInUse.usedBy` order and
  `HashSet(…)` in messages match. Keys added by an upsert go last, where Scala would use hash order. After a
  PostgreSQL round trip, map key order follows JSONB's sorted order. Set arrays keep their order. JSON consumers
  are unaffected.
- **Duplicate components**: `DuplicateComponent` errors are reported in first-occurrence order. Scala uses `groupBy`
  hash order, which only matters when several keys are duplicated at once.
- **Kept Scala bug**: `delete_printing_method` never reports `EntityInUse`. Scala checks
  `Option[Set].contains(id)`, which is always false. This is preserved for parity; fixing it is a one-line change
  in `core/service_live.rs`.
- Decimal divisions use 28 significant digits (Java: 34). Results are rounded (4 dp waste ratio, 3 dp metres,
  2 dp grams) before they matter.
- `CartLineConfigurationRoundTripSpec` is not ported here because it tests `StorefrontTranslators`, which belongs
  to the storefront BFF crate.
