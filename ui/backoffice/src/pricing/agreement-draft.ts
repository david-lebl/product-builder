import { AgreementTarget, CustomerPriceAgreement, type RateModel, type VolumeCurve } from '@mpb/pricing-core'
import {
  absurd,
  type Currency,
  CustomerId,
  type CustomerTier,
  type Decimal,
  DecimalSchema,
  err,
  isNonEmpty,
  Money,
  type NonEmpty,
  ok,
  Percentage,
  type Result,
} from '@mpb/shared'

export type TargetKind = 'Tier' | 'Customer'
export type DiscountSection = 'Category' | 'Material' | 'Finish'
export type DiscountRow = { key: string; percent: string }

/** Single-amount rate models are editable in the form; the rest are `Advanced` (JSON only). */
const editableKinds = ['PerUnit', 'PerSheet', 'PerSqMeter', 'PerLinearMeter', 'PerPerimeterMeter', 'FlatFee'] as const
type EditableRateKind = (typeof editableKinds)[number]
export type RateKind = EditableRateKind | 'Advanced'

const rateKindLabels: Record<RateKind, { en: string; cs: string }> = {
  PerUnit: { en: 'per unit', cs: 'za kus' },
  PerSheet: { en: 'per sheet', cs: 'za arch' },
  PerSqMeter: { en: 'per m²', cs: 'za m²' },
  PerLinearMeter: { en: 'per linear m', cs: 'za běžný metr' },
  PerPerimeterMeter: { en: 'per perimeter m', cs: 'za metr obvodu' },
  FlatFee: { en: 'flat fee', cs: 'paušál' },
  Advanced: { en: 'advanced (JSON)', cs: 'pokročilá (JSON)' },
}

export const RateKind = {
  editable: editableKinds,
  label: (kind: RateKind, isCs: boolean): string => rateKindLabels[kind][isCs ? 'cs' : 'en'],
}

export type FixedRateRow = { materialId: string; kind: RateKind; amount: string; advanced?: RateModel | undefined }
export const FixedRateRow = {
  empty: { materialId: '', kind: 'PerSheet', amount: '' } as FixedRateRow,
  from: (materialId: string, rate: RateModel): FixedRateRow => {
    switch (rate._tag) {
      case 'TieredArea':
      case 'ByDiscreteParam':
        return { materialId, kind: 'Advanced', amount: '', advanced: rate }
      case 'PerSqMeter':
        return rate.minBillableArea === undefined
          ? { materialId, kind: 'PerSqMeter', amount: String(rate.rate) }
          : { materialId, kind: 'Advanced', amount: '', advanced: rate }
      case 'FlatFee':
        return { materialId, kind: 'FlatFee', amount: String(rate.amount) }
      case 'PerUnit':
      case 'PerSheet':
      case 'PerLinearMeter':
      case 'PerPerimeterMeter':
        return { materialId, kind: rate._tag, amount: String(rate.rate) }
      default:
        return absurd(rate)
    }
  },
}

/** A validation problem, carried in both UI languages. */
export type Issue = { en: string; cs: string }

/** Editable, string-backed form state of a `CustomerPriceAgreement`.
 *
 * Inputs keep the raw text the staff member typed; `toAgreement` validates everything at once, so the form reports
 * every problem together. Parts the form cannot edit (custom volume curves, tiered / discrete fixed rates) are carried
 * through untouched and are editable in the JSON mode (`AgreementJson`).
 */
export type AgreementDraft = {
  targetKind: TargetKind
  tier: CustomerTier
  customerId: string
  currency: Currency
  globalDiscount: string
  minimumOrder: string
  discounts: Readonly<Record<DiscountSection, readonly DiscountRow[]>>
  fixedMaterialRates: readonly FixedRateRow[]
  customVolumeCurves?: VolumeCurve[] | undefined
}

const sectionLabels: Record<DiscountSection, Issue> = {
  Category: { en: 'Category discount', cs: 'Sleva na kategorii' },
  Material: { en: 'Material discount', cs: 'Sleva na materiál' },
  Finish: { en: 'Finish discount', cs: 'Sleva na zušlechtění' },
}

const make = (fields: Partial<AgreementDraft> = {}): AgreementDraft => ({
  targetKind: 'Tier',
  tier: 'Gold',
  customerId: '',
  currency: 'CZK',
  globalDiscount: '',
  minimumOrder: '',
  discounts: { Category: [], Material: [], Finish: [] },
  fixedMaterialRates: [],
  ...fields,
})

const target = (d: AgreementDraft): AgreementTarget | undefined => {
  if (d.targetKind === 'Tier') return AgreementTarget.tier(d.tier)
  const id = d.customerId.trim()
  return id ? AgreementTarget.customer(CustomerId.unsafe(id)) : undefined
}

const duplicates = (keys: readonly string[]): string[] =>
  [...new Set(keys.filter((k, i) => k && keys.indexOf(k) !== i))].sort()

/** Accepts both `.` and `,` as the decimal separator. */
const parseDecimal = (raw: string): Decimal | undefined => DecimalSchema.safeParse(raw.trim().replace(',', '.')).data

const byKey = <V>(values: Readonly<Record<string, V>>): [string, V][] =>
  Object.entries(values).sort(([a], [b]) => (a < b ? -1 : 1))

const discountRows = (discounts: Readonly<Record<string, Percentage>>): DiscountRow[] =>
  byKey(discounts).map(([key, percent]) => ({ key, percent: String(percent) }))

const buildRate = (kind: EditableRateKind, amount: Money): RateModel =>
  kind === 'FlatFee' ? { _tag: kind, amount } : { _tag: kind, rate: amount }

