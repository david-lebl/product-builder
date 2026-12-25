import {
  ArtworkId,
  CustomerId,
  DiscountCodeId,
  dec,
  GuestId,
  Money,
  Quantity,
  Result,
  Shopper,
  TaxRate,
} from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { type AppliedPromoSnapshot, createCartService, OrderLineId } from '../src/index.ts'
import { Cart } from '../src/ports.ts'
import { cartLine, cartRepository, text } from './fixtures.ts'

const guest = (id: string) => Shopper.Guest(GuestId.unsafe(id))
const promo: AppliedPromoSnapshot = {
  codeId: DiscountCodeId.unsafe('save10'),
  code: text('SAVE10'),
  discountNet: Money.unsafe('200.00'),
  freeDelivery: false,
}
const service = () => createCartService({ carts: cartRepository() })
const lineIds = (c: { lines: readonly { lineId: OrderLineId }[] } | undefined) => c?.lines.map(l => l.lineId)

describe('cart', () => {
  it('keeps one currency, scales copies and applies a cart-level promo with VAT', () => {
    const czk = { ...cartLine('l1', { net: 1000 }), weightGrams: dec(500) }
    const cart = Cart.start(guest('guest-1'), czk)
    expect(Cart.currency(cart)).toBe('CZK')
    expect(Cart.toView(cart).netTotal.toString()).toBe('1000')
    // Removing the last line ends the cart.
    expect(Cart.removeLine(cart, czk.lineId)).toEqual({ ok: true, value: undefined })
    expect(Cart.addLine(cart, cartLine('l2', { currency: 'EUR', net: 40 }))).toEqual({
      ok: false,
      error: { _tag: 'CurrencyMismatch', expected: 'CZK', actual: 'EUR' },
    })
    // 2 copies × 1000 net = 2000; -200 promo = 1800; 21 % VAT = 378; gross 2178; weight 1000 g
    const doubled = Result.orThrow(Cart.updateLine(cart, czk.lineId, l => ({ ...l, copies: Quantity.unsafe(2) })))
    const view = Cart.toView(Cart.withPromo(doubled, promo))
    expect(JSON.parse(JSON.stringify(view))).toMatchObject({
      linesNetTotal: '2000',
      promoDiscountNet: '200',
      netTotal: '1800',
      taxTotal: '378',
      grossTotal: '2178',
      totalWeightGrams: '1000',
    })
  })

  it('caps the promo at the net and prorates it across lines with different tax rates', () => {
    const cart = Result.orThrow(
      Cart.addLine(
        Cart.start(guest('g'), cartLine('a', { net: 300 })),
        cartLine('b', { net: 100, taxRate: TaxRate.czReduced }),
      ),
    )
    // Half of everything: 150 × 21 % + 50 × 12 %
    expect(Cart.toView(Cart.withPromo(cart, promo)).taxTotal.toString()).toBe('37.5')
    const free = Cart.toView(Cart.withPromo(cart, { ...promo, discountNet: Money.unsafe(999) }))
    expect([free.promoDiscountNet, free.taxTotal, free.grossTotal].map(String)).toEqual(['400', '0', '0'])
    expect(free.totalWeightGrams).toBeUndefined()
  })

  it('an artwork backs at most one line', async () => {
    const carts = service()
    const first = Result.orThrow(await carts.addLine(guest('g'), cartLine('a1', { art: 'art-1' })))
    expect(first.lines).toHaveLength(1)
    expect(await carts.addLine(guest('g'), cartLine('a2', { art: 'art-1' }))).toEqual({
      ok: false,
      error: { _tag: 'ArtworkAlreadyInCart', artworkId: ArtworkId.unsafe('art-1') },
    })
  })

  it("replaceLine swaps a line's product in place and keeps the cart's invariants", async () => {
    const owner = guest('guest-edit')
    const carts = service()
    const three = Quantity.unsafe(3)
    await carts.addLine(owner, cartLine('e1'))
    await carts.addLine(owner, cartLine('e2', { art: 'art-e2' }))
    await carts.addLine(owner, cartLine('e3'))
    await carts.updateLineCopies(owner, OrderLineId.unsafe('e1'), three)
    const replaced = Result.orThrow(await carts.replaceLine(owner, { ...cartLine('e1', { net: 250 }), copies: three }))
    expect(lineIds(replaced)).toEqual(['e1', 'e2', 'e3'])
    expect(replaced.lines[0]!.price.netAmount.toString()).toBe('250')
    expect(replaced.lines[0]!.copies).toBe(3)
    expect(await carts.replaceLine(owner, cartLine('nope'))).toMatchObject({
      error: { _tag: 'CartLineNotFound', lineId: 'nope' },
    })
    expect(await carts.replaceLine(owner, cartLine('e1', { art: 'art-e2' }))).toMatchObject({
      error: { _tag: 'ArtworkAlreadyInCart', artworkId: 'art-e2' },
    })
    expect(await carts.replaceLine(owner, cartLine('e1', { currency: 'EUR' }))).toMatchObject({
      error: { _tag: 'CurrencyMismatch', expected: 'CZK', actual: 'EUR' },
    })
  })

  it('transferCart moves a guest cart to the customer, or merges it and reports lines in another currency', async () => {
    const carts = service()
    const [a, b] = [guest('guest-a'), guest('guest-b')]
    const customer = Shopper.Customer(CustomerId.unsafe('cust-1'))
    expect(await carts.getCart(a)).toBeUndefined()
    await carts.addLine(a, cartLine('g1'))
    await carts.transferCart(a, customer)
    const moved = await carts.getCart(customer)
    expect(moved?.owner).toEqual(customer)
    expect(lineIds(moved)).toEqual(['g1'])
    expect(await carts.getCart(a)).toBeUndefined()
    await carts.addLine(b, cartLine('g2'))
    await carts.addLine(b, cartLine('g3'))
    expect(await carts.transferCart(b, customer)).toEqual([])
    const merged = await carts.getCart(customer)
    expect(lineIds(merged)).toEqual(['g1', 'g2', 'g3'])
    await carts.addLine(a, cartLine('e1', { currency: 'EUR' }))
    expect(lineIds({ lines: await carts.transferCart(a, customer) })).toEqual(['e1'])
    expect(await carts.getCart(customer)).toEqual(merged)
    expect(await carts.transferCart(a, customer)).toEqual([])
  })

  it('promo, removal and clearing', async () => {
    const carts = service()
    const owner = guest('g')
    expect(await carts.applyPromo(owner, promo)).toMatchObject({ error: { _tag: 'EmptyCart' } })
    expect(await carts.removePromo(owner)).toBeUndefined()
    await carts.addLine(owner, { ...cartLine('l1', { net: 1000 }), productionNote: '  Logo first ' })
    expect(Result.orThrow(await carts.applyPromo(owner, promo)).appliedPromo).toEqual(promo)
    const plain = await carts.removePromo(owner)
    expect(plain?.appliedPromo).toBeUndefined()
    expect(plain?.lines[0]?.productionNote).toBe('Logo first')
    expect(await carts.removeLine(owner, OrderLineId.unsafe('l1'))).toEqual({ ok: true, value: undefined })
    expect(await carts.getCart(owner)).toBeUndefined()
    expect(await carts.removeLine(owner, OrderLineId.unsafe('l1'))).toMatchObject({
      error: { _tag: 'CartLineNotFound' },
    })
    await carts.addLine(owner, cartLine('l2'))
    await carts.clearCart(owner)
    expect(await carts.getCart(owner)).toBeUndefined()
  })
})
