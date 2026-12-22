import { ConfigurationId, InkConfiguration, SideInk } from '@mpb/catalog-core'
import { createMemoryCatalogService } from '@mpb/catalog-memory'
import { InkSnapshot } from '@mpb/ordering-core'
import { SampleCatalog, SampleRules } from '@mpb/seed'
import { StorefrontTranslators } from '@mpb/storefront-core'
import { describe, expect, it } from 'vitest'
import { must } from './support.ts'

const { presetToConfigureCmd, toConfigureCmd, toProductSnapshot } = StorefrontTranslators

/** A frozen cart-line product must translate back into a configuration that reproduces it exactly, otherwise "Edit" /
 * "Copy as alternative" in the cart would silently change what the customer ordered.
 */
describe('re-opening a cart line', () => {
  it('keeps every sample preset unchanged through snapshot → configuration → snapshot', async () => {
    const catalog = createMemoryCatalogService(SampleCatalog.catalog, SampleRules.ruleset)
    let presets = 0
    for (const category of Object.values(SampleCatalog.catalog.categories))
      for (const preset of category.presets) {
        const cmd = presetToConfigureCmd(ConfigurationId.unsafe('cfg-a'), category.id, preset)
        const { product } = await must(catalog.configure(cmd))
        const snapshot = toProductSnapshot(product)
        const { quantity, versionCount } = product.specs
        const again = await must(
          catalog.configure(toConfigureCmd(ConfigurationId.unsafe('cfg-b'), snapshot, quantity, versionCount)),
        )
        expect(toProductSnapshot(again.product), preset.id).toEqual(snapshot)
        presets++
      }
    expect(presets).toBeGreaterThanOrEqual(20)
  })

  it('keeps CMYK and spot colours apart even though both notate as 4', async () => {
    const pms4: InkConfiguration = { front: SideInk.pms(4), back: SideInk.blank }
    const cmyk = InkConfiguration.cmyk4_0
    const special: InkConfiguration = {
      front: SideInk.cmykWhite,
      back: { ...SideInk.cmyk, specialInks: ['MetallicGold'] },
    }
    // The snapshot mirrors the catalog's inks value by value, so freezing keeps the structure behind the notation.
    for (const ink of [pms4, cmyk, special]) {
      const frozen = InkSnapshot.parse(ink)
      expect(InkSnapshot.notation(frozen)).toBe(InkConfiguration.notation(ink))
      expect(InkConfiguration.parse(frozen)).toEqual(ink)
    }
    expect([pms4, cmyk].map(InkConfiguration.notation)).toEqual(['4/0', '4/0'])
    expect(InkSnapshot.parse(pms4)).not.toEqual(InkSnapshot.parse(cmyk))
  })
})
