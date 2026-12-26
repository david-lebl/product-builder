# Troubleshooting: Domain & Pricing

Back to [Troubleshooting Index](README.md).

---

### Price doesn't change when selecting manufacturing speed

**Symptom:** Selecting different manufacturing speeds in the UI has no effect on the displayed price.

**Cause:** `ManufacturingSpeedSurcharge` pricing rules must be present in ALL pricelists (USD, CZK, CZK Sheet). The UI uses `SamplePricelist.pricelistCzkSheet`. Without these rules, `PriceCalculator` returns `None` for speed surcharge.

**Solution:** Ensure `ManufacturingSpeedSurcharge` rules are added to all three pricelists in `SamplePricelist.scala`.

**Files:** `apps/runtime/seed/src/main/scala/mpbuilder/runtime/seed/SamplePricelist.scala`

---

### Sticker ink cost is silently zero for certain material/method combinations

**Symptom:** A sticker configuration calculates correctly for material cost but produces no ink line and an understated total price. No error is returned — the calculation simply omits the ink component.

**Cause:** `PriceCalculator` selects the ink-pricing strategy based on the material pricing rule:
- **Base-priced material** (`MaterialBasePrice`) → `InkPricingBasis.SheetOrUnit` → looks for `InkConfigurationSheetPrice`
- **Area-priced material** (`MaterialAreaPrice` / `MaterialAreaTier`) → `InkPricingBasis.Area` → looks for `InkConfigurationAreaPrice`

Large-format inkjet methods (UV inkjet, solvent inkjet, Epson 8-color) only have `InkConfigurationAreaPrice` rules. Digital and offset only have `InkConfigurationSheetPrice` rules. When a base-priced paper material (adhesiveStock, Yupo) is combined with a large-format inkjet method, or when an area-priced vinyl material is combined with digital/offset, the ink rule is not found and `inkConfigLine` is `None` (ink cost = 0, silently).

**Solution:** `SampleRules` contains two `ConfigurationConstraint` rules for the stickers category that prevent these mismatched combinations at validation time:
1. Vinyl-family materials require a large-format inkjet process (UV / solvent / extended gamut).
2. Large-format inkjet processes require a vinyl-family material.

If validation is bypassed and `PriceCalculator` is called directly, the bug still exists — the ink line will be absent. A follow-up is to return a `PricingError` instead of silently returning `None` when the ink-pricing basis and print method rules are incompatible.

**Files:** `apps/runtime/seed/src/main/scala/mpbuilder/runtime/seed/SampleRules.scala`, `modules/pricing/01-c-core/src/test/scala/...`

---

### Wrong `FoldType` / `BindingMethod` / `ManufacturingSpeed` enum variant names

**Symptom:** Compilation error `value X is not a member of object ...FoldType` (or `BindingMethod` / `ManufacturingSpeed`).

**Cause:** The actual enum cases differ from commonly assumed names.

**Correct values:**
- `FoldType`: `Half, Tri, Gate, Accordion, ZFold, RollFold, FrenchFold, CrossFold`
- `BindingMethod`: `SaddleStitch, PerfectBinding, SpiralBinding, WireOBinding, CaseBinding`
- `ManufacturingSpeed`: `Express, Standard, Economy`

---

### `PriceCalculator` match structure produces unreachable case for sheet/base pricing

**Symptom:** After adding a new priority-based match at the top of `calculateComponentBreakdown` (e.g. `areaTierRule match`), sheet-priced and base-priced materials silently fall through to `NoSizeForAreaPricing` / `NoBasePriceForMaterial` errors instead of computing correctly.

**Cause:** The pattern `someOption.orElse(anotherOption) match { case Some(x) => …; case _ => …; case None => … }` has an unreachable `case None =>` because `case _` is exhaustive. The sheet/base fallback was placed in the dead `case None` branch.

**Solution:** Use a strictly nested match structure with no wildcard `case _` at the outer level:
```scala
areaTierRule match
  case Some(tierRule) => // tier area pricing
  case None =>
    areaRule match
      case Some(areaPrice) => // flat area pricing
      case None =>
        sheetRule match
          case Some(sp) => // sheet pricing
          case None =>
            baseRule match
              case Some(bp) => // base pricing
              case None => Validation.fail(…)
```

**Files:** `modules/pricing/01-c-core/src/main/scala/mpbuilder/pricing/PricingEngine.scala`

---

### Scoring finish causes `MissingScoringPrice` pricing error in `pricelistCzkSheet`

**Symptom:** Selecting the Scoring finish in the product builder shows a pricing error "No scoring price rule found for 1 crease(s)" even though the product and pricelist appear correct.

**Cause:** `pricelistCzkSheet` (the CZK sheet-based pricelist used in the UI) was missing `ScoringCountSurcharge` rules. When a user selects the Scoring finish, the UI sets `ScoringParams(creaseCount=1)` as the default. `computeSingleFinishLine` then looks for a `ScoringCountSurcharge(1, …)` rule — and fails because the sheet pricelist only had a generic `FinishTypeSurcharge(Scoring)`, not the crease-specific rules.

**Solution:** Add `ScoringCountSurcharge(1..N, …)` and `ScoringSetupFee(…)` to `pricelistCzkSheet` in `SamplePricelist.scala`. The generic `FinishTypeSurcharge(Scoring)` can remain as a fallback for Scoring finishes without `ScoringParams`, but must NOT be the sole rule when crease-parameterised scoring is used.

**Files:** `apps/runtime/seed/src/main/scala/mpbuilder/runtime/seed/SamplePricelist.scala`
