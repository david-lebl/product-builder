import { CustomerPriceAgreement, Pricelist, ProductionCostSheet, PromoCode } from '@mpb/pricing-core'
import { type Currency, CustomerId } from '@mpb/shared'
import agreementsJson from './data/agreements.json' with { type: 'json' }
import costSheetsJson from './data/cost-sheets.json' with { type: 'json' }
import sheetPricelistsJson from './data/pricelists-sheet-czk.json' with { type: 'json' }
import unitPricelistsJson from './data/pricelists-unit-czk.json' with { type: 'json' }
import promoCodesJson from './data/promo-codes.json' with { type: 'json' }

/** The one of `values` in `currency`; the seed files hold one per currency. */
const inCurrency = <A extends { currency: Currency }>(values: readonly A[], currency: Currency): A => {
  const found = values.find(v => v.currency === currency)
  if (!found) throw new Error(`No ${currency} seed value`)
  return found
}

const unitPricelists = unitPricelistsJson.map(p => Pricelist.parse(p))
const sheetPricelists = sheetPricelistsJson.map(p => Pricelist.parse(p))

export const SamplePricelist = {
  pricelistUsd: inCurrency(unitPricelists, 'USD'),
  /** Materials priced per piece. */
  pricelistCzk: inCurrency(unitPricelists, 'CZK'),
  /** Materials priced per press sheet, plus cutting. */
  pricelistCzkSheet: inCurrency(sheetPricelists, 'CZK'),
  /** The active pricelist of each currency. */
  defaultPricelists: (useSheetCzk = true): Pricelist[] => (useSheetCzk ? sheetPricelists : unitPricelists),
}

export const SampleAgreements = {
  printShopProId: CustomerId.unsafe('cust-print-shop-pro'),
  graphicDesignCoId: CustomerId.unsafe('cust-graphic-design-co'),
  megaCorpId: CustomerId.unsafe('cust-mega-corp'),
  all: agreementsJson.map(a => CustomerPriceAgreement.parse(a)),
}

export const SamplePromoCodes = { all: promoCodesJson.map(p => PromoCode.parse(p)) }

const costSheets = costSheetsJson.map(s => ProductionCostSheet.parse(s))
export const SampleCostSheets = {
  costSheetUsd: inCurrency(costSheets, 'USD'),
  costSheetCzk: inCurrency(costSheets, 'CZK'),
  all: costSheets,
}
