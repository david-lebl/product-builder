import { ComponentKey, NonNegativeMm, Version } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  InkSnapshot,
  OrderLine,
  OrderPriority,
  ProductSnapshot,
  type ProductSpecSnapshotBinding,
  SideInkSnapshot,
} from '../src/index.ts'
import { sampleLine } from './fixtures.ts'

describe('product snapshot', () => {
  it('derives artwork page counts from the ordered binding and print sides', () => {
    const { product } = sampleLine('l-pages')
    const main = product.components[0]!
    const oneSided = { ...product, components: [{ ...main, ink: InkSnapshot.cmyk4_0 }] }
    const bound = (selfCover: boolean): ProductSnapshot => {
      const binding: ProductSpecSnapshotBinding = { method: 'SaddleStitch', totalPages: 16, selfCover }
      return {
        ...product,
        components: [
          { ...main, key: ComponentKey.Cover },
          { ...main, key: ComponentKey.Body },
        ],
        specs: { ...product.specs, bleed: NonNegativeMm.unsafe(5), binding },
      }
    }
    // Unbound product: one page per printed side
    expect(ProductSnapshot.expectedArtworkPages(product, ComponentKey.Main)).toBe(2)
    expect(ProductSnapshot.expectedArtworkPages(oneSided, ComponentKey.Main)).toBe(1)
    expect(ProductSnapshot.expectedArtworkPages(bound(false), ComponentKey.Body)).toBe(12)
    expect(ProductSnapshot.expectedArtworkPages(bound(false), ComponentKey.Cover)).toBe(2)
    expect(ProductSnapshot.expectedArtworkPages(bound(true), ComponentKey.Body)).toBe(16)
    expect(ProductSnapshot.bleed(bound(true)).toString()).toBe('5')
  })

  it('prints ink notations like the catalog', () => {
    const side: SideInkSnapshot = {
      process: { _tag: 'CMYK' },
      spotColors: 1,
      specialInks: ['ClearSpotVarnish', 'White'],
    }
    expect(SideInkSnapshot.notation(side)).toBe('5+W+V')
    expect(SideInkSnapshot.totalChannels(side)).toBe(7)
    expect(InkSnapshot.notation(InkSnapshot.cmyk4_0)).toBe('4/0')
  })
})

describe('order line codec', () => {
  const line: OrderLine = {
    ...sampleLine('line-1'),
    productionNote: 'Logo side is the front',
    product: {
      ...sampleLine('line-1').product,
      catalogVersion: Version.unsafe('1.0'),
      specs: {
        ...sampleLine('line-1').product.specs,
        binding: { method: 'PerfectBinding', totalPages: 64, selfCover: true },
        deliveryFormat: { _tag: 'RollLabels', coreDiameterMm: 76, unwindDirection: 3 },
      },
    },
  }

  it('round-trips with the full product configuration and production instructions', () => {
    expect(OrderLine.parse(JSON.parse(JSON.stringify(line)))).toEqual(line)
  })

  it('decodes without the optional and defaulted fields', () => {
    const { productionNote: _, copies: __, artworkIds: ___, ...minimal } = JSON.parse(JSON.stringify(line))
    const decoded = OrderLine.parse(minimal)
    expect(decoded).toEqual({ ...line, productionNote: undefined, artworkIds: {} })
    expect('productionNote' in decoded).toBe(false)
  })
})

describe('order priority', () => {
  it('the most urgent line decides priority and deadline', () => {
    const placed = '2026-03-10T10:00:00.000Z' as Parameters<typeof OrderPriority.orderDeadline>[0]
    const lines = (['Economy', 'Express', 'Standard'] as const).map(speed => ({ speed }))
    expect(OrderPriority.forLines(lines)).toBe('Urgent')
    expect(OrderPriority.orderDeadline(placed, lines)).toBe('2026-03-11T10:00:00.000Z')
    expect(OrderPriority.orderDeadline(placed, [{ speed: 'Economy' }])).toBe('2026-03-15T10:00:00.000Z')
  })
})
