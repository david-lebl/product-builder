import type { ConfiguredProduct, ConfigureProductCmd } from '@mpb/catalog-core'
import type { CustomerView } from '@mpb/customers-core'
import type { PriceQuote, PriceQuoteCmd } from '@mpb/pricing-core'
import {
  type Currency,
  type Decimal,
  Decimals,
  dec,
  type Language,
  type ManufacturingSpeed,
  Money,
  ok,
  type Quantity,
  QuoteId,
  Result,
} from '@mpb/shared'
import {
  ChargeFormatter,
  type DualPriceQuote,
  type PriceMatrix,
  type PriceMatrixCell,
  type PriceMatrixRow,
  PriceMatrixTiers,
  type ProductBuilderQuoteResult,
  type SpeedTierOption,
} from '@mpb/storefront-api'
import type { CurrencyConversionService } from './currency-conversion.ts'
import { type Answer, type StorefrontFacadeDeps, wrap } from './support.ts'
import * as Translators from './translators.ts'

export type QuoteRequest = {
  /** Personalises the price (B2B agreements); absent for a walk-in guest. */
  customer: CustomerView | undefined
  cmd: ConfigureProductCmd
  currency: Currency
  /** Default `Standard`. */
  speed?: ManufacturingSpeed | undefined
  promoCode?: string | undefined
  /** Of the charge labels; default English. */
  lang?: Language | undefined
}

export type Quoting = {
  /** Configures and prices a product. */
  quote(request: QuoteRequest): Answer<ProductBuilderQuoteResult>
  priceMatrix(request: Omit<QuoteRequest, 'speed' | 'lang'>, quantities: readonly Quantity[]): Answer<PriceMatrix>
}

const MATRIX_SPEEDS: ManufacturingSpeed[] = ['Economy', 'Standard', 'Express']
const MATRIX_MAX_ROWS = 12

/** EUR has no pricelist of its own: EUR prices are CZK prices converted by the exchange rate. */
const pricelistCurrency = (currency: Currency): Currency => (currency === 'EUR' ? 'CZK' : currency)

const personalised = (customer: CustomerView | undefined): Partial<PriceQuoteCmd> => ({
  customerId: customer?.id,
  customerTier: customer?.tier,
  customerSegment: customer?.segment,
})

const dualPricing = (effectiveQuote: PriceQuote, walkInBaseQuote: PriceQuote | undefined): DualPriceQuote => {
  if (!walkInBaseQuote?.netTotal.gt(effectiveQuote.netTotal)) return { effectiveQuote, walkInBaseQuote }
  const savingsNet = Money.rounded(Money.sub(walkInBaseQuote.netTotal, effectiveQuote.netTotal))
  const savingsPercent = Decimals.round(savingsNet.dividedBy(walkInBaseQuote.netTotal).times(100), 1)
  return { effectiveQuote, walkInBaseQuote, savingsNet, savingsPercent }
}

/** Whole percents saved per piece against the smallest tier; `undefined` when nothing is saved. */
const savingsPercent = (baseline: Decimal, unitNet: Decimal): Decimal | undefined => {
  if (!baseline.gt(0)) return undefined
  const percent = Decimals.round(baseline.minus(unitNet).dividedBy(baseline).times(100), 0)
  return percent.gt(0) ? percent : undefined
}

