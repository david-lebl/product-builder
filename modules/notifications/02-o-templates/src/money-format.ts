import { absurd, type Currency, type Language, Money } from '@mpb/shared'

const NBSP = '\u00a0'

/** Money as customers read it in each language (`1 234,50 Kč` / `CZK 1,234.50`). */
export function formatMoney(money: Money, currency: Currency, lang: Language): string {
  const cs = lang === 'Cs'
  const rounded = Money.rounded(money)
  const [whole = '0', decimals = '00'] = rounded.abs().toFixed(2).split('.')
  const grouped = whole.replace(/\B(?=(\d{3})+$)/g, cs ? NBSP : ',')
  const num = `${rounded.lt(0) ? '−' : ''}${grouped}${cs ? ',' : '.'}${decimals}`
  switch (currency) {
    case 'CZK':
      return cs ? `${num}${NBSP}Kč` : `CZK ${num}`
    case 'EUR':
      return cs ? `${num}${NBSP}€` : `€${num}`
    case 'USD':
      return `$${num}`
    case 'GBP':
      return `£${num}`
    default:
      return absurd(currency)
  }
}
