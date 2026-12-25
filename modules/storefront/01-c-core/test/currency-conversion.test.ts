import { golden } from '@mpb/golden'
import { type Currency, dec, Money, Result } from '@mpb/shared'
import { PriceMatrix, ProductBuilderQuoteResult } from '@mpb/storefront-api'
import { describe, expect, it } from 'vitest'
import { createCurrencyConversionService, ExchangeRateProvider } from '../src/index.ts'

const conversion = createCurrencyConversionService()
const inCzk = <A>(schema: { parse(raw: unknown): A }, path: string, currency: (a: A) => Currency): A =>
  golden<unknown[]>(path)
    .map(raw => schema.parse(raw))
    .find(a => currency(a) === 'CZK')!

describe('currency conversion', () => {
  it('knows the CZK ↔ EUR rate only', async () => {
    const rate = async (from: Currency, to: Currency) => (await conversion.getExchangeRate(from, to)) as unknown
    expect(Result.orThrow(await conversion.getExchangeRate('EUR', 'CZK')).rate.eq(25)).toBe(true)
    expect(Result.orThrow(await conversion.getExchangeRate('CZK', 'EUR')).rate.eq('0.04')).toBe(true)
    expect(Result.orThrow(await conversion.getExchangeRate('GBP', 'GBP')).rate.eq(1)).toBe(true)
    expect(await rate('CZK', 'GBP')).toEqual({
      ok: false,
      error: { _tag: 'UnsupportedCurrencyConversion', from: 'CZK', to: 'GBP' },
    })
  })

  it('converts and rounds money, at a given rate', async () => {
    const at24 = createCurrencyConversionService(ExchangeRateProvider.hardcoded('24'))
    const eur = Result.orThrow(await at24.convertMoney(Money.unsafe(100), 'CZK', 'EUR'))
    expect([eur.amount.toString(), eur.currency]).toEqual(['4.17', 'EUR'])
    const same = Result.orThrow(await at24.convertMoney(Money.unsafe('1.005'), 'GBP', 'GBP'))
    expect(same.amount.toString()).toBe('1.01')
  })

  it('recomputes the tax of a converted quote from its converted net', async () => {
    const czk = inCzk(
      ProductBuilderQuoteResult,
      'storefront/ProductBuilderQuoteResult',
      r => r.pricing.effectiveQuote.currency,
    )
    const eur = Result.orThrow(await conversion.convertQuoteResult(czk, 'EUR'))
    const { effectiveQuote: quote } = eur.pricing
    expect(quote.currency).toBe('EUR')
    expect(quote.netTotal.eq(Money.rounded(czk.pricing.effectiveQuote.netTotal.times('0.04')))).toBe(true)
    expect(quote.tax.taxAmount.eq(Money.rounded(quote.netTotal.times(quote.tax.rate).dividedBy(100)))).toBe(true)
    expect(quote.grossTotal.eq(quote.netTotal.plus(quote.tax.taxAmount))).toBe(true)
    expect(eur.localizedBreakdown[0]!.total.eq(Money.rounded(czk.localizedBreakdown[0]!.total.times('0.04')))).toBe(
      true,
    )
    expect(await conversion.convertQuoteResult(czk, 'CZK')).toEqual({ ok: true, value: czk })
  })

  it('derives unit prices of a converted matrix from the converted totals', async () => {
    const czk = inCzk(PriceMatrix, 'storefront/PriceMatrix', m => m.currency)
    const eur = Result.orThrow(await conversion.convertPriceMatrix(czk, 'EUR'))
    expect(eur.currency).toBe('EUR')
    for (const [i, row] of eur.rows.entries())
      for (const [j, cell] of row.cells.entries()) {
        expect(cell.netTotal.eq(Money.rounded(czk.rows[i]!.cells[j]!.netTotal.times(dec('0.04'))))).toBe(true)
        expect(cell.unitNet.eq(Money.rounded(cell.netTotal.dividedBy(row.quantity)))).toBe(true)
      }
  })
})
