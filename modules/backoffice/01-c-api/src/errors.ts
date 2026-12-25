import { ArtworkError } from '@mpb/artwork-core'
import { CatalogError, PresetId } from '@mpb/catalog-core'
import { CompanyLookupError, CustomerError } from '@mpb/customers-core'
import { DesignError } from '@mpb/design-core'
import { EmployeeRole, IdentityError } from '@mpb/identity-core'
import { OrderError } from '@mpb/ordering-core'
import { PricingError } from '@mpb/pricing-core'
import { absurd, CategoryId, list, tagged, variant } from '@mpb/shared'
import { z } from 'zod'

const backofficeError = tagged(
  variant('Unauthenticated', { reason: z.string().default('Authentication required') }),
  variant('Forbidden', { requiredRoles: list(EmployeeRole), actualRoles: list(EmployeeRole) }),
  variant('NotAnEmployeeSession'),
  variant('CatalogFailure', { error: CatalogError }),
  variant('PricingFailure', { error: PricingError }),
  variant('CustomerFailure', { error: CustomerError }),
  variant('IdentityFailure', { error: IdentityError }),
  variant('OrderFailure', { error: OrderError }),
  variant('ArtworkFailure', { error: ArtworkError }),
  variant('DesignFailure', { error: DesignError }),
  variant('CompanyLookupFailure', { error: CompanyLookupError }),
  variant('PresetNotFound', { categoryId: CategoryId, presetId: PresetId }),
)
export type BackofficeError = z.infer<typeof backofficeError>
export const BackofficeError = Object.assign(backofficeError, {
  Unauthenticated: (reason = 'Authentication required'): BackofficeError => ({ _tag: 'Unauthenticated', reason }),
  message: (e: BackofficeError): string => {
    switch (e._tag) {
      case 'Unauthenticated':
        return e.reason
      case 'Forbidden':
        return (
          `Access denied: requires one of [${e.requiredRoles.join(', ')}], ` +
          `but caller has [${e.actualRoles.join(', ')}]`
        )
      case 'NotAnEmployeeSession':
        return 'Backoffice requires an employee account'
      case 'CatalogFailure':
        return CatalogError.message(e.error)
      case 'PricingFailure':
        return PricingError.message(e.error)
      case 'CustomerFailure':
        return CustomerError.message(e.error)
      case 'IdentityFailure':
        return IdentityError.message(e.error)
      case 'OrderFailure':
        return OrderError.message(e.error)
      case 'ArtworkFailure':
        return ArtworkError.message(e.error)
      case 'DesignFailure':
        return DesignError.message(e.error)
      case 'CompanyLookupFailure':
        return CompanyLookupError.message(e.error)
      case 'PresetNotFound':
        return `Preset '${e.presetId}' not found in category '${e.categoryId}'`
      default:
        return absurd(e)
    }
  },
})
