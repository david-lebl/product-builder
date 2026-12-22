import { ArtworkError } from '@mpb/artwork-core'
import { CatalogError, PresetId } from '@mpb/catalog-core'
import { CompanyLookupError, CustomerError } from '@mpb/customers-core'
import { DesignError } from '@mpb/design-core'
import { IdentityError } from '@mpb/identity-core'
import { ManufacturingError } from '@mpb/manufacturing-core'
import { OrderError, OrderStatus, PaymentMethod } from '@mpb/ordering-core'
import { PricingError } from '@mpb/pricing-core'
import { ArtworkId, absurd, CategoryId, Currency, OrderId, tagged, variant } from '@mpb/shared'
import { z } from 'zod'

const storefrontError = tagged(
  variant('CatalogFailure', { error: CatalogError }),
  variant('PricingFailure', { error: PricingError }),
  variant('CustomerFailure', { error: CustomerError }),
  variant('IdentityFailure', { error: IdentityError }),
  variant('ArtworkFailure', { error: ArtworkError }),
  variant('DesignFailure', { error: DesignError }),
  variant('OrderFailure', { error: OrderError }),
  variant('ManufacturingFailure', { error: ManufacturingError }),
  variant('PresetNotFound', { categoryId: CategoryId, presetId: PresetId }),
  variant('NotACustomerSession'),
  variant('NotAShopperSession'),
  variant('OrderNotOwned', { orderId: OrderId }),
  variant('OrderAlreadyAcceptedForArtwork', { orderId: OrderId, status: OrderStatus }),
  variant('PaymentMethodNotAllowed', { method: PaymentMethod, reason: z.string() }),
  variant('UnsupportedCurrencyConversion', { from: Currency, to: Currency }),
  variant('DraftArtworkNotOwned', { artworkId: ArtworkId }),
  variant('CompanyLookupFailure', { error: CompanyLookupError }),
)
export type StorefrontError = z.infer<typeof storefrontError>
export const StorefrontError = Object.assign(storefrontError, {
  message: (e: StorefrontError): string => {
    switch (e._tag) {
      case 'CatalogFailure':
        return CatalogError.message(e.error)
      case 'PricingFailure':
        return PricingError.message(e.error)
      case 'CustomerFailure':
        return CustomerError.message(e.error)
      case 'IdentityFailure':
        return IdentityError.message(e.error)
      case 'ArtworkFailure':
        return ArtworkError.message(e.error)
      case 'DesignFailure':
        return DesignError.message(e.error)
      case 'OrderFailure':
        return OrderError.message(e.error)
      case 'ManufacturingFailure':
        return ManufacturingError.message(e.error)
      case 'CompanyLookupFailure':
        return CompanyLookupError.message(e.error)
      case 'PresetNotFound':
        return `Preset '${e.presetId}' not found in category '${e.categoryId}'`
      case 'NotACustomerSession':
        return 'This requires signing in with a customer account'
      case 'NotAShopperSession':
        return 'Staff sessions cannot use the storefront; continue as a guest or sign in as a customer'
      case 'OrderNotOwned':
        return `Order '${e.orderId}' does not belong to the signed-in customer`
      case 'OrderAlreadyAcceptedForArtwork':
        return `Artwork uploads are locked for order '${e.orderId}' because it is already in status ${OrderStatus.show(e.status)}`
      case 'PaymentMethodNotAllowed':
        return `Payment method ${e.method} is not allowed: ${e.reason}`
      case 'UnsupportedCurrencyConversion':
        return `Currency conversion from ${e.from} to ${e.to} is not supported`
      case 'DraftArtworkNotOwned':
        return `Artwork '${e.artworkId}' is not a draft of this session`
      default:
        return absurd(e)
    }
  },
})
