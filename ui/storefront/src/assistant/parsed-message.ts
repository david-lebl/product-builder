/** What the scripted assistant understands of one shopper message (English and Czech). */

/** The products the demo knows. A product is found in the catalog by its category name (EN or CS), so an admin catalog
 * edit is followed without code changes.
 */
export type DemoProduct = 'BusinessCards' | 'Flyers' | 'Stickers'

export const demoProducts: readonly {
  product: DemoProduct
  keywords: readonly string[]
  categoryNames: readonly string[]
}[] = [
  {
    product: 'BusinessCards',
    keywords: ['business card', 'visiting card', 'name card', 'vizit'],
    categoryNames: ['business card', 'vizit'],
  },
  { product: 'Flyers', keywords: ['flyer', 'leaflet', 'letak', 'letac'], categoryNames: ['flyer', 'letak'] },
  {
    product: 'Stickers',
    keywords: ['sticker', 'label', 'samolep', 'etiket', 'nalepk'],
    categoryNames: ['sticker', 'samolep'],
  },
]

export type Look = 'Shiny' | 'Matte' | 'Eco'
export type Sides = 'One' | 'Both'
export type FinishChoice = 'GlossLamination' | 'MatteLamination' | 'SpotUv' | 'GoldFoil' | 'SoftTouch' | 'NoFinish'

/** The slots one message fills; `andThen` merges a later message over an earlier one. */
export type Parsed = {
  product?: DemoProduct | undefined
  quantity?: number | undefined
  sides?: Sides | undefined
  style?: Look | undefined
  finish?: FinishChoice | undefined
  corners?: boolean | undefined
  reset: boolean
}

const diacritics: Readonly<Record<string, string>> = Object.fromEntries(
  [...'áčďéěíňóřšťúůýž'].map((c, i) => [c, 'acdeeinorstuuyz'[i]!]),
)

/** Lower case without Czech diacritics, so "Lesklé" and "lesklé" and "leskle" all match "lesk". */
export const fold = (text: string): string => [...text.trim().toLowerCase()].map(c => diacritics[c] ?? c).join('')

const containsAny = (t: string, ...words: string[]): boolean => words.some(w => t.includes(w))
const wordsOf = (t: string): string[] => t.split(/[^a-z0-9-]+/)

/** Whether a word of folded `t` starts with one of `prefixes` ("lesk" matches "leskle", "eco" does not match "second"). */
const wordStarting = (t: string, ...prefixes: string[]): boolean =>
  wordsOf(t).some(w => prefixes.some(p => w.startsWith(p)))

const isMatte = (t: string): boolean => wordsOf(t).some(w => w === 'matt' || w === 'matte' || w.startsWith('matn'))

const NOT_AFTER = ['mm', 'cm', '/', '×', 'x', '%', 'side', 'stran', 'gsm', 'g ', 'g,', 'g.']

/** The first number that reads as a piece count: "250", "250 pcs", "1 000 ks", "make it 500" — not a size ("85×55 mm",
 * "A5"), a grammage ("350 g"), an ink notation ("4/4") or a side count ("2 sides").
 */
export function quantityIn(t: string): number | undefined {
  for (const m of t.matchAll(/\d+(?:[ .,]\d{3})*/g)) {
    if (m.index > 0 && /[\p{L}\p{N}/×.,]/u.test(t[m.index - 1]!)) continue
    const rest = t.slice(m.index + m[0].length).replace(/^ +/, '')
    if (rest === 'g' || NOT_AFTER.some(p => rest.startsWith(p))) continue
    const n = Number(m[0].replace(/\D/g, ''))
    return n > 0 && n <= 1_000_000 ? n : undefined
  }
  return undefined
}

function productIn(t: string): DemoProduct | undefined {
  const known = demoProducts.find(p => containsAny(t, ...p.keywords))
  if (known) return known.product
  // A bare "cards" means business cards (but not postcards).
  return t.includes('card') && !t.includes('postcard') ? 'BusinessCards' : undefined
}

function sidesIn(t: string): Sides | undefined {
  if (
    containsAny(
      t,
      'both',
      'double',
      'two-sided',
      'two sides',
      '2 sides',
      '4/4',
      'oboustran',
      'obe strany',
      'obou stran',
    )
  )
    return 'Both'
  const one = ['one side', 'one-sided', 'single', 'front only', 'only front', '4/0']
  return containsAny(t, ...one, 'jednostran', 'jen predni', 'pouze predni', 'jen z predni') ? 'One' : undefined
}

function styleIn(t: string): Look | undefined {
  if (wordStarting(t, 'eco', 'eko', 'recycl', 'recykl', 'sustainab', 'green', 'kraft', 'prirodn', 'udrzitel'))
    return 'Eco'
  if (isMatte(t)) return 'Matte'
  return wordStarting(t, 'shin', 'gloss', 'lesk', 'glanc') ? 'Shiny' : undefined
}

function finishIn(t: string): FinishChoice | undefined {
  if (containsAny(t, 'no lamin', 'without lamin', 'bez lamin', 'remove lamin', 'odstran lamin')) return 'NoFinish'
  if (containsAny(t, 'simple', 'no finish', 'plain', 'jednoduch', 'bez uprav', 'bez povrch')) return 'NoFinish'
  if (wordStarting(t, 'foil', 'gold', 'foli', 'zlat')) return 'GoldFoil'
  if (wordStarting(t, 'uv', 'highlight')) return 'SpotUv'
  if (containsAny(t, 'soft-touch', 'soft touch', 'softtouch')) return 'SoftTouch'
  if (t.includes('lamin')) return isMatte(t) ? 'MatteLamination' : 'GlossLamination'
  return undefined
}

function cornersIn(t: string): boolean | undefined {
  const off = ['no round', 'without round', 'remove round', 'square corner', 'bez zaobl', 'odstran zaobl', 'hranat']
  if (containsAny(t, ...off)) return false
  return containsAny(t, 'round', 'zaobl') ? true : undefined
}

const RESET = ['start over', 'something else', 'another product', 'new product']
const RESET_CS = ['zacit znovu', 'neco jineho', 'jiny produkt']

export const Parsed = {
  of: (text: string): Parsed => {
    const t = fold(text)
    return {
      product: productIn(t),
      quantity: quantityIn(t),
      sides: sidesIn(t),
      style: styleIn(t),
      finish: finishIn(t),
      corners: cornersIn(t),
      reset: containsAny(t, ...RESET, ...RESET_CS, 'reset'),
    }
  },
  andThen: (earlier: Parsed, later: Parsed): Parsed => ({
    product: later.product ?? earlier.product,
    quantity: later.quantity ?? earlier.quantity,
    sides: later.sides ?? earlier.sides,
    style: later.style ?? earlier.style,
    finish: later.finish ?? earlier.finish,
    corners: later.corners ?? earlier.corners,
    reset: later.reset,
  }),
  /** Whether it changes an existing configuration. */
  isEdit: (p: Parsed): boolean => [p.quantity, p.finish, p.corners, p.style].some(slot => slot !== undefined),
}
