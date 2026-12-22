import { dec, Money as M, type Money } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  type CheckoutOptionsService,
  createCheckoutOptionsService,
  DeliveryOptionId,
  OrderNumber,
} from '../src/index.ts'
import { address, deliveryCatalog } from './fixtures.ts'

const options = createCheckoutOptionsService({ delivery: deliveryCatalog })
const standard = DeliveryOptionId.unsafe('courier-standard')
const courier = async (...args: Parameters<CheckoutOptionsService['availableDeliveryOptions']>) =>
  (await options.availableDeliveryOptions(...args)).find(o => o.id === standard)
const money = (s: string): Money => M.unsafe(s)

describe('checkout options', () => {
  it('computes courier fees and honours the free-delivery promo and threshold', async () => {
    const paid = await courier('CZK', money('1000'), dec(500))
    expect([paid?.feeNet, paid?.feeGross].map(String)).toEqual(['100', '121'])
    expect(paid?.freeShippingApplied).toBe(false)
    for (const free of [
      await courier('CZK', money('1000'), dec(500), true),
      await courier('CZK', money('6000'), dec(500)),
    ]) {
      expect(free?.feeNet.isZero()).toBe(true)
      expect(free?.freeShippingApplied).toBe(true)
    }
    expect(await courier('EUR', money('1000'), undefined)).toBeUndefined()
  })

  it('resolves the delivery on the server: weight caps, unknown options, fees', async () => {
    const resolve = (serviceId: DeliveryOptionId, grams: number) =>
      options.resolveDelivery(
        { _tag: 'Courier', serviceId, shippingAddress: address },
        'CZK',
        money('1000'),
        dec(grams),
      )
    expect(await resolve(standard, 24999.5)).toEqual({
      ok: false,
      error: {
        _tag: 'DeliveryOptionUnavailable',
        optionId: standard,
        reason: 'Shipment weight (25000 g) exceeds courier limit (20000 g)',
      },
    })
    expect(await resolve(DeliveryOptionId.unsafe('shop-prague'), 1)).toMatchObject({
      error: { _tag: 'DeliveryOptionNotFound' },
    })
    expect(await resolve(standard, 500)).toMatchObject({ value: { _tag: 'Courier', serviceId: 'courier-standard' } })
    const pickup = (id: string) =>
      options.resolveDelivery(
        { _tag: 'ShopPickup', locationId: DeliveryOptionId.unsafe(id) },
        'CZK',
        money('1'),
        undefined,
      )
    expect(await pickup('shop-prague')).toEqual({ ok: true, value: { _tag: 'ShopPickup', locationId: 'shop-prague' } })
    expect(await pickup('nowhere')).toMatchObject({ error: { _tag: 'DeliveryOptionNotFound', optionId: 'nowhere' } })
  })

  it('offers invoices to approved accounts only', async () => {
    const invoice = async (approved: boolean) =>
      (await options.availablePaymentOptions(approved)).find(o => o.method === 'InvoiceOnAccount')?.available
    expect(await invoice(false)).toBe(false)
    expect(await invoice(true)).toBe(true)
  })

  it('builds the SPD QR payload and the other payment instructions', async () => {
    const number = OrderNumber.unsafe('ORD-2026-0042')
    const qr = await options.generatePaymentInstructions(number, 'BankTransferQR', money('1331.00'), 'CZK')
    expect(qr).toMatchObject({
      _tag: 'BankTransferQR',
      variableSymbol: '20260042',
      currency: 'CZK',
      qrPayload: 'SPD*1.0*ACC:CZ6508000000192000145399*AM:1331.00*CC:CZK*X-VS:20260042*MSG:Order ORD-2026-0042',
    })
    expect(await options.generatePaymentInstructions(number, 'Card', money('1'), 'CZK')).toEqual({
      _tag: 'CardPending',
      message: 'Redirect to card payment gateway',
    })
    expect(await options.generatePaymentInstructions(number, 'InvoiceOnAccount', money('1'), 'CZK', 30)).toEqual({
      _tag: 'InvoiceScheduled',
      dueDays: 30,
      invoiceReference: 'ORD-2026-0042',
    })
  })
})
