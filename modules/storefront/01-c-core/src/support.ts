import type { ArtworkService } from '@mpb/artwork-core'
import type { CatalogService } from '@mpb/catalog-core'
import type { CompanyRegistry, CustomerService } from '@mpb/customers-core'
import type { DesignProductionService, DesignService } from '@mpb/design-core'
import type { IdentityService } from '@mpb/identity-core'
import type { ManufacturingService } from '@mpb/manufacturing-core'
import type { CartService, CheckoutOptionsService, OrderService } from '@mpb/ordering-core'
import type { PricingService } from '@mpb/pricing-core'
import { type AsyncResult, type IdSequence, Result } from '@mpb/shared'
import type { StorefrontError } from '@mpb/storefront-api'
import type { CurrencyConversionService } from './currency-conversion.ts'

/** The public services of the contexts the storefront is made of. */
export type StorefrontFacadeDeps = {
  catalog: CatalogService
  pricing: PricingService
  customers: CustomerService
  identity: IdentityService
  artwork: ArtworkService
  carts: CartService
  checkoutOptions: CheckoutOptionsService
  orders: OrderService
  manufacturing: ManufacturingService
  designs: DesignService
  production: DesignProductionService
  idSequence: IdSequence
  companyRegistry: CompanyRegistry
  /** A fixed CZK ↔ EUR rate by default. */
  currencyConversion?: CurrencyConversionService | undefined
}

export type Answer<A> = AsyncResult<A, StorefrontError>

type WrappedError = Extract<StorefrontError, { error: unknown }>

/** Waits for a context's answer and wraps its error into the facade's `tag` failure. */
export const wrap = async <T extends WrappedError['_tag'], A>(
  tag: T,
  answer: AsyncResult<A, Extract<WrappedError, { _tag: T }>['error']>,
): Answer<A> => Result.mapError(await answer, error => ({ _tag: tag, error }) as unknown as StorefrontError)
