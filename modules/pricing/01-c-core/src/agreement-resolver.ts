import { type CategoryId, type Currency, Percentage } from '@mpb/shared'
import { type CustomerPriceAgreement, type PriceEntry, type PricingTarget, RateModel } from './models.ts'

/** The agreement when it applies to prices in `currency`. */
export const applicableAgreement = (
  agreement: CustomerPriceAgreement | undefined,
  currency: Currency,
): CustomerPriceAgreement | undefined => (agreement?.currency === currency ? agreement : undefined)

/** The rate a customer pays for `entry` in an order of `categoryId`.
 *
 * Precedence: fixed material rate > material % / finish % > category % > global %. One-time setup fees are fixed
 * operational costs and never discounted. Evaluated only for the entries a quote uses, so an agreement costs no copy of
 * the pricelist.
 */
export function agreedRate(entry: PriceEntry, ag: CustomerPriceAgreement, categoryId: CategoryId): RateModel {
  if (entry.phase === 'OneTimeSetup') return entry.rate
  if (entry.target._tag === 'MaterialRate') {
    const fixed = ag.fixedMaterialRates[entry.target.materialId]
    if (fixed) return fixed
  }
  const percent = specificDiscount(entry.target, ag) ?? ag.categoryDiscounts[categoryId] ?? ag.globalDiscount
  return percent === undefined
    ? entry.rate
    : RateModel.mapMoney(entry.rate, amount => Percentage.applyDiscount(percent, amount))
}

function specificDiscount(target: PricingTarget, ag: CustomerPriceAgreement): Percentage | undefined {
  if (target._tag === 'MaterialRate') return ag.materialDiscounts[target.materialId]
  if (target._tag === 'FinishRate') return ag.finishDiscounts[target.finishId]
  return undefined
}
