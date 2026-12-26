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

Large-format inkjet methods (UV inkjet, solvent inkjet, Epson 8-color) only have `InkConfigurationAreaPrice` rules. Digital and offset only have `InkConfigurationSheetPrice` rules. When mismatched, `inkConfigLine` is `None` (ink cost = 0, silently).

**Solution:** `SampleRules` contains two `ConfigurationConstraint` rules for the stickers category that prevent these mismatched combinations at validation time (vinyl ↔ large-format inkjet). A follow-up is to return a `PricingError` instead of silently returning `None`.

**Files:** `apps/runtime/seed/src/main/scala/mpbuilder/runtime/seed/SampleRules.scala`, `modules/pricing/01-c-core/src/test/scala/...`

---

### Wrong `FoldType` / `BindingMethod` / `ManufacturingSpeed` enum variant names

**Symptom:** Compilation error `value X is not a member of object ...FoldType` (or `BindingMethod` / `ManufacturingSpeed`).

**Correct values:**
- `FoldType`: `Half, Tri, Gate, Accordion, ZFold, RollFold, FrenchFold, CrossFold`
- `BindingMethod`: `SaddleStitch, PerfectBinding, SpiralBinding, WireOBinding, CaseBinding`
- `ManufacturingSpeed`: `Express, Standard, Economy`

---

### `PriceCalculator` match structure produces unreachable case for sheet/base pricing

**Symptom:** After adding a new priority-based match at the top of `calculateComponentBreakdown`, sheet-priced and base-priced materials silently fall through to `NoSizeForAreaPricing` / `NoBasePriceForMaterial`.

**Cause:** A wildcard `case _` at the outer level makes the `case None =>` sheet/base fallback unreachable.

**Solution:** Use a strictly nested `Option` match structure with `case None =>` at each level and no outer wildcard `case _`.

**Files:** `modules/pricing/01-c-core/src/main/scala/mpbuilder/pricing/PricingEngine.scala`

---

### Scoring finish causes `MissingScoringPrice` pricing error in `pricelistCzkSheet`

**Symptom:** Selecting the Scoring finish in the product builder shows a pricing error "No scoring price rule found for 1 crease(s)".

**Cause:** `pricelistCzkSheet` was missing `ScoringCountSurcharge` rules for crease-parameterised scoring (`ScoringParams(creaseCount=1)`).

**Solution:** Add `ScoringCountSurcharge(1..N, …)` and `ScoringSetupFee(…)` to `pricelistCzkSheet` in `SamplePricelist.scala`.

**Files:** `apps/runtime/seed/src/main/scala/mpbuilder/runtime/seed/SamplePricelist.scala`
