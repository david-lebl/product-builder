export type FontCategory = 'Sans' | 'Serif' | 'Display' | 'Script' | 'Mono'

/** A print-licensed typeface offered in the editor.
 *
 * Only fonts from this curated list can be used: the PDF renderer must embed the *same* font files the browser
 * displayed, so arbitrary system fonts are never allowed. All entries are SIL Open Font License families from Google
 * Fonts (embeddable in PDFs, full Czech `latin-ext` coverage).
 */
export type FontFace = {
  readonly key: string
  readonly family: string
  readonly category: FontCategory
  readonly weights: readonly number[]
  readonly hasItalic: boolean
  readonly fallback: string
}
export const FontFace = {
  /** CSS `font-family` value (quoted family + generic fallback). */
  cssFamily: (f: FontFace): string => `'${f.family}', ${f.fallback}`,
  supportsWeight: (f: FontFace, weight: number): boolean => f.weights.includes(weight),
  /** Closest available weight (renderers never synthesize bold); the lighter one when equally close. */
  nearestWeight: (f: FontFace, weight: number): number =>
    f.weights.reduce((best, x) => (Math.abs(x - weight) < Math.abs(best - weight) ? x : best)),
}

export const DefaultKey = 'inter'

const face = (
  key: string,
  family: string,
  category: FontCategory,
  weights: number[],
  hasItalic: boolean,
  fallback: string,
): FontFace => ({ key, family, category, weights, hasItalic, fallback })

const all: readonly FontFace[] = [
  face('inter', 'Inter', 'Sans', [400, 500, 600, 700, 800], true, 'system-ui, sans-serif'),
  face('montserrat', 'Montserrat', 'Sans', [400, 500, 600, 700, 800], true, 'sans-serif'),
  face('roboto-condensed', 'Roboto Condensed', 'Sans', [400, 700], true, 'sans-serif'),
  face('playfair', 'Playfair Display', 'Serif', [400, 600, 700, 800], true, 'Georgia, serif'),
  face('lora', 'Lora', 'Serif', [400, 500, 600, 700], true, 'Georgia, serif'),
  face('merriweather', 'Merriweather', 'Serif', [400, 700], true, 'Georgia, serif'),
  face('oswald', 'Oswald', 'Display', [400, 500, 600, 700], false, 'Impact, sans-serif'),
  face('bebas', 'Bebas Neue', 'Display', [400], false, 'Impact, sans-serif'),
  face('dancing', 'Dancing Script', 'Script', [400, 500, 600, 700], false, 'cursive'),
  face('caveat', 'Caveat', 'Script', [400, 500, 600, 700], false, 'cursive'),
  face('jetbrains-mono', 'JetBrains Mono', 'Mono', [400, 700], true, 'ui-monospace, monospace'),
]
const byKey = new Map(all.map(f => [f.key, f]))

export const FontCatalog = {
  DefaultKey,
  all,
  find: (key: string): FontFace | undefined => byKey.get(key),
  /** The face, or the default one for an unknown key. */
  get: (key: string): FontFace => byKey.get(key) ?? all[0]!,
  contains: (key: string): boolean => byKey.has(key),
  /** Google Fonts CSS2 URL loading every catalog face (browser hosts; a PDF renderer bundles the TTFs). */
  googleFontsCssUrl: (): string => {
    const families = all.map(f => {
      const name = f.family.replaceAll(' ', '+')
      return f.hasItalic
        ? `family=${name}:ital,wght@${[0, 1].flatMap(i => f.weights.map(w => `${i},${w}`)).join(';')}`
        : `family=${name}:wght@${f.weights.join(';')}`
    })
    return `https://fonts.googleapis.com/css2?${families.join('&')}&display=swap`
  },
}
