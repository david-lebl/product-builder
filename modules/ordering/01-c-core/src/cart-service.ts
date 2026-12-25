import { type AsyncResult, err, ok, type Result, type Shopper } from '@mpb/shared'
import type { CartView } from './lines.ts'
import type { OrderError } from './orders.ts'
import { Cart, type CartRepository } from './ports.ts'
import type { CartService } from './services.ts'

export function createCartService({ carts }: { readonly carts: CartRepository }): CartService {
  /** Applies `f` to `owner`'s cart; without a cart there is nothing to change and the call fails with `missing`. */
  const update = async (
    owner: Shopper,
    missing: OrderError,
    f: (cart: Cart) => Result<Cart, OrderError>,
  ): AsyncResult<CartView, OrderError> => {
    const cart = await carts.find(owner)
    if (!cart) return err(missing)
    const updated = f(cart)
    if (!updated.ok) return updated
    await carts.save(updated.value)
    return ok(Cart.toView(updated.value))
  }

  return {
    async getCart(owner) {
      const cart = await carts.find(owner)
      return cart && Cart.toView(cart)
    },

    async addLine(owner, line) {
      const existing = await carts.find(owner)
      const updated = existing ? Cart.addLine(existing, line) : ok(Cart.start(owner, line))
      if (!updated.ok) return updated
      await carts.save(updated.value)
      return ok(Cart.toView(updated.value))
    },

    updateLineCopies: (owner, lineId, copies) =>
      update(owner, { _tag: 'CartLineNotFound', lineId }, c => Cart.updateLine(c, lineId, l => ({ ...l, copies }))),

    replaceLine: (owner, line) =>
      update(owner, { _tag: 'CartLineNotFound', lineId: line.lineId }, c => Cart.replaceLine(c, line)),

    async removeLine(owner, lineId) {
      const cart = await carts.find(owner)
      if (!cart) return err({ _tag: 'CartLineNotFound', lineId })
      const rest = Cart.removeLine(cart, lineId)
      if (!rest.ok) return rest
      if (!rest.value) {
        await carts.delete(owner)
        return ok(undefined)
      }
      await carts.save(rest.value)
      return ok(Cart.toView(rest.value))
    },

    clearCart: owner => carts.delete(owner),

    applyPromo: (owner, promo) => update(owner, { _tag: 'EmptyCart' }, c => ok(Cart.withPromo(c, promo))),

    async removePromo(owner) {
      const cart = await carts.find(owner)
      if (!cart) return undefined
      const updated = Cart.withoutPromo(cart)
      await carts.save(updated)
      return Cart.toView(updated)
    },

    async transferCart(from, to) {
      const source = await carts.find(from)
      if (!source) return []
      const target = await carts.find(to)
      const { cart, dropped } = target ? Cart.absorb(target, source) : { cart: { ...source, owner: to }, dropped: [] }
      await carts.save(cart)
      await carts.delete(from)
      return dropped
    },
  }
}
