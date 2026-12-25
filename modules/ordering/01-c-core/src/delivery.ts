import {
  Address,
  Currency,
  DecimalSchema,
  LocalizedString,
  Money,
  NonEmptyString,
  TaxRate,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'
import { DeliveryOptionId } from './ids.ts'

export const ShopPickupLocation = z.object({
  id: DeliveryOptionId,
  name: LocalizedString,
  address: LocalizedString,
  openingHours: LocalizedString.optional(),
  isActive: z.boolean().default(true),
})
export type ShopPickupLocation = z.infer<typeof ShopPickupLocation>

export const CourierServiceOption = z.object({
  id: DeliveryOptionId,
  name: LocalizedString,
  estimatedDelivery: LocalizedString,
  feeNet: Money,
  currency: Currency,
  taxRate: TaxRate,
  freeShippingThresholdNet: Money.optional(),
  maxWeightGrams: DecimalSchema.optional(),
  isActive: z.boolean().default(true),
})
export type CourierServiceOption = z.infer<typeof CourierServiceOption>

export const BankAccountConfig = z.object({
  iban: NonEmptyString,
  bic: NonEmptyString.optional(),
  accountHolder: NonEmptyString,
})
export type BankAccountConfig = z.infer<typeof BankAccountConfig>

/** Couriers per currency, as seeded. */
export type CouriersByCurrency = { readonly [C in Currency]?: readonly CourierServiceOption[] | undefined }
export type BankAccounts = { readonly [C in Currency]?: BankAccountConfig | undefined }

/** The customer's selection during checkout — the server resolves the authoritative shipping fee from it. */
export const DeliveryOptionChoice = tagged(
  variant('ShopPickup', { locationId: DeliveryOptionId }),
  variant('Courier', { serviceId: DeliveryOptionId, shippingAddress: Address }),
)
export type DeliveryOptionChoice = z.infer<typeof DeliveryOptionChoice>

/** Priced and eligibility-evaluated delivery option presented to the storefront UI. */
export const DeliveryOptionQuote = z.object({
  id: DeliveryOptionId,
  isPickup: z.boolean(),
  name: LocalizedString,
  description: LocalizedString,
  feeNet: Money,
  taxRate: TaxRate,
  feeGross: Money,
  currency: Currency,
  freeShippingApplied: z.boolean(),
  available: z.boolean(),
  unavailableReason: z.string().optional(),
})
export type DeliveryOptionQuote = z.infer<typeof DeliveryOptionQuote>

/** How a placed order is delivered, with the fee frozen. */
export const DeliverySelection = tagged(
  variant('ShopPickup', { locationId: NonEmptyString }),
  variant('Courier', {
    serviceId: NonEmptyString,
    shippingAddress: Address,
    shippingFeeNet: Money,
    shippingTaxRate: TaxRate,
  }),
)
export type DeliverySelection = z.infer<typeof DeliverySelection>
