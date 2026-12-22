import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { Result } from '@mpb/shared'
import { CustomerPriceAgreement, Pricelist, type PriceQuote, ProductionCostSheet, PromoCode } from '../src/index.ts'
import { type CalculationInput, calculate } from '../src/pricing-engine.ts'

const dataDir = join(import.meta.dirname, '../../../../apps/runtime/seed/src/data')
export const seedJson = (name: string): unknown[] => JSON.parse(readFileSync(join(dataDir, `${name}.json`), 'utf8'))

/** The real seed data, as the recorded Scala runtime used it. */
export const seed = {
  pricelists: seedJson('pricelists-sheet-czk').map(x => Pricelist.parse(x)),
  agreements: seedJson('agreements').map(x => CustomerPriceAgreement.parse(x)),
  promoCodes: seedJson('promo-codes').map(x => PromoCode.parse(x)),
  costSheets: seedJson('cost-sheets').map(x => ProductionCostSheet.parse(x)),
}

export const quoteOf = (input: CalculationInput): PriceQuote => Result.orThrow(calculate(input))
