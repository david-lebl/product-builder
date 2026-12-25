import {
  type Currency,
  type CustomerId,
  type CustomerTier,
  type EventBus,
  err,
  Instant,
  ManufacturingSpeed,
  type NonEmpty,
  ok,
  Result,
} from '@mpb/shared'
import type { PricingError, SinglePricingError } from './errors.ts'
import { type CustomerPriceAgreement, PromoCode } from './models.ts'
import type { PricingRepositories, ShopCapacityPort } from './ports.ts'
import { analyzeMargin, calculate, evaluatePromo, speedMultiplierSummary } from './pricing-engine.ts'
import type { PricingService, QuoteIssued } from './pricing-service.ts'

export type PricingServiceDeps = PricingRepositories & {
  /** Current shop-floor load, read on every quote. */
  capacity: ShopCapacityPort
  eventBus: EventBus
}

export function createPricingService(deps: PricingServiceDeps): PricingService {
  const { pricelists, agreements, promoCodes, costSheets, capacity, eventBus } = deps

  const quote: PricingService['quote'] = async cmd => {
    const { quoteId, subject, currency, customerId, customerSegment } = cmd
    const now = Instant.now()
    const pricelist = await pricelists.findActive(currency)
    if (!pricelist) return err({ _tag: 'PricelistNotFound', currency })
    const context = await capacity()
    const agreement = await resolveAgreement(customerId, cmd.customerTier, currency)
    const promo = cmd.promoCode === undefined ? undefined : await promoCodes.findByCode(cmd.promoCode)
    if (cmd.promoCode !== undefined && !promo) return err({ _tag: 'PromoCodeNotFound', code: cmd.promoCode })

    const calculated = calculate({
      quoteId,
      subject,
      pricelist,
      now,
      context,
      agreement,
      promo,
      promoCustomer: { customerId, customerSegment },
    })
    if (!calculated.ok) return err(combine(calculated.error))
    const q = calculated.value
    const issued: QuoteIssued = {
      _tag: 'QuoteIssued',
      quoteId,
      pricelistId: q.pricelistId,
      currency: q.currency,
      netTotal: q.netTotal,
      grossTotal: q.grossTotal,
      occurredAt: now,
    }
    await eventBus.publish(issued)
    return calculated
  }

  /** The customer's own agreement, else their tier's. */
  const resolveAgreement = async (
    customerId: CustomerId | undefined,
    tier: CustomerTier | undefined,
    currency: Currency,
  ): Promise<CustomerPriceAgreement | undefined> =>
    (customerId && (await agreements.findForCustomer(customerId, currency))) ??
    (tier && (await agreements.findForTier(tier, currency)))

  return {
    quote,

    async analyzeMargin(cmd, lowMarginThreshold) {
      const quoted = await quote(cmd)
      if (!quoted.ok) return quoted
      const costSheet = await costSheets.findActive(cmd.currency)
      if (!costSheet) return err({ _tag: 'PricelistNotFound', currency: cmd.currency })
      return analyzeMargin(cmd.subject, quoted.value, costSheet, lowMarginThreshold)
    },

    async evaluatePromoCode({ code, orderNetTotal, categoryIds, currency, customerId, customerSegment }) {
      const now = Instant.now()
      const promo = await promoCodes.findByCode(code)
      if (!promo) return err({ _tag: 'PromoCodeNotFound', code })
      const context = { now, customerId, customerSegment }
      return Result.mapError(evaluatePromo(promo, categoryIds, orderNetTotal, currency, context), combine)
    },

    redeemPromoCode: async codeId => ok(await promoCodes.incrementUsage(codeId)),

    async speedMultipliers(currency) {
      const pricelist = await pricelists.findActive(currency)
      if (!pricelist) return err({ _tag: 'PricelistNotFound', currency })
      const context = await capacity()
      return ok(ManufacturingSpeed.options.map(speed => speedMultiplierSummary(speed, pricelist, context)))
    },

    listPricelists: async () => (await pricelists.listAll()).toSorted(byCurrency),
    async savePricelist(pricelist) {
      await pricelists.save(pricelist)
      return ok(pricelist)
    },

    listAgreements: () => agreements.listAll(),
    async saveAgreement(agreement) {
      await agreements.save(agreement)
      return ok(agreement)
    },
    deleteAgreement: (target, currency) => agreements.delete(target, currency),

    listPromoCodes: async () =>
      (await promoCodes.listAll()).toSorted(
        (a, b) => Instant.compare(b.createdAt, a.createdAt) || (a.code < b.code ? -1 : a.code > b.code ? 1 : 0),
      ),
    async savePromoCode(promo) {
      let stamped = promo
      if (promo.createdAt === PromoCode.NotCreatedYet) {
        const existing = await promoCodes.findById(promo.id)
        stamped = { ...promo, createdAt: existing?.createdAt ?? Instant.now() }
      }
      await promoCodes.save(stamped)
      return ok(stamped)
    },
    async setPromoCodeActive(id, active) {
      const promo = await promoCodes.findById(id)
      if (!promo) return err({ _tag: 'PromoCodeNotFound', code: id })
      const updated = { ...promo, isActive: active }
      await promoCodes.save(updated)
      return ok(updated)
    },
    deletePromoCode: id => promoCodes.delete(id),

    listCostSheets: async () => (await costSheets.listAll()).toSorted(byCurrency),
    async saveCostSheet(sheet) {
      await costSheets.save(sheet)
      return ok(sheet)
    },
  }
}

const byCurrency = (a: { currency: Currency }, b: { currency: Currency }): number =>
  a.currency < b.currency ? -1 : a.currency > b.currency ? 1 : 0

/** A single failure as itself, several as [[PricingError]] `PricingValidationFailed`. */
const combine = (errors: NonEmpty<SinglePricingError>): PricingError =>
  errors.length === 1 ? errors[0] : { _tag: 'PricingValidationFailed', errors: [...errors] }
