import { checkRoundTrip, golden } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import {
  ArtworkUploadPayload,
  CartLineConfiguration,
  CheckoutConfirmation,
  CheckoutOptionsView,
  CheckoutPreview,
  CheckoutSource,
  ExchangeRateQuote,
  PriceMatrix,
  ProductBuilderQuoteResult,
  ShopperSession,
  SignedIn,
  StorefrontError,
  SubmitCheckoutCmd,
} from '../src/index.ts'

const types = {
  ArtworkUploadPayload,
  CartLineConfiguration,
  CheckoutConfirmation,
  CheckoutOptionsView,
  CheckoutPreview,
  CheckoutSource,
  ExchangeRateQuote,
  PriceMatrix,
  ProductBuilderQuoteResult,
  ShopperSession,
  SignedIn,
  StorefrontError,
  SubmitCheckoutCmd,
}

describe('storefront golden values', () => {
  it.each(Object.entries(types))('%s round-trips', (name, schema) => {
    expect(checkRoundTrip(`storefront/${name}`, schema).mismatches).toEqual([])
  })
  it('error messages match', () => {
    for (const { value, message } of golden<{ value: unknown; message: string }[]>(
      'storefront/StorefrontError.messages',
    ))
      expect(StorefrontError.message(StorefrontError.parse(value))).toBe(message)
  })
})
