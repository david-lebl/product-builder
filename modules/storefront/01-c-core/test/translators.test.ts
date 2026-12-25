import {
  ConfigurationId,
  ConfiguredProduct,
  FinishType,
  InkConfiguration,
  PrintingProcessType,
  SideInk,
} from '@mpb/catalog-core'
import { CustomerView } from '@mpb/customers-core'
import { golden } from '@mpb/golden'
import { InkSnapshot, OrderLineId, ProductionNote } from '@mpb/ordering-core'
import { PriceQuote, PricingSubject } from '@mpb/pricing-core'
import { SampleCatalog } from '@mpb/seed'
import { Result } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { StorefrontTranslators as T } from '../src/index.ts'
import { productBuilder } from './support.ts'

const products = golden<unknown[]>('catalog/ConfiguredProduct').map(p => ConfiguredProduct.parse(p))

/** A frozen cart-line product must translate back into a configuration that reproduces it exactly, otherwise "Edit" /
 * "Copy as alternative" in the cart would silently change what the customer ordered.
 */
describe('snapshot round trip', () => {
  const { catalog } = productBuilder().deps
  const presets = Object.values(SampleCatalog.catalog.categories).flatMap(c =>
    c.presets.map(preset => [preset.id, c.id, preset] as const),
  )

  it('covers the sample presets', () => expect(presets.length).toBeGreaterThanOrEqual(20))

  it.each(presets)('%s re-opens unchanged', async (_, categoryId, preset) => {
    const cmd = T.presetToConfigureCmd(ConfigurationId.unsafe('cfg-a'), categoryId, preset)
    const { product } = Result.orThrow(await catalog.configure(cmd))
    const snapshot = T.toProductSnapshot(product)
    const { quantity, versionCount } = product.specs
    const back = T.toConfigureCmd(ConfigurationId.unsafe('cfg-b'), snapshot, quantity, versionCount)
    const reopened = Result.orThrow(await catalog.configure(back))
    expect(T.toProductSnapshot(reopened.product)).toEqual(snapshot)
  })

  it('keeps CMYK and spot colours apart even though both notate as 4', () => {
    const pms4: InkSnapshot = { front: SideInk.pms(4), back: SideInk.blank }
    const cmyk: InkSnapshot = InkConfiguration.cmyk4_0
    expect([InkSnapshot.notation(pms4), InkSnapshot.notation(cmyk)]).toEqual(['4/0', '4/0'])
    expect(pms4).not.toEqual(cmyk)
    const special: InkConfiguration = {
      front: SideInk.cmykWhite,
      back: { ...SideInk.cmyk, specialInks: ['MetallicGold'] },
    }
    expect(InkSnapshot.notation(special)).toBe(InkConfiguration.notation(special))
  })
})

describe('translators', () => {
  it('describes every configured product to pricing', () => {
    expect(products.length).toBeGreaterThan(0)
    for (const product of products) {
      const subject = T.toPricingSubject(product, 'Express')
      expect(PricingSubject.parse(JSON.parse(JSON.stringify(subject)))).toEqual(subject)
      expect(subject.speed).toBe('Express')
      for (const [i, c] of product.components.entries()) {
        const { imposition } = c.geometry
        const priced = subject.components[i]!
        expect(priced.sheetsUsed).toBe(imposition._tag === 'SheetImposition' ? imposition.sheetsNeeded : 0)
        expect(priced.inkKey === undefined).toBe(c.print === undefined)
        expect(priced.finishes.map(f => f.finishTypeKey)).toEqual(c.finishes.map(f => f.finish.finishType))
      }
    }
  })

  it('freezes 5 mm bleed for large-format inkjet and 3 mm otherwise, unless one was chosen', () => {
    for (const product of products) {
      const largeFormat = product.components.some(
        c => c.print && PrintingProcessType.isLargeFormatInkjet(c.print.printingMethod.processType),
      )
      const auto = T.toProductSpecSnapshot({ ...product, specs: { ...product.specs, bleed: undefined } })
      expect(auto.bleed.toNumber()).toBe(largeFormat ? 5 : 3)
      if (product.specs.bleed) expect(T.toProductSpecSnapshot(product).bleed).toEqual(product.specs.bleed)
    }
  })

  it('knows which finishes occupy the shop floor', () => {
    const without = FinishType.options.filter(t => T.toFinishingOperation(t) === undefined)
    expect(without).toEqual(['EdgePainting', 'Numbering', 'ProtectivePackaging'])
    expect(T.toFinishingOperation('SoftTouchCoating')).toBe('Lamination')
    expect(T.toFinishingOperation('RoundCorners')).toBe('DieOrContourCut')
  })

  it('builds a cart line of one copy with a normalised production note', () => {
    const quote = PriceQuote.parse(golden<unknown[]>('pricing/PriceQuote')[0])
    const line = T.toCartLine({
      lineId: OrderLineId.unsafe('line-1'),
      product: products[0]!,
      speed: 'Standard',
      quote,
      productionNote: `  ${'x'.repeat(ProductionNote.MaxLength + 1)} `,
    })
    expect([line.copies, line.artworkIds]).toEqual([1, {}])
    expect(line.productionNote).toHaveLength(ProductionNote.MaxLength)
    expect(line.price.netAmount).toEqual(quote.netTotal)
    expect(line.price.taxAmount).toEqual(quote.tax.taxAmount)
  })

  it('takes the order customer from the account', () => {
    const customers = golden<unknown[]>('customers/CustomerView').map(c => CustomerView.parse(c))
    const business = customers.find(c => c.company)!
    expect(T.toOrderCustomerSnapshot(business)).toMatchObject({
      customerId: business.id,
      segment: business.segment,
      fullName: `${business.contact.firstName} ${business.contact.lastName}`,
      companyName: business.company!.legalName,
      companyRegNo: business.company!.registrationNumber,
    })
  })
})
