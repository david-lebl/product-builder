import type { ChargeLine, PriceQuote } from '@mpb/pricing-core'
import {
  type AsyncResult,
  type Currency,
  type Decimal,
  type DecimalInput,
  dec,
  err,
  Money,
  ok,
  Price,
  Result,
  TaxRate,
} from '@mpb/shared'
import type { ExchangeRateQuote, PriceMatrix, ProductBuilderQuoteResult, StorefrontError } from '@mpb/storefront-api'

/** Exchange rates; may be backed by an external source (ČNB, ECB, a database) one day. */
export type ExchangeRateProvider = {
  /** What one unit of `from` is worth in `to`. */
  rate(from: Currency, to: Currency): AsyncResult<Decimal, StorefrontError>
}

const defaultCzkPerEur = dec(25)
export const ExchangeRateProvider = {
  defaultCzkPerEur,
  /** A fixed CZK ↔ EUR rate. */
  hardcoded: (czkPerEur: DecimalInput = defaultCzkPerEur): ExchangeRateProvider => ({
    rate: async (from, to) => {
      if (from === to) return ok(dec(1))
      if (from === 'CZK' && to === 'EUR') return ok(dec(1).dividedBy(dec(czkPerEur)))
      if (from === 'EUR' && to === 'CZK') return ok(dec(czkPerEur))
      return err({ _tag: 'UnsupportedCurrencyConversion', from, to })
    },
  }),
}

/** Shows prices in currencies without their own pricelist. */
export type CurrencyConversionService = {
  getExchangeRate(from: Currency, to: Currency): AsyncResult<ExchangeRateQuote, StorefrontError>
  convertMoney(amount: Money, from: Currency, to: Currency): AsyncResult<Price, StorefrontError>
  /** Converts and rounds every amount on its own; the tax is recomputed from the converted net. */
  convertQuoteResult(
    result: ProductBuilderQuoteResult,
    target: Currency,
  ): AsyncResult<ProductBuilderQuoteResult, StorefrontError>
  convertPriceMatrix(matrix: PriceMatrix, target: Currency): AsyncResult<PriceMatrix, StorefrontError>
}

type Convert = (m: Money) => Money
const convertWith =
  (rate: Decimal): Convert =>
  m =>
    Money.rounded(m.times(rate))

const convertCharge = <L extends Pick<ChargeLine, 'unitPrice' | 'total'>>(line: L, conv: Convert): L => ({
  ...line,
  unitPrice: conv(line.unitPrice),
  total: conv(line.total),
})

function convertQuote(q: PriceQuote, currency: Currency, conv: Convert): PriceQuote {
  const charge = (line: ChargeLine) => convertCharge(line, conv)
  const optional = (line: ChargeLine | undefined) => line && charge(line)
  const netTotal = conv(q.netTotal)
  const taxAmount = TaxRate.taxOnNet(q.tax.rate, netTotal)
  const grossTotal = Money.rounded(Money.add(netTotal, taxAmount))
  return {
    ...q,
    currency,
    componentQuotes: q.componentQuotes.map(c => ({
      ...c,
      materialLine: charge(c.materialLine),
      cuttingLine: optional(c.cuttingLine),
      inkLine: optional(c.inkLine),
      finishLines: c.finishLines.map(charge),
    })) as unknown as PriceQuote['componentQuotes'],
    orderCharges: q.orderCharges.map(charge),
    variableSubtotalNet: conv(q.variableSubtotalNet),
    discountedSubtotalNet: conv(q.discountedSubtotalNet),
    speedAdjustment: optional(q.speedAdjustment),
    setupFees: q.setupFees.map(charge),
    minimumAdjustment: optional(q.minimumAdjustment),
    promoDiscount: optional(q.promoDiscount),
    tax: { rate: q.tax.rate, netAmount: netTotal, taxAmount, grossAmount: grossTotal },
    netTotal,
    grossTotal,
  }
}

export function createCurrencyConversionService(
  provider: ExchangeRateProvider = ExchangeRateProvider.hardcoded(),
): CurrencyConversionService {
  return {
    getExchangeRate: async (from, to) => Result.map(await provider.rate(from, to), rate => ({ from, to, rate })),

    convertMoney: async (amount, from, to) =>
      from === to
        ? ok(Price.make(Money.rounded(amount), to))
        : Result.map(await provider.rate(from, to), rate => Price.make(convertWith(rate)(amount), to)),

    async convertQuoteResult(result, target) {
      const { effectiveQuote, walkInBaseQuote, savingsNet } = result.pricing
      if (effectiveQuote.currency === target) return ok(result)
      return Result.map(await provider.rate(effectiveQuote.currency, target), rate => {
        const conv = convertWith(rate)
        const effective = convertQuote(effectiveQuote, target, conv)
        const walkIn = walkInBaseQuote && convertQuote(walkInBaseQuote, target, conv)
        return {
          ...result,
          pricing: {
            ...result.pricing,
            effectiveQuote: effective,
            walkInBaseQuote: walkIn,
            savingsNet: walkIn
              ? Money.rounded(Money.sub(walkIn.netTotal, effective.netTotal))
              : savingsNet && conv(savingsNet),
          },
          localizedBreakdown: result.localizedBreakdown.map(l => convertCharge(l, conv)),
        }
      })
    },

    async convertPriceMatrix(matrix, target) {
      if (matrix.currency === target) return ok(matrix)
      return Result.map(await provider.rate(matrix.currency, target), rate => {
        const conv = convertWith(rate)
        return {
          ...matrix,
          currency: target,
          rows: matrix.rows.map(row => ({
            ...row,
            cells: row.cells.map(cell => {
              const netTotal = conv(cell.netTotal)
              const grossTotal = conv(cell.grossTotal)
              return {
                ...cell,
                netTotal,
                grossTotal,
                unitNet: Money.rounded(netTotal.dividedBy(row.quantity)),
                unitGross: Money.rounded(grossTotal.dividedBy(row.quantity)),
              }
            }),
          })),
        }
      })
    },
  }
}
