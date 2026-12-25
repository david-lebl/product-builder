import type { Material } from '@mpb/catalog-core'
import { SampleCatalog } from '@mpb/seed'
import { LocalizedString } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { MaterialSearch } from '../src/index.ts'

const all = Object.values(SampleCatalog.catalog.materials)
const gsm = (m: Material) =>
  m.weight._tag === 'Grammage' ? m.weight.weight : m.weight._tag === 'Thickness' ? m.weight.densityGsm : undefined
const search = (query: string) => MaterialSearch.search(all, query, 'En')

describe('MaterialSearch', () => {
  it('parses weight ranges and comparisons, with or without units and spaces', () => {
    const infinity = Number.POSITIVE_INFINITY
    expect(MaterialSearch.parse('Matný 200 - 300g')).toEqual([
      { _tag: 'Text', value: 'matny' },
      { _tag: 'GsmRange', min: 200, max: 300 },
    ])
    expect(MaterialSearch.parse('300–200')).toEqual([{ _tag: 'GsmRange', min: 200, max: 300 }])
    expect(MaterialSearch.parse('>= 250 >250gsm <200 <=170 350')).toEqual([
      { _tag: 'GsmRange', min: 250, max: infinity },
      { _tag: 'GsmRange', min: 251, max: infinity },
      { _tag: 'GsmRange', min: 0, max: 199 },
      { _tag: 'GsmRange', min: 0, max: 170 },
      { _tag: 'Text', value: '350' },
    ])
    expect(MaterialSearch.parse('   ')).toEqual([])
  })

  it('requires every term, ignoring case and diacritics, in both languages', () => {
    const matte = search('matte')
    expect(matte.length).toBeGreaterThan(0)
    expect(matte.length).toBeLessThan(all.length)
    expect(search('KŘÍDOVÝ lesk').every(m => m.surfaceCoating === 'CoatedGloss')).toBe(true)
    expect(search('kridovy LESK').length).toBeGreaterThan(0)
    expect(search('matte no-such-word')).toEqual([])
  })

  it('filters by grammage, leaving out materials without one', () => {
    const found = search('200-300')
    expect(found.length).toBeGreaterThan(0)
    expect(found.every(m => (gsm(m) ?? 0) >= 200 && (gsm(m) ?? 0) <= 300)).toBe(true)
    expect(search('>250').every(m => (gsm(m) ?? 0) > 250)).toBe(true)
  })

  it('returns everything in display order for an empty query', () => {
    const shown = search('')
    expect(shown).toHaveLength(all.length)
    expect(shown[0]?.family).toBe('Paper')
    const uncoated = shown.filter(m => m.family === 'Paper' && m.surfaceCoating === 'Uncoated').map(gsm)
    expect(uncoated).toEqual(uncoated.toSorted((a, b) => (a ?? 0) - (b ?? 0)))
  })

  it('highlights text terms only', () => {
    expect(MaterialSearch.highlightTerms('Matte >=250')).toEqual(['matte'])
  })

  it('offers the same paper line in its other weights, ascending', () => {
    const groups = all.map(m => MaterialSearch.weightVariants(m, all)).filter(g => g.length > 1)
    expect(groups.length).toBeGreaterThan(0)
    for (const variants of groups) {
      const weights = variants.map(gsm)
      expect(weights).toEqual([...new Set(weights)].sort((a, b) => (a ?? 0) - (b ?? 0)))
      expect(new Set(variants.map(m => `${m.family} ${m.surfaceCoating}`)).size).toBe(1)
      expect(new Set(variants.map(m => LocalizedString.text(m.name, 'En').replace(/\d+\s*(gsm|g)?/gi, ''))).size).toBe(
        1,
      )
    }
    const mug = all.find(m => m.weight._tag !== 'Grammage')!
    expect(MaterialSearch.weightVariants(mug, all)).toEqual([mug])
  })
})