const toAgreement = (d: AgreementDraft): Result<CustomerPriceAgreement, NonEmpty<Issue>> => {
  const issues: Issue[] = []
  const issue = (en: string, cs: string): undefined => {
    issues.push({ en, cs })
  }
  const decimal = (raw: string, label: Issue) =>
    parseDecimal(raw) ?? issue(`${label.en}: '${raw}' is not a number.`, `${label.cs}: '${raw}' není číslo.`)
  const percent = (raw: string, label: Issue): Percentage | undefined => {
    const value = decimal(raw, label)
    if (!value) return undefined
    const p = Percentage.of(value)
    if (p.ok) return p.value
    return issue(`${label.en}: discount must be between 0 and 100 %.`, `${label.cs}: sleva musí být mezi 0 a 100 %.`)
  }
  const money = (raw: string, label: Issue): Money | undefined => {
    const value = decimal(raw, label)
    if (!value) return undefined
    if (value.gte(0)) return Money.unsafe(value)
    return issue(`${label.en}: amount must not be negative.`, `${label.cs}: částka nesmí být záporná.`)
  }

  const agreementTarget = target(d) ?? issue('Select a customer for the agreement.', 'Vyberte zákazníka pro smlouvu.')

  const globalDiscount = d.globalDiscount.trim()
    ? percent(d.globalDiscount, { en: 'Global discount', cs: 'Globální sleva' })
    : undefined
  const minimumOrder = d.minimumOrder.trim()
    ? money(d.minimumOrder, { en: 'Minimum order', cs: 'Minimální objednávka' })
    : undefined

  const discounts = (section: DiscountSection): Record<string, Percentage> => {
    const { en, cs } = sectionLabels[section]
    const rows = d.discounts[section].map(r => ({ ...r, key: r.key.trim() }))
    rows.forEach((r, i) => {
      if (!r.key) issue(`${en} row ${i + 1}: select an item.`, `${cs} řádek ${i + 1}: vyberte položku.`)
    })
    for (const key of duplicates(rows.map(r => r.key)))
      issue(`${en}: '${key}' is listed more than once.`, `${cs}: '${key}' je uvedeno vícekrát.`)
    const parsed: Record<string, Percentage> = {}
    for (const r of rows) {
      const p = r.key && percent(r.percent, { en: `${en} '${r.key}'`, cs: `${cs} '${r.key}'` })
      if (p) parsed[r.key] = p
    }
    return parsed
  }
  const categoryDiscounts = discounts('Category')
  const materialDiscounts = discounts('Material')
  const finishDiscounts = discounts('Finish')

  const rates = d.fixedMaterialRates.map(r => ({ ...r, materialId: r.materialId.trim() }))
  rates.forEach((r, i) => {
    if (!r.materialId)
      issue(`Fixed rate row ${i + 1}: select a material.`, `Fixní sazba řádek ${i + 1}: vyberte materiál.`)
  })
  for (const id of duplicates(rates.map(r => r.materialId)))
    issue(
      `Fixed rates: material '${id}' is listed more than once.`,
      `Fixní sazby: materiál '${id}' je uveden vícekrát.`,
    )
  const fixedMaterialRates: Record<string, RateModel> = {}
  for (const { materialId, kind, amount, advanced } of rates) {
    if (!materialId) continue
    if (kind === 'Advanced') {
      if (advanced) fixedMaterialRates[materialId] = advanced
      continue
    }
    const m = money(amount, { en: `Fixed rate '${materialId}'`, cs: `Fixní sazba '${materialId}'` })
    if (m) fixedMaterialRates[materialId] = buildRate(kind, m)
  }

  if (isNonEmpty(issues)) return err(issues)
  return ok(
    CustomerPriceAgreement.make(agreementTarget as AgreementTarget, d.currency, {
      globalDiscount: globalDiscount?.gt(0) ? globalDiscount : undefined,
      categoryDiscounts,
      materialDiscounts,
      fixedMaterialRates,
      finishDiscounts,
      customVolumeCurves: d.customVolumeCurves,
      minimumOrderOverride: minimumOrder?.gt(0) ? minimumOrder : undefined,
    }),
  )
}

/** Stable identity of an agreement (target + currency), used as row key and to detect re-targeting. */
const keyOf = (a: Pick<CustomerPriceAgreement, 'target' | 'currency'>): string =>
  `${a.target._tag === 'SpecificCustomer' ? 'cust' : 'tier'}:${AgreementTarget.ref(a.target)}:${a.currency}`

export const AgreementDraft = {
  make,
  target,
  toAgreement,
  parseDecimal,
  keyOf,

  from: (a: CustomerPriceAgreement): AgreementDraft =>
    make({
      ...(a.target._tag === 'TierDefault'
        ? { targetKind: 'Tier', tier: a.target.tier }
        : { targetKind: 'Customer', customerId: a.target.customerId }),
      currency: a.currency,
      globalDiscount: a.globalDiscount?.toString() ?? '',
      minimumOrder: a.minimumOrderOverride?.toString() ?? '',
      discounts: {
        Category: discountRows(a.categoryDiscounts),
        Material: discountRows(a.materialDiscounts),
        Finish: discountRows(a.finishDiscounts),
      },
      fixedMaterialRates: byKey(a.fixedMaterialRates).map(([id, rate]) => FixedRateRow.from(id, rate)),
      customVolumeCurves: a.customVolumeCurves,
    }),

  updateSection: (
    d: AgreementDraft,
    section: DiscountSection,
    f: (rows: readonly DiscountRow[]) => readonly DiscountRow[],
  ): AgreementDraft => ({ ...d, discounts: { ...d.discounts, [section]: f(d.discounts[section]) } }),
}
