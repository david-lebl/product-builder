# Production Speed: Price, Availability & Deadline

The shopper picks `Express`, `Standard` or `Economy`. The choice affects the price, may be unavailable for a product, and sets
the order's deadline and its priority in production.

## Price

Each pricelist has a `SpeedSurchargePolicy` per speed. In the seed:

| Speed | Base multiplier | Surge by shop utilisation |
|---|---|---|
| Express | × 1.35 | +0.10 from 50 %, +0.15 from 70 %, +0.25 from 85 % |
| Standard | × 1.00 | +0.05 from 70 %, +0.10 from 85 % |
| Economy | × 0.85 | none |

- Every threshold reached adds up (Express at 75 % utilisation: 1.35 + 0.10 + 0.15 = 1.60).
- Named busy periods can add more (`busyPeriods` of `assembleApp`; none are configured).
- The surged multiplier is capped at 2.0 (`expressMultiplierCap`).
- It multiplies the volume-discounted subtotal; setup fees are not affected.
- A pricelist without a policy for a speed prices it like Standard, without an error.

**Utilisation** comes from manufacturing (`ManufacturingService.currentCapacity`): for each station with an online machine,
ready and running steps ÷ (online machines × 4), at most 1; the shop's utilisation is the average over those stations.
`ManufacturingCapacityBridge` (`apps/runtime/wiring`) passes it to pricing. Accepted orders do not create production jobs yet, so
outside tests the utilisation stays at 0 and no surge applies.

## Availability

`ManufacturingService.checkSpeedAvailability` applies the category's `SpeedAvailabilityPolicy`: enabled, maximum quantity,
maximum components, blocked materials and blocked finishing operations. No policy means available. The seed
(`apps/runtime/seed/src/data/speed-policies.json`) limits Express, e.g. business cards to 2 000 pieces without embossing or
foil. The configurator disables an unavailable speed and shows the reason. High utilisation raises the Express price but does
not withdraw it.

## Deadline and priority

`OrderPriority` (`modules/ordering/01-c-core/src/lines.ts`) derives the deadline from the time the order was placed: Express
24 h, Standard 72 h, Economy 120 h. An order takes the earliest deadline and the most urgent priority of its lines. Weekends,
opening hours and queues are not taken into account. In manufacturing the speed becomes the workflow's priority (`Rush`,
`Normal`, `Low`).

The calculator widget shows indicative ranges instead (1–2, 3–5 and 6–10 business days).

A completion estimate based on station queues, working hours and cut-off times is described in
[../archive/express-manufacturing-analysis.md](../archive/express-manufacturing-analysis.md); it is not implemented.
`SpeedAvailabilityPolicy.additionalLeadTimeDays` and `WorkingHours` exist in the model but nothing uses them yet.

## Code

| What | Where |
|---|---|
| Multiplier | `speedMultiplierSummary` in `modules/pricing/01-c-core/src/pricing-engine.ts` |
| Capacity, availability | `modules/manufacturing/01-c-core/src/service.ts` |
| Speed options of a quote | `modules/storefront/01-c-core/src/quoting.ts` |
| Configurator step | `ui/configurator/src/views/speed-card.tsx` |
