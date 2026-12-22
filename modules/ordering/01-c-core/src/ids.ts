import { type Brand, err, idType, ok, stringType } from '@mpb/shared'

export type OrderLineId = Brand<string, 'OrderLineId'>
export const OrderLineId = idType<OrderLineId>('OrderLineId')

/** Human-friendly number (`ORD-2026-0042`). */
export type OrderNumber = Brand<string, 'OrderNumber'>
export const OrderNumber = idType<OrderNumber>('OrderNumber')

export type DeliveryOptionId = Brand<string, 'DeliveryOptionId'>
export const DeliveryOptionId = idType<DeliveryOptionId>('DeliveryOptionId')

/** The secret behind a guest order's link (e-mailed with the order): whoever holds it can follow that one order and
 * supply its artwork — a bearer credential, like a password reset link. Only guest orders have one; customers with an
 * account follow their orders by signing in. Random and URL-safe.
 */
export type OrderAccessKey = Brand<string, 'OrderAccessKey'>
const orderAccessKey = stringType<OrderAccessKey>(raw => {
  const t = raw.trim()
  return /^[A-Za-z0-9_-]{16,128}$/.test(t) ? ok(t) : err('OrderAccessKey must be 16-128 URL-safe characters')
})
export const OrderAccessKey = Object.assign(orderAccessKey, {
  /** A fresh key: two random UUIDs, 244 random bits. */
  generate: (): OrderAccessKey =>
    orderAccessKey.unsafe((crypto.randomUUID() + crypto.randomUUID()).replaceAll('-', '')),
})
