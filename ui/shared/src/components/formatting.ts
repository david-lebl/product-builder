import type { MaterialWeight } from '@mpb/catalog-core'
import {
  absurd,
  type ByteSize,
  type Currency,
  type Decimal,
  Decimals,
  type Dimension2D,
  dec,
  type Instant,
  type Language,
  type Money,
} from '@mpb/shared'

/** Digits grouped by thousands, with a no-break space in Czech. */
const grouped = (digits: string, lang: Language): string =>
  digits.replace(/\B(?=(\d{3})+$)/g, lang === 'Cs' ? '\u00A0' : ',')

const fixed = (d: Decimal, places: number): string => Decimals.round(d, places).toFixed(places)

export function formatMoney(money: Money, currency: Currency, lang: Language): string {
  const [int = '0', fraction = '00'] = fixed(money.abs(), 2).split('.')
  const sign = Decimals.round(money, 2).lt(0) ? '−' : ''
  const num = `${grouped(int, lang)}${lang === 'Cs' ? ',' : '.'}${fraction}`
  switch (currency) {
    case 'CZK':
      return `${sign}${num} ${lang === 'Cs' ? 'Kč' : 'CZK'}`
    case 'USD':
      return `${sign}$${num}`
    case 'EUR':
      return `${sign}${num} €`
    case 'GBP':
      return `${sign}£${num}`
    default:
      return absurd(currency)
  }
}

export const formatQuantity = (quantity: number, lang: Language): string => grouped(String(quantity), lang)

export const formatWeight = (grams: Decimal): string =>
  grams.gte(1000) ? `${fixed(grams.dividedBy(1000), 2)} kg` : `${fixed(grams, 0)} g`

export const formatDimension = (d: Dimension2D): string => `${d.width} × ${d.height} mm`

export function formatMaterialWeight(w: MaterialWeight): string {
  switch (w._tag) {
    case 'Grammage':
      return `${w.weight} g/m²`
    case 'Thickness':
      return `${w.thicknessMm} mm`
    case 'UnitWeight':
      return formatWeight(w.grams)
    default:
      return absurd(w)
  }
}

/** `2026-01-31 09:00 UTC`. */
export const formatInstant = (i: Instant): string => `${i.slice(0, 10)} ${i.slice(11, 16)} UTC`

export function formatFileSize(size: ByteSize): string {
  if (size >= 1024 * 1024) return `${fixed(dec(size).dividedBy(1024 * 1024), 1)} MB`
  return size >= 1024 ? `${fixed(dec(size).dividedBy(1024), 0)} KB` : `${size} B`
}

/** Picks `<base>-one` / `<base>-few` / `<base>-count` following EN & CS plural rules (CS: 1 | 2–4 | 0, 5+). */
export const pluralKey = (base: string, count: number, lang: Language): string => {
  if (count === 1) return `${base}-one`
  return lang === 'Cs' && count >= 2 && count <= 4 ? `${base}-few` : `${base}-count`
}
