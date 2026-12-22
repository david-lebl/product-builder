import type { ContactPerson, CustomerAuditEntry, CustomerStatus, CustomerView, PaymentTerms } from '@mpb/customers-core'
import type { OrderView } from '@mpb/ordering-core'
import { OrderStatus } from '@mpb/ordering-core'
import { type Address, Currency, type CustomerSegment, type Instant, type Language, Money } from '@mpb/shared'
import type { BadgeTone } from '@mpb/ui-kit'
import { formatInstant, formatMoney } from '@mpb/ui-shared'

/** Texts, labels and order statistics of the Customer Manager screens. */

export const personName = (cp: ContactPerson): string => `${cp.firstName} ${cp.lastName}`

export const displayName = (c: CustomerView): string => c.company?.legalName ?? personName(c.contact)

export const formatAddress = (a: Address): string => `${a.street}, ${a.postalCode} ${a.city}, ${a.countryCode}`

export const formatDate = (i: Instant): string => formatInstant(i).slice(0, 10)

export const statusTone: Record<CustomerStatus, BadgeTone> = {
  Active: 'Emerald',
  PendingApproval: 'Amber',
  Suspended: 'Rose',
  Deactivated: 'Neutral',
}

const statusLabels: Record<CustomerStatus, Record<Language, string>> = {
  Active: { En: 'Active', Cs: 'Aktivní' },
  PendingApproval: { En: 'Pending approval', Cs: 'Čeká na schválení' },
  Suspended: { En: 'Suspended', Cs: 'Pozastaven' },
  Deactivated: { En: 'Deactivated', Cs: 'Deaktivován' },
}
export const statusLabel = (s: CustomerStatus, lang: Language): string => statusLabels[s][lang]

const segmentLabels: Record<CustomerSegment, Record<Language, string>> = {
  Business: { En: 'Business', Cs: 'Firma' },
  Agency: { En: 'Agency', Cs: 'Agentura' },
  Individual: { En: 'Individual', Cs: 'Jednotlivec' },
}
export const segmentLabel = (s: CustomerSegment, lang: Language): string => segmentLabels[s][lang]

export const termsSummary = (t: PaymentTerms, lang: Language): string => {
  if (t._tag === 'PrepaidOnly') return lang === 'Cs' ? 'Platba předem' : 'Prepaid only'
  const due = lang === 'Cs' ? `Faktura ${t.dueDays} dní` : `Net ${t.dueDays} days`
  return `${due} · ${formatMoney(t.creditLimit.amount, t.creditLimit.currency, lang)}`
}

/** The latest audit entry of an action (e.g. the reason recorded with the last suspension). */
export const latestAudit = (c: CustomerView, action: string): CustomerAuditEntry | undefined =>
  newestFirst(
    c.auditLog.filter(e => e.action === action),
    e => e.occurredAt,
  )[0]

export const newestFirst = <A>(items: readonly A[], at: (a: A) => Instant): A[] =>
  items.toSorted((a, b) => (at(a) < at(b) ? 1 : at(a) > at(b) ? -1 : 0))

// ── Order statistics ─────────────────────────────────────────────────────────

export type CurrencyAmount = { currency: Currency; amount: Money }
export type OrderStats = {
  count: number
  openCount: number
  lifetime: CurrencyAmount[]
  unpaid: CurrencyAmount[]
  lastOrder?: OrderView | undefined
}

const sumByCurrency = (orders: readonly OrderView[]): CurrencyAmount[] =>
  Currency.options.flatMap(currency => {
    const totals = orders.filter(o => o.totals.currency === currency).map(o => o.totals.grandTotalGross)
    return totals.length > 0 ? [{ currency, amount: Money.sum(totals) }] : []
  })

export const orderStats = (orders: readonly OrderView[]): OrderStats => {
  const live = orders.filter(o => o.status._tag !== 'Cancelled')
  return {
    count: orders.length,
    openCount: live.filter(o => !OrderStatus.isTerminal(o.status)).length,
    lifetime: sumByCurrency(live),
    unpaid: sumByCurrency(live.filter(o => o.payment.status !== 'Confirmed' && o.payment.status !== 'Refunded')),
    lastOrder: newestFirst(orders, o => o.placedAt)[0],
  }
}

export const formatAmounts = (amounts: readonly CurrencyAmount[], lang: Language): string =>
  amounts.map(a => formatMoney(a.amount, a.currency, lang)).join(' · ') || '—'
