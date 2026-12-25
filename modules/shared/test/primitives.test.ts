import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  CachedValue,
  createEventBus,
  Dimension2D,
  type DomainEvent,
  dec,
  deepEqual,
  EmailAddress,
  eventHandler,
  GuestId,
  Instant,
  Language,
  LocalizedString,
  Money,
  PaperWeight,
  Percentage,
  Price,
  Quantity,
  Shopper,
  TaxRate,
} from '../src/index.ts'

describe('money', () => {
  it('rounds half up to 2 places, divides with 34 digits', () => {
    expect(Money.rounded(dec('2.345')).toString()).toBe('2.35')
    expect(Money.rounded(dec('-2.345')).toString()).toBe('-2.35')
    expect(Money.div(Money.unsafe(10), 3).toString()).toBe('3.333333333333333333333333333333333')
    expect(Money.add(Money.unsafe('0.1'), Money.unsafe('0.2')).eq('0.3')).toBe(true)
  })
  it('travels as a decimal string only', () => {
    expect(JSON.stringify(Money.unsafe('12.50'))).toBe('"12.5"')
    expect(Money.parse('12.50').eq('12.5')).toBe(true)
    expect(Money.safeParse(12.5).success).toBe(false)
    expect(Money.safeParse('abc').success).toBe(false)
  })
  it('refuses to mix currencies', () => {
    expect(Price.add(Price.zero('CZK'), Price.zero('EUR'))).toEqual({
      ok: false,
      error: 'Cannot add prices in different currencies: CZK vs EUR',
    })
  })
  it('applies percentages and VAT', () => {
    expect(Percentage.applyDiscount(Percentage.unsafe(15), Money.unsafe(200)).toString()).toBe('170')
    expect(TaxRate.netToGross(TaxRate.czStandard, Money.unsafe('99.99')).toString()).toBe('120.99')
    expect(Percentage.of(101).ok).toBe(false)
  })
})

describe('value types', () => {
  it('validate and normalise', () => {
    expect(EmailAddress.of(' Jan@Example.CZ ')).toEqual({ ok: true, value: 'jan@example.cz' })
    expect(EmailAddress.of('nope')).toEqual({ ok: false, error: "Invalid email address: 'nope'" })
    expect(Quantity.of(0).ok).toBe(false)
    expect(PaperWeight.of(2001).ok).toBe(false)
    expect(Language.fromCode('CS')).toEqual({ ok: true, value: 'Cs' })
    expect(LocalizedString.text({ En: 'Paper' }, 'Cs')).toBe('Paper')
  })
  it('computes dimensions', () => {
    expect(Dimension2D.areaSqM(Dimension2D.A4).toString()).toBe('0.06237')
    expect(Dimension2D.fitsInside(Dimension2D.rotated(Dimension2D.A4), Dimension2D.SRA3)).toBe(true)
    expect(Dimension2D.mm(0, -1)).toMatchObject({ ok: false, error: { length: 2 } })
  })
  it('compares structurally', () => {
    expect(deepEqual({ a: Money.unsafe('1.0'), b: undefined }, { a: Money.unsafe(1) })).toBe(true)
    expect(deepEqual([1, { x: 2 }], [1, { x: 3 }])).toBe(false)
    expect(Shopper.equals(Shopper.Guest(GuestId.unsafe('g')), Shopper.Guest(GuestId.unsafe('g')))).toBe(true)
  })
})

describe('event bus', () => {
  afterEach(() => vi.restoreAllMocks())
  it('delivers in order to applicable handlers and isolates failures', async () => {
    const log = vi.spyOn(console, 'error').mockImplementation(() => {})
    const bus = createEventBus()
    const seen: string[] = []
    type A = DomainEvent & { _tag: 'A' }
    bus.register(eventHandler<A>('broken', ['A'], async () => Promise.reject(new Error('boom'))))
    bus.register(eventHandler<A>('second', ['A'], async e => void seen.push(e._tag)))
    expect(bus.register(eventHandler<A>('second', ['A'], async () => {}))).toMatchObject({ ok: false })
    const sub = bus.subscribe()
    await bus.publish({ _tag: 'A', occurredAt: Instant.now() })
    await bus.publish({ _tag: 'B', occurredAt: Instant.now() })
    expect(seen).toEqual(['A'])
    expect(sub.drain().map(e => e._tag)).toEqual(['A', 'B'])
    sub.close()
    expect(log).toHaveBeenCalledOnce()
  })
})

describe('cached value', () => {
  it('shares one load, reloads after invalidate and does not cache failures', async () => {
    let loads = 0
    const cache = new CachedValue(async () => {
      loads++
      if (loads === 2) throw new Error('down')
      return loads
    })
    expect(await Promise.all([cache.get(), cache.get()])).toEqual([1, 1])
    cache.invalidate()
    await expect(cache.get()).rejects.toThrow('down')
    expect(await cache.get()).toBe(3)
  })
  it('a load running during invalidate never overwrites the newer entry', async () => {
    const gates: ((v: string) => void)[] = []
    const cache = new CachedValue(() => new Promise<string>(r => gates.push(r)))
    const stale = cache.get()
    cache.invalidate()
    const fresh = cache.get()
    gates[1]!('new')
    gates[0]!('old')
    expect(await stale).toBe('old')
    expect(await fresh).toBe('new')
    expect(await cache.get()).toBe('new')
  })
})
