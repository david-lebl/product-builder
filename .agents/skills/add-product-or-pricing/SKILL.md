---
name: add-product-or-pricing
description: >
  Checklist for adding or modifying print products, materials, finishes,
  compatibility rules, or pricing rules across apps/runtime/seed and
  modules/{catalog,pricing,manufacturing}/01-c-core. Use when adding a new
  product category, changing pricelists, or debugging missing pricing lines.
---

# Adding a Product or Updating Pricing Rules

The domain catalog is the source of truth — the storefront, configurator, calculator, and backoffice adapt dynamically to `ProductCatalog`, `CompatibilityRuleset`, and `Pricelist`. Follow this checklist to avoid silent pricing gaps.

## 1. Key Current Locations

| Concern | File(s) |
|---|---|
| Bootstrap catalog (categories, materials, finishes, methods, presets) | `apps/runtime/seed/src/main/scala/mpbuilder/catalog/sample/SampleCatalog.scala` |
| Compatibility rules | `apps/runtime/seed/src/main/scala/mpbuilder/catalog/sample/SampleRules.scala` |
| Bootstrap pricelists (USD, CZK, CZK Sheet) | `apps/runtime/seed/src/main/scala/mpbuilder/pricing/sample/SamplePricelist.scala` |
| Agreements, promo codes, cost sheets | `apps/runtime/seed/src/main/scala/mpbuilder/pricing/sample/SamplePricingData.scala` |
| Manufacturing speed policies | `apps/runtime/seed/src/main/scala/mpbuilder/manufacturing/sample/SampleSpeedPolicies.scala` |
| Catalog / rule / geometry engines | `modules/catalog/01-c-core/src/main/scala/mpbuilder/catalog/core/` |
| Pricing engine | `modules/pricing/01-c-core/src/main/scala/mpbuilder/pricing/core/PricingEngine.scala` |
| Manufacturing workflow generation | `modules/manufacturing/01-c-core/src/main/scala/mpbuilder/manufacturing/core/ManufacturingCore.scala` |
| Visual editor product templates/overlays (if applicable) | `modules/design/01-c-core/`, `ui/studio/` |

## 2. Step-by-Step Checklist

1. **Define IDs & entities in `SampleCatalog.scala`:**
   - Use opaque smart constructors (`CategoryId.unsafe("cat-...")`, `MaterialId.unsafe("mat-...")`, `FinishId.unsafe("fin-...")`).
   - Provide **both EN and CS** in every `LocalizedString`.
   - Register every new material, finish, printing method, and category in the `ProductCatalog` maps at the bottom of `SampleCatalog.scala`.
2. **Add compatibility rules in `SampleRules.scala`:**
   - Constrain material families ↔ printing methods (e.g., vinyl materials ↔ large-format inkjet; paper materials ↔ digital/offset) so invalid combinations fail validation instead of silently producing zero ink cost.
3. **Add pricing rules to ALL pricelists in `SamplePricelist.scala`:**
   - The UI uses `SamplePricelist.pricelistCzkSheet`, while tests/API also use USD and CZK pricelists.
   - Ensure material rules (`MaterialBasePrice` / `MaterialSheetPrice` / `MaterialAreaPrice` / `MaterialAreaTier`), matching ink rules (`InkConfigurationSheetPrice` for base/sheet materials, `InkConfigurationAreaPrice` for area materials), finish surcharges (including `ScoringCountSurcharge` + `ScoringSetupFee` if Scoring is allowed), and `ManufacturingSpeedSurcharge` rules exist in **all** pricelists.
4. **Update cost sheets & speed policies (if needed):**
   - Add production cost entries in `SamplePricingData.scala` so Backoffice margin simulation works for the new material/finish.
   - Check `SampleSpeedPolicies.scala` and `ManufacturingCore.scala` if the product introduces new workflow steps.
5. **Check Design Studio / UI hardcoded category matches:**
   - Search for existing `cat-` IDs under `modules/design/` and `ui/` to see if the new product needs a template, overlay, or icon mapping.

## 3. Common Pitfalls

- **Silent zero ink cost:** Base/sheet-priced materials look for `InkConfigurationSheetPrice`; area-priced materials look for `InkConfigurationAreaPrice`. Mixing them without a compatibility rule yields `None` for the ink line.
- **Missing `ScoringCountSurcharge`:** Default scoring uses `ScoringParams(creaseCount = 1)` and fails with `MissingScoringPrice` if only a generic `FinishTypeSurcharge(Scoring)` is present in `pricelistCzkSheet`.
- **`PricingEngine` match nesting:** Keep material pricing fallbacks (`areaTier` → `area` → `sheet` → `base`) strictly nested on `None` — never use an outer `case _` that makes fallback branches unreachable.
- **Enum names:** Verify exact names in `CatalogModels.scala` / `ManufacturingApi.scala` (e.g., `FoldType`: `Half, Tri, Gate, Accordion, ZFold, RollFold, FrenchFold, CrossFold`; `BindingMethod`: `SaddleStitch, PerfectBinding, SpiralBinding, WireOBinding, CaseBinding`; `ManufacturingSpeed`: `Express, Standard, Economy`).

## 4. Verification

```bash
./mill 'modules.catalog.01-c-core.jvm.test'
./mill 'modules.pricing.01-c-core.jvm.test'
./mill apps.runtime.showcase.jvm.test
./mill ui.storefront.jvm.test
./mill ui.e2e.test
```