export function createQuoting(
  { catalog, pricing, manufacturing, idSequence }: StorefrontFacadeDeps,
  conversion: CurrencyConversionService,
): Quoting {
  const nextQuoteId = async () => QuoteId.unsafe(`q-${await idSequence.next()}`)

  /** Why `product` cannot be produced at a speed; `undefined` when it can. */
  const unavailability = (product: ConfiguredProduct) => {
    const materialIds = [...new Set(product.components.map(c => c.material.id))]
    const finishTypes = product.components.flatMap(c => c.finishes.map(f => f.finish.finishType))
    const operations = new Set(finishTypes.flatMap(t => Translators.toFinishingOperation(t) ?? []))
    return async (speed: ManufacturingSpeed): Promise<string | undefined> => {
      const available = await manufacturing.checkSpeedAvailability(
        product.categoryId,
        speed,
        product.specs.quantity,
        product.components.length,
        materialIds,
        [...operations],
      )
      return available.ok ? undefined : available.error.reason
    }
  }

  const speedOptions = async (product: ConfiguredProduct, currency: Currency): Answer<SpeedTierOption[]> => {
    const multipliers = await wrap('PricingFailure', pricing.speedMultipliers(currency))
    if (!multipliers.ok) return multipliers
    const reasonFor = unavailability(product)
    return ok(
      await Promise.all(
        multipliers.value.map(async m => {
          const unavailableReason = await reasonFor(m.speed)
          return { ...m, available: unavailableReason === undefined, unavailableReason }
        }),
      ),
    )
  }

  return {
    async quote({ customer, cmd, currency, speed = 'Standard', promoCode, lang = 'En' }) {
      const priceCurrency = pricelistCurrency(currency)
      const configured = await wrap('CatalogFailure', catalog.configure(cmd))
      if (!configured.ok) return configured
      const { product } = configured.value
      const subject = Translators.toPricingSubject(product, speed)
      const request = { subject, currency: priceCurrency, promoCode }
      const effective = await wrap(
        'PricingFailure',
        pricing.quote({ ...request, ...personalised(customer), quoteId: await nextQuoteId() }),
      )
      if (!effective.ok) return effective
      let walkIn: PriceQuote | undefined
      if (customer) {
        const base = await wrap('PricingFailure', pricing.quote({ ...request, quoteId: await nextQuoteId() }))
        if (!base.ok) return base
        walkIn = base.value
      }
      const speeds = await speedOptions(product, priceCurrency)
      if (!speeds.ok) return speeds
      return conversion.convertQuoteResult(
        {
          configuration: configured.value,
          pricing: dualPricing(effective.value, walkIn),
          speedOptions: speeds.value,
          localizedBreakdown: ChargeFormatter.formatQuote(effective.value, await catalog.getCatalog(), lang),
        },
        currency,
      )
    },

    async priceMatrix({ customer, cmd, currency, promoCode }, quantities) {
      const priceCurrency = pricelistCurrency(currency)
      const requested = quantities.length > 0 ? quantities : PriceMatrixTiers.forAnchor(cmd.specs.quantity)
      const tiers = [...new Set(requested)].sort((a, b) => a - b).slice(0, MATRIX_MAX_ROWS)
      // One id draw per matrix: the cell quotes are throw-away previews, each tagged `q-<n>-<row>.<speed>`.
      const matrixId = await idSequence.next()

      /** `undefined` for a quantity the product cannot be configured in. */
      const rowOf = async (
        quantity: Quantity,
        rowIndex: number,
      ): Answer<{ row: PriceMatrixRow; unitNet: Decimal } | undefined> => {
        const configured = await catalog.configure({ ...cmd, specs: { ...cmd.specs, quantity } })
        if (!configured.ok) return ok(undefined)
        const { product } = configured.value
        const reasonFor = unavailability(product)
        const cells: PriceMatrixCell[] = []
        let unitNet = dec(0)
        let volumeMultiplier = dec(1)
        for (const [speedIndex, speed] of MATRIX_SPEEDS.entries()) {
          const unavailableReason = await reasonFor(speed)
          const quoted = await wrap(
            'PricingFailure',
            pricing.quote({
              ...personalised(customer),
              quoteId: QuoteId.unsafe(`q-${matrixId}-${rowIndex}.${speedIndex}`),
              subject: Translators.toPricingSubject(product, speed),
              currency: priceCurrency,
              promoCode,
            }),
          )
          if (!quoted.ok) return quoted
          const { netTotal, grossTotal } = quoted.value
          if (speed === 'Standard') {
            unitNet = netTotal.dividedBy(quantity)
            volumeMultiplier = quoted.value.volumeMultiplier
          }
          cells.push({
            speed,
            available: unavailableReason === undefined,
            unavailableReason,
            netTotal,
            grossTotal,
            unitNet: Money.rounded(netTotal.dividedBy(quantity)),
            unitGross: Money.rounded(grossTotal.dividedBy(quantity)),
          })
        }
        return ok({ row: { quantity, cells, volumeMultiplier }, unitNet })
      }

      const answers = Result.all(await Promise.all(tiers.map(rowOf)))
      if (!answers.ok) return answers
      const priced = answers.value.filter(r => r !== undefined)
      const rows = priced.map(({ row, unitNet }) => ({
        ...row,
        savingsVsSmallestPercent: savingsPercent(priced[0]!.unitNet, unitNet),
      }))
      return conversion.convertPriceMatrix({ currency: priceCurrency, speeds: MATRIX_SPEEDS, rows }, currency)
    },
  }
}
