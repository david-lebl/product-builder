import { type Decimal, dec, Money, TaxRate } from '@mpb/shared'
import type { DeliverySelection } from './delivery.ts'
import { type AppliedPromoSnapshot, CartLine, type LinePriceSnapshot } from './lines.ts'
import type { OrderTotals } from './orders.ts'

type PricedLine = { price: LinePriceSnapshot; copies: CartLine['copies'] }

/** Net, promo discount (capped at the net) and tax of the lines. With one tax rate the tax is that of the discounted
 * net; with mixed rates the discount is prorated across the lines by their net value.
 */
export function linesTotals(
  lines: readonly PricedLine[],
  promo: AppliedPromoSnapshot | undefined,
): { net: Money; discount: Money; tax: Money } {
  const priced = lines.map(l => ({ net: CartLine.lineNetTotal(l), rate: l.price.taxRate }))
  const net = Money.rounded(Money.sum(priced.map(l => l.net)))
  const discount = Money.rounded(Money.atLeast(Money.atMost(promo?.discountNet ?? Money.zero, net), Money.zero))
  const discounted = Money.sub(net, discount)
  if (!Money.isPositive(net) || !Money.isPositive(discounted)) return { net, discount, tax: Money.zero }
  const rate = priced[0]!.rate
  if (priced.every(l => l.rate.eq(rate))) return { net, discount, tax: TaxRate.taxOnNet(rate, discounted) }
  const ratio = discounted.dividedBy(net)
  const tax = Money.sum(priced.map(l => TaxRate.taxOnNet(l.rate, Money.rounded(l.net.times(ratio)))))
  return { net, discount, tax }
}

/** Totals of an order: discounted lines plus shipping, each with its tax. */
export function orderTotals(
  lines: readonly PricedLine[],
  delivery: DeliverySelection,
  promo: AppliedPromoSnapshot | undefined,
): OrderTotals {
  const { net, discount, tax } = linesTotals(lines, promo)
  const courier = delivery._tag === 'Courier' ? delivery : undefined
  const shippingNet = courier ? Money.rounded(courier.shippingFeeNet) : Money.zero
  const shippingTax = courier ? TaxRate.taxOnNet(courier.shippingTaxRate, courier.shippingFeeNet) : Money.zero
  const taxTotal = Money.rounded(Money.add(tax, shippingTax))
  return {
    linesNetTotal: net,
    shippingNet,
    taxTotal,
    grandTotalGross: Money.rounded(Money.sum([Money.sub(net, discount), shippingNet, taxTotal])),
    currency: lines[0]!.price.currency,
    promoDiscountNet: discount,
  }
}

/** The total weight; unknown when any line's weight is. */
export function aggregateWeight(weights: readonly (Decimal | undefined)[]): Decimal | undefined {
  let total = dec(0)
  for (const w of weights) {
    if (!w) return undefined
    total = total.plus(w)
  }
  return weights.length > 0 ? total : undefined
}
