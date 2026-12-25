import { AppliedPromoSnapshot, CartLine } from '@mpb/ordering-core'
import type { CartRepository } from '@mpb/ordering-core/ports'
import type { Database } from '@mpb/platform-db'
import { Shopper } from '@mpb/shared'
import { cartLineTable, col, loadLines, promoColumns, promoValue, type Row, replaceLines } from './rows.ts'

/** The `cart_key` the line tables reference (generated from the owner columns). */
const cartKey = (owner: Shopper): string => `${Shopper.kind(owner)}:${Shopper.ref(owner)}`

type CartRow = {
  promo_code_id: string | null
  promo_code: string | null
  promo_discount_net: string | null
  promo_free_delivery: boolean | null
}

export const createPostgresCartRepository = (db: Database): CartRepository => ({
  find: owner =>
    db.run(async sql => {
      const key = cartKey(owner)
      const [row] = await sql<CartRow[]>`
        SELECT promo_code_id, promo_code, promo_discount_net, promo_free_delivery
        FROM ordering.carts WHERE cart_key = ${key}`
      const lines = row && (await loadLines(sql, cartLineTable, [key])).get(key)
      if (!lines) return undefined
      return {
        owner,
        lines: lines.map(l => CartLine.parse(l)),
        appliedPromo: AppliedPromoSnapshot.optional().parse(
          promoValue(row.promo_code_id, row.promo_code, row.promo_discount_net, row.promo_free_delivery),
        ),
      }
    }),

  save: cart =>
    db.tx(async sql => {
      const promo: Row = {
        ...promoColumns(cart.appliedPromo),
        promo_discount_net: col(cart.appliedPromo?.discountNet),
      }
      const row: Row = { owner_kind: Shopper.kind(cart.owner), owner_ref: Shopper.ref(cart.owner), ...promo }
      await sql`
        INSERT INTO ordering.carts ${sql(row)}
        ON CONFLICT (owner_kind, owner_ref) DO UPDATE SET ${sql(promo)}, updated_at = now()`
      await replaceLines(sql, cartLineTable, cartKey(cart.owner), cart.lines)
    }),

  delete: owner =>
    db.run(async sql => {
      await sql`DELETE FROM ordering.carts WHERE cart_key = ${cartKey(owner)}`
    }),
})
