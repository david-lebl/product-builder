import {
  type Material,
  MaterialFamily,
  MaterialProperty,
  MaterialWeight,
  type SurfaceCoating as Surface,
  SurfaceCoating,
} from '@mpb/catalog-core'
import { absurd, type Decimal, dec, Language, LocalizedString } from '@mpb/shared'
import { foldText } from '@mpb/ui-kit'
import { formatMaterialWeight, materialFamilyLabel, materialPropertyLabel, surfaceCoatingLabel } from '@mpb/ui-shared'

export type MaterialSearchTerm = { _tag: 'Text'; value: string } | { _tag: 'GsmRange'; min: number; max: number }

const UNIT = '(?:g|gsm|g/m2|g/m²)?'
const RANGE = new RegExp(`^(\\d{1,4})${UNIT}[-–](\\d{1,4})${UNIT}$`)
const COMPARISON = new RegExp(`^(>=|<=|>|<)(\\d{1,4})${UNIT}$`)

const text = (value: string): MaterialSearchTerm => ({ _tag: 'Text', value })
const gsm = (min: number, max: number): MaterialSearchTerm => ({ _tag: 'GsmRange', min, max })

function term(token: string): MaterialSearchTerm {
  const range = RANGE.exec(token)
  if (range) {
    const [a, b] = [Number(range[1]), Number(range[2])]
    return gsm(Math.min(a, b), Math.max(a, b))
  }
  const comparison = COMPARISON.exec(token)
  if (!comparison) return text(token)
  const weight = Number(comparison[2])
  switch (comparison[1]) {
    case '>=':
      return gsm(weight, Number.POSITIVE_INFINITY)
    case '>':
      return gsm(weight + 1, Number.POSITIVE_INFINITY)
    case '<=':
      return gsm(0, weight)
    default:
      return gsm(0, weight - 1)
  }
}

function parse(query: string): MaterialSearchTerm[] {
  return (
    foldText(query)
      // Join "200 - 300" and ">= 250" before splitting into terms.
      .replace(/\s*[-–]\s*(?=\d)/g, '-')
      .replace(/(>=|<=|>|<)\s+/g, '$1')
      .split(/\s+/)
      .filter(Boolean)
      .map(term)
  )
}

const SURFACE_SYNONYMS: Record<Surface, readonly string[]> = {
  CoatedGloss: ['glossy', 'coated', 'lesk', 'kridovy', 'natirany'],
  CoatedSilk: ['satin', 'coated', 'kridovy', 'saten', 'natirany'],
  CoatedMatte: ['matt', 'mat', 'coated', 'kridovy', 'natirany'],
  Uncoated: ['offset', 'bond', 'natural', 'prirodni'],
  NaturalTextured: ['eco', 'structure', 'struktura'],
  TransparentFilm: ['clear', 'ciry', 'pruhledny'],
  Metallic: ['metal', 'kov'],
  Glazed: ['glaze', 'glazura'],
}

const grammageTokens = (g: number) => [`${g}g`, `${g}gsm`, `${g} g/m2`]

function weightTokens(w: MaterialWeight): string[] {
  switch (w._tag) {
    case 'Grammage':
      return [...grammageTokens(w.weight), 'gsm', 'g/m2']
    case 'Thickness':
      return [
        `${w.thicknessMm}mm`,
        `${w.thicknessMm} mm`,
        ...(w.densityGsm === undefined ? [] : grammageTokens(w.densityGsm)),
      ]
    case 'UnitWeight':
      return [`${w.grams} g`]
    default:
      return absurd(w)
  }
}

/** Folded, space-joined search text covering every searchable facet in all languages. */
function haystack(m: Material): string {
  const inAllLanguages = (label: (lang: Language) => string) => Language.options.map(label)
  const { description } = m
  return foldText(
    [
      ...inAllLanguages(l => LocalizedString.text(m.name, l)),
      ...(description ? inAllLanguages(l => LocalizedString.text(description, l)) : []),
      ...inAllLanguages(l => materialFamilyLabel(m.family, l)),
      ...inAllLanguages(l => surfaceCoatingLabel(m.surfaceCoating, l)),
      ...SURFACE_SYNONYMS[m.surfaceCoating],
      ...m.properties.flatMap(p => inAllLanguages(l => materialPropertyLabel(p, l))),
      ...weightTokens(m.weight),
      formatMaterialWeight(m.weight),
      m.id,
    ].join(' '),
  )
}

