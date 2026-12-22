import { Currency, Instant, Money, NonEmptyString, tagged, variant } from '@mpb/shared'
import { z } from 'zod'

export const PaymentMethod = z.enum(['BankTransferQR', 'Card', 'InvoiceOnAccount'])
export type PaymentMethod = z.infer<typeof PaymentMethod>

export const PaymentStatus = z.enum(['Pending', 'Authorized', 'Confirmed', 'Failed', 'Refunded'])
export type PaymentStatus = z.infer<typeof PaymentStatus>

export const PaymentRecord = z.object({
  method: PaymentMethod,
  status: PaymentStatus,
  externalReference: z.string().optional(),
  confirmedAt: Instant.optional(),
})
export type PaymentRecord = z.infer<typeof PaymentRecord>

/** Eligibility-evaluated payment option presented to the storefront UI. */
export const PaymentOption = z.object({
  method: PaymentMethod,
  available: z.boolean(),
  unavailableReason: z.string().optional(),
})
export type PaymentOption = z.infer<typeof PaymentOption>

/** Actionable payment details returned after order placement. */
export const PaymentInstructions = tagged(
  variant('BankTransferQR', {
    iban: NonEmptyString,
    bic: NonEmptyString.optional(),
    accountHolder: NonEmptyString,
    variableSymbol: NonEmptyString,
    amount: Money,
    currency: Currency,
    qrPayload: z.string(),
  }),
  variant('CardPending', { checkoutUrl: z.string().optional(), message: z.string() }),
  variant('InvoiceScheduled', { dueDays: z.int(), invoiceReference: NonEmptyString }),
)
export type PaymentInstructions = z.infer<typeof PaymentInstructions>
