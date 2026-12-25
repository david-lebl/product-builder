# Pricing System

The pricing context (`modules/pricing`) turns a configured product into an itemised quote. Prices are **data**: a pricelist
holds entries that a pure function interprets. The engine is `calculate` in
`modules/pricing/01-c-core/src/pricing-engine.ts`; it has no side effects and returns
`Result<PriceQuote, NonEmpty<SinglePricingError>>`.

`Money` is a decimal (`decimal.js-light`), never a `number`. Every line and subtotal is rounded half-up to 2 decimals as it is
produced, so the printed lines add up to the printed total.

## Pricelist

A `Pricelist` belongs to one currency and has `entries`, `volumeCurves`, `speedPolicies`, an optional `minimumOrderNet` and a
`taxPolicy` (VAT, with per-category overrides). EUR has no pricelist of its own: EUR prices are CZK prices converted by the
storefront BFF.

A `PriceEntry` combines four independent parts:

| Part | Values |
|---|---|
| `target` — what is priced | `MaterialRate`, `InkRate`, `FinishRate`, `FinishTypeRate`, `PrintingMethodRate`, `PrintingProcessRate`, `FoldRate`, `BindingRate`, `CategoryRate`, `GuillotineCutting`, `VersionChange` |
| `rate` — how it scales | see below |
| `scope` — where it applies | optional `categoryId` and/or `printingMethodId`; the most specific match wins (category + method, method, category, global), then list order |
| `phase` | `VariableDiscountable` (takes volume and speed multipliers) or `OneTimeSetup` (added after both) |

| Rate model | Charge |
|---|---|
| `PerUnit` | per flat piece |
| `PerSheet` | per press sheet; per piece when the component is not printed on sheets |
| `PerSqMeter` | per m² of the whole job, with an optional minimum billable area |
| `TieredArea` | per m²; the tier is picked by the job's area (`TotalJobArea`, default) or one piece's (`PerItemArea`) |
| `PerLinearMeter` | per metre of the finish's length parameter (rope) |
| `PerPerimeterMeter` | per metre of the piece's perimeter |
| `ByDiscreteParam` | lookup by an integer parameter (crease count, grommet spacing); `scaleByArea` multiplies by m² |
| `FlatFee` | once |

## Calculation

1. **Component charges** — material, guillotine cutting, ink, finishes.
   - A material rate for the exact stock format wins over the material-wide one.
   - A finish's own rate (`FinishRate`) wins over its type's (`FinishTypeRate`). `multiplyBySides` rates double for both sides.
   - Cutting = rate × cuts per sheet × sheets.
2. **Order charges** — printing process, category, fold, binding, extra artwork versions.
3. **Volume discount** — the most specific matching volume curve multiplies the subtotal by the tier reached. Among equally
   specific curves press sheets win over area, area over finished units; a curve whose volume is zero for the order is skipped.
4. **Production speed** — base multiplier plus surge, see [manufacturing-speed-pipeline.md](manufacturing-speed-pipeline.md).
5. **Setup fees** — one per distinct finish, printing method, fold and binding, and one per extra artwork version. A finish
   type's fee applies once, unless a finish of that type has a fee of its own. Never discounted.
6. **Minimum order** — raises the net price to `minimumOrderNet` (shown as its own line).
7. **Promo code** — percentage, fixed amount or free delivery, with validity, usage, minimum, category, segment and customer
   constraints.
8. **VAT** — net and gross totals.

Customer agreements replace or discount the rates of variable charges and can override volume curves and the minimum order; see
[b2b-agreements.md](b2b-agreements.md).

## Worked examples

From the seeded catalog and the `pl-czk-sheet` pricelist, net of VAT.

**250 premium business cards, Express** (`preset-bc-premium`: matte 350 g, digital 4/4, matte lamination on both sides, rounded
corners; 12 SRA3 sheets):

```
Coated Art Paper Matte 350gsm       16.00 × 12 sheets  =   192.00
Guillotine cutting (20 cuts/sheet)   2.00 × 12 sheets  =    24.00
Ink 4/4                              4.00 × 12 sheets  =    48.00
Matte lamination, both sides        12.00 × 12 sheets  =   144.00
Rounded corners                      0.50 × 250 pcs    =   125.00
Variable subtotal                                          533.00
Volume (12 sheets, tier 1–49)                    × 1.00 =  533.00
Express (+35 %)                                        +   186.55
Setup: lamination 300, corners 40, digital press 200   +   540.00
Net                                                      1 259.55 CZK
```

**250 tri-fold brochures, Standard** (`preset-brochure-trifold-dl`; 125 sheets):

```
Coated Art Paper Glossy 150gsm       7.00 × 125 sheets =   875.00
Guillotine cutting (1 cut/sheet)     0.10 × 125 sheets =    12.50
Ink 4/4                              4.00 × 125 sheets =   500.00
Tri-fold                             1.50 × 250 pcs    =   375.00
Variable subtotal                                        1 762.50
Volume (125 sheets, tier 50–249)                 × 0.90 = 1 586.25
Setup: digital press 200, tri-fold 100                 +   300.00
Net                                                      1 886.25 CZK
```

**One 2 × 1 m PVC banner, Standard** (`preset-banner-pvc-2x1`):

```
PVC 510 g (2 m² reaches the 2–5 m² tier)  455 × 2 m²   =   910.00
Eco-solvent ink 4/0                       300 × 2 m²   =   600.00
Grommets every 500 mm                      40 × 2 m²   =    80.00
Bungee rope                                18 × 6 m    =   108.00
Setup: eco-solvent press                               +   400.00
Net                                                      2 098.00 CZK
```

## Errors

All failures of one calculation are reported together (`PricingValidationFailed`).

| Error | When |
|---|---|
| `PricelistNotFound` | no active pricelist for the currency |
| `MissingMaterialRate` | the material has no entry |
| `NoMatchingAreaTier` | the area is below the first tier |
| `MissingDiscreteParam` / `MissingDiscreteRate` | the finish has no parameter value, or the table has no price for it |
| `MissingLinearLength` | a per-metre finish without a length |
| `CurrencyMismatch`, `PromoCode…` | promo code problems |

A missing **ink** or **finish** rate is not an error: the line is left out. Compatibility rules have to exclude combinations
without a price.

## Margin

`analyzeMargin` compares a quote's net price with a `ProductionCostSheet` and warns below cost or below a margin threshold
(15 % by default). The backoffice shows it in the margin simulator.

## Code

`modules/pricing/01-c-core/src`: `models.ts` (pricelist, quote, agreement, promo code), `pricing-engine.ts`,
`rate-evaluation.ts`, `agreement-resolver.ts`, `errors.ts`, `pricing-service.ts`. Seed prices are JSON in
`apps/runtime/seed/src/data/`. The storefront BFF translates a configured product into the `PricingSubject`
(`toPricingSubject` in `modules/storefront/01-c-core/src/translators.ts`). `golden-quotes.test.ts` checks the engine against
recorded quotes.