function matches(m: Material, terms: readonly MaterialSearchTerm[]): boolean {
  const searched = haystack(m)
  const grammage = MaterialWeight.grammageGsm(m.weight)
  return terms.every(t =>
    t._tag === 'Text' ? searched.includes(t.value) : grammage !== undefined && grammage >= t.min && grammage <= t.max,
  )
}

function weightSortKey(w: MaterialWeight): Decimal {
  switch (w._tag) {
    case 'Grammage':
      return dec(w.weight)
    case 'Thickness':
      return w.thicknessMm.times(1000)
    case 'UnitWeight':
      return w.grams
    default:
      return absurd(w)
  }
}

const compareText = (a: string, b: string): number => (a < b ? -1 : a > b ? 1 : 0)

/** Display ordering: family (catalog enum order) → surface → weight → localized name. */
const displayOrder = (materials: readonly Material[], lang: Language): Material[] =>
  materials.toSorted(
    (a, b) =>
      MaterialFamily.options.indexOf(a.family) - MaterialFamily.options.indexOf(b.family) ||
      SurfaceCoating.options.indexOf(a.surfaceCoating) - SurfaceCoating.options.indexOf(b.surfaceCoating) ||
      weightSortKey(a.weight).comparedTo(weightSortKey(b.weight)) ||
      compareText(LocalizedString.text(a.name, lang), LocalizedString.text(b.name, lang)),
  )

function search(materials: readonly Material[], query: string, lang: Language): Material[] {
  const terms = parse(query)
  return displayOrder(terms.length === 0 ? materials : materials.filter(m => matches(m, terms)), lang)
}

/** The material's name without its weights. */
const stem = (m: Material): string =>
  foldText(LocalizedString.text(m.name, 'En'))
    .replace(/\d+\s*(gsm|g\/m2|g)?/g, '')
    .replace(/\s+/g, ' ')
    .trim()

/** The same paper line in other grammages (same family and surface, same name once weights are stripped), so the
 * configurator can offer one-click weight switching next to the combo box. Includes `m` itself.
 */
function weightVariants(m: Material, pool: readonly Material[]): Material[] {
  if (m.weight._tag !== 'Grammage') return [m]
  const line = stem(m)
  const byWeight = new Map<number, Material>()
  for (const x of [m, ...pool])
    if (
      x.weight._tag === 'Grammage' &&
      !byWeight.has(x.weight.weight) &&
      x.family === m.family &&
      x.surfaceCoating === m.surfaceCoating &&
      stem(x) === line
    )
      byWeight.set(x.weight.weight, x)
  return [...byWeight].sort(([a], [b]) => a - b).map(([, x]) => x)
}

/** Material search of the configurator's material combo box.
 *
 * A query is split on whitespace into terms that must ALL match:
 *   - text terms match (case- and diacritic-insensitive) anywhere in the material's name, description, family,
 *     surface, properties or weight, in both EN and CS, plus common synonyms (gloss/lesk, matt/mat…);
 *   - weight terms filter by grammage: `200-300`, `>=250`, `>250`, `<200`, `<=170` (an optional `g` / `gsm` / `g/m2`
 *     suffix is accepted). Plain numbers such as `350` match as text, so they also find `350 g/m²` while the customer
 *     is still typing.
 */
export const MaterialSearch = {
  parse,
  /** Text fragments of the query worth highlighting in labels (weight ranges are not). */
  highlightTerms: (query: string): string[] => parse(query).flatMap(t => (t._tag === 'Text' ? [t.value] : [])),
  haystack,
  matches,
  displayOrder,
  search,
  weightVariants,
  /** The facets shown under a material's name: its surface and up to three properties. */
  facets: (m: Material, lang: Language): string[] => [
    surfaceCoatingLabel(m.surfaceCoating, lang),
    ...MaterialProperty.options
      .filter(p => m.properties.includes(p))
      .slice(0, 3)
      .map(p => materialPropertyLabel(p, lang)),
  ],
}
