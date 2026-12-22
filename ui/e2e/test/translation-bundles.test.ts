import { adminBundles } from '@mpb/ui-backoffice'
import { calculatorBundles } from '@mpb/ui-calculator'
import { configuratorBundles } from '@mpb/ui-configurator'
import { AppI18n, MISS_OPEN } from '@mpb/ui-kit'
import { sharedBundles } from '@mpb/ui-shared'
import { storefrontBundles } from '@mpb/ui-storefront'
import { editorBundles } from '@mpb/ui-studio'
import { describe, expect, it } from 'vitest'

const bundles = {
  shared: sharedBundles,
  configurator: configuratorBundles,
  storefront: storefrontBundles,
  calculator: calculatorBundles,
  backoffice: adminBundles,
  studio: editorBundles,
}
const keys = (ftl = '') => [...ftl.matchAll(/^([a-z0-9][a-z0-9-]*)\s*=.*/gm)].map(m => m[1]!)

/** Every UI library's Fluent bundle is complete in EN & CS, and every key has exactly one owner. */
describe('Fluent bundles', () => {
  it.each(Object.entries(bundles))(
    '%s defines the same keys in EN and CS, without duplicates, all parseable',
    (_, b) => {
      const en = keys(b.en)
      const cs = keys(b.cs)
      expect(en.length).toBeGreaterThan(0)
      expect(cs.toSorted()).toEqual(en.toSorted())
      expect(new Set(en).size).toBe(en.length)
      const i18n = new AppI18n(b, 'en', l => l)
      for (const locale of ['en', 'cs'])
        for (const key of en) expect(i18n.lookup(locale, key), `${locale} ${key}`).not.toContain(MISS_OPEN)
    },
  )

  it('never define one key in two bundles (each key lives in the lowest library that uses it)', () => {
    const all = Object.values(bundles).flatMap(b => keys(b.en))
    expect(all.filter((k, i) => all.indexOf(k) !== i)).toEqual([])
  })
})
