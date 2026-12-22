import { type ArtworkId, type Currency, err, Money, ok, type Result, type Shopper } from '@mpb/shared'
import type { OrderLineId } from './ids.ts'
import { type AppliedPromoSnapshot, CartLine, type CartView, ProductionNote } from './lines.ts'
import type { OrderError } from './orders.ts'
import { aggregateWeight, linesTotals } from './totals.ts'

/** The cart aggregate. Every shopper has at most one cart, so the owner is its identity. A cart exists only while it
 * has lines (`lines` is never empty), so its currency is always that of its lines. An artwork backs at most one line:
 * checkout moves each artwork to exactly one order line.
 */
export type Cart = {
  readonly owner: Shopper
  readonly lines: readonly CartLine[]
  readonly appliedPromo?: AppliedPromoSnapshot | undefined
}

const normalized = (line: CartLine): CartLine => ({
  ...line,
  productionNote: ProductionNote.normalize(line.productionNote),
})
const currency = (cart: Cart): Currency => cart.lines[0]!.price.currency
const has = (cart: Cart, lineId: OrderLineId) => cart.lines.some(l => l.lineId === lineId)
const others = (cart: Cart, lineId: OrderLineId) => cart.lines.filter(l => l.lineId !== lineId)

/** An artwork of `line` that another line of the cart already uses. */
const artworkClash = (cart: Cart, line: CartLine): ArtworkId | undefined => {
  const taken = new Set(others(cart, line.lineId).flatMap(l => Object.values(l.artworkIds)))
  return Object.values(line.artworkIds).find(a => taken.has(a))
}

export const Cart = {
  start: (owner: Shopper, line: CartLine): Cart => ({ owner, lines: [normalized(line)] }),
  currency,

  addLine(cart: Cart, line: CartLine): Result<Cart, OrderError> {
    const expected = currency(cart)
    if (line.price.currency !== expected)
      return err({ _tag: 'CurrencyMismatch', expected, actual: line.price.currency })
    const clash = artworkClash(cart, line)
    if (clash) return err({ _tag: 'ArtworkAlreadyInCart', artworkId: clash })
    return ok({ ...cart, lines: [...cart.lines, normalized(line)] })
  },

  /** Appends `other`'s lines (a guest's cart being claimed on sign-in) and returns the lines that could not join because
   * they are in another currency.
   */
  absorb(cart: Cart, other: Cart): { cart: Cart; dropped: CartLine[] } {
    const joins = (l: CartLine) => l.price.currency === currency(cart)
    return {
      cart: { ...cart, lines: [...cart.lines, ...other.lines.filter(joins)] },
      dropped: other.lines.filter(l => !joins(l)),
    }
  },

  updateLine(cart: Cart, lineId: OrderLineId, f: (line: CartLine) => CartLine): Result<Cart, OrderError> {
    if (!has(cart, lineId)) return err({ _tag: 'CartLineNotFound', lineId })
    return ok({ ...cart, lines: cart.lines.map(l => (l.lineId === lineId ? normalized(f(l)) : l)) })
  },

  /** Replaces the line with the same id in place (an edited configuration), keeping its position. */
  replaceLine(cart: Cart, line: CartLine): Result<Cart, OrderError> {
    if (!has(cart, line.lineId)) return err({ _tag: 'CartLineNotFound', lineId: line.lineId })
    const expected = others(cart, line.lineId)[0]?.price.currency
    if (expected && expected !== line.price.currency)
      return err({ _tag: 'CurrencyMismatch', expected, actual: line.price.currency })
    const clash = artworkClash(cart, line)
    if (clash) return err({ _tag: 'ArtworkAlreadyInCart', artworkId: clash })
    return Cart.updateLine(cart, line.lineId, () => line)
  },

  /** Removes a line; `undefined` when it was the last one (the cart ceases to exist). */
  removeLine(cart: Cart, lineId: OrderLineId): Result<Cart | undefined, OrderError> {
    if (!has(cart, lineId)) return err({ _tag: 'CartLineNotFound', lineId })
    const lines = others(cart, lineId)
    return ok(lines.length > 0 ? { ...cart, lines } : undefined)
  },

  withPromo: (cart: Cart, appliedPromo: AppliedPromoSnapshot): Cart => ({ ...cart, appliedPromo }),
  withoutPromo: (cart: Cart): Cart => ({ ...cart, appliedPromo: undefined }),

  toView(cart: Cart): CartView {
    const { net, discount, tax } = linesTotals(cart.lines, cart.appliedPromo)
    const netTotal = Money.sub(net, discount)
    return {
      owner: cart.owner,
      currency: currency(cart),
      lines: [...cart.lines],
      appliedPromo: cart.appliedPromo,
      linesNetTotal: net,
      promoDiscountNet: discount,
      netTotal,
      taxTotal: tax,
      grossTotal: Money.add(netTotal, tax),
      totalWeightGrams: aggregateWeight(cart.lines.map(CartLine.totalWeightGrams)),
    }
  },
}
