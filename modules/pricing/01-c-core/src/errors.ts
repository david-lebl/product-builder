import { absurd, ComponentKey, Currency, MaterialId, SquareMeters, tagged, variant } from '@mpb/shared'
import { z } from 'zod'
import { PricingTarget } from './models.ts'

const cases = [
  variant('PricelistNotFound', { currency: Currency }),
  variant('MissingMaterialRate', { materialId: MaterialId, componentKey: ComponentKey }),
  variant('NoMatchingAreaTier', { materialId: MaterialId, areaSqM: SquareMeters }),
  variant('MissingDiscreteParam', { target: PricingTarget, componentKey: ComponentKey }),
  variant('MissingDiscreteRate', { target: PricingTarget, paramValue: z.int() }),
  variant('MissingLinearLength', { target: PricingTarget, componentKey: ComponentKey }),
  variant('CurrencyMismatch', { expected: Currency, actual: Currency }),
  variant('PromoCodeNotFound', { code: z.string() }),
  variant('PromoCodeInactive', { code: z.string() }),
  variant('PromoCodeExpired', { code: z.string() }),
  variant('PromoCodeUsageLimitReached', { code: z.string() }),
  variant('PromoCodeNotEligible', { code: z.string(), reason: z.string() }),
] as const

const singleError = tagged(...cases)
/** Any failure but the aggregate. */
export type SinglePricingError = z.infer<typeof singleError>

const pricingError = tagged(
  ...cases,
  /** Several failures of one calculation; they never nest. */
  variant('PricingValidationFailed', { errors: z.array(singleError).min(1) }),
)
export type PricingError = z.infer<typeof pricingError>

/** Targets are quoted in error texts as the Scala stacks print them: `MaterialRate(mat-kraft,None)`. */
function targetText(t: PricingTarget): string {
  switch (t._tag) {
    case 'MaterialRate':
      return `MaterialRate(${t.materialId},${t.stockFormatId === undefined ? 'None' : `Some(${t.stockFormatId})`})`
    case 'InkRate':
      return `InkRate(${t.printingMethodId},InkBillingKey(${t.inkKey.frontNotation},${t.inkKey.backNotation}))`
    case 'FinishRate':
      return `FinishRate(${t.finishId},${t.multiplyBySides})`
    case 'FinishTypeRate':
      return `FinishTypeRate(${t.finishTypeKey},${t.multiplyBySides})`
    case 'PrintingMethodRate':
      return `PrintingMethodRate(${t.printingMethodId})`
    case 'PrintingProcessRate':
      return `PrintingProcessRate(${t.processKey})`
    case 'FoldRate':
      return `FoldRate(${t.foldKey})`
    case 'BindingRate':
      return `BindingRate(${t.bindingKey})`
    case 'CategoryRate':
      return `CategoryRate(${t.categoryId})`
    case 'GuillotineCutting':
    case 'VersionChange':
      return t._tag
    default:
      return absurd(t)
  }
}

function message(e: PricingError): string {
  switch (e._tag) {
    case 'PricelistNotFound':
      return `No active pricelist found for currency ${e.currency}`
    case 'MissingMaterialRate':
      return `No rate found for material '${e.materialId}' on component '${e.componentKey}'`
    case 'NoMatchingAreaTier':
      return `No area tier covers ${e.areaSqM} m² for material '${e.materialId}'`
    case 'MissingDiscreteParam':
      return `Discrete parameter required to price ${targetText(e.target)} on '${e.componentKey}'`
    case 'MissingDiscreteRate':
      return `No discrete rate defined for ${targetText(e.target)} with value ${e.paramValue}`
    case 'MissingLinearLength':
      return `Linear length (meters) required to price ${targetText(e.target)} on '${e.componentKey}'`
    case 'CurrencyMismatch':
      return `Currency mismatch: expected ${e.expected}, got ${e.actual}`
    case 'PromoCodeNotFound':
      return `Promo code '${e.code}' not found`
    case 'PromoCodeInactive':
      return `Promo code '${e.code}' is inactive`
    case 'PromoCodeExpired':
      return `Promo code '${e.code}' is outside its validity window`
    case 'PromoCodeUsageLimitReached':
      return `Promo code '${e.code}' has reached its usage limit`
    case 'PromoCodeNotEligible':
      return `Promo code '${e.code}' is not eligible: ${e.reason}`
    case 'PricingValidationFailed':
      return `Pricing failed with ${e.errors.length} error(s): ${e.errors.map(message).join('; ')}`
    default:
      return absurd(e)
  }
}

export const PricingError = Object.assign(pricingError, { message })
