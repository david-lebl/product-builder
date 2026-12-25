import type { ProductCatalog } from '@mpb/catalog-core'
import type { CustomerPriceAgreement, RateModel, VolumeCurve } from '@mpb/pricing-core'
import { absurd, type Currency, type Language, LocalizedString, type Money } from '@mpb/shared'
import { Badge, type BadgeTone, rowWrap, smallText, stackSm, stackXs } from '@mpb/ui-kit'
import { formatMoney } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'

/** Read-only presentation of price agreements, with catalog names resolved. */

type Named = Readonly<Record<string, { name: LocalizedString }>>

const nameIn = (items: Named | undefined, id: string, lang: Language): string => {
  const item = items?.[id]
  return item ? LocalizedString.text(item.name, lang) : id
}

export function describeRate(rate: RateModel, currency: Currency, lang: Language): string {
  const money = (m: Money) => formatMoney(m, currency, lang)
  const pick = (en: string, cs: string) => (lang === 'Cs' ? cs : en)
  switch (rate._tag) {
    case 'PerUnit':
      return `${money(rate.rate)} / ${pick('unit', 'ks')}`
    case 'PerSheet':
      return `${money(rate.rate)} / ${pick('sheet', 'arch')}`
    case 'PerSqMeter':
      return `${money(rate.rate)} / m²${rate.minBillableArea ? ` (min ${rate.minBillableArea} m²)` : ''}`
    case 'PerLinearMeter':
      return `${money(rate.rate)} / ${pick('lin. m', 'bm')}`
    case 'PerPerimeterMeter':
      return `${money(rate.rate)} / ${pick('perimeter m', 'm obvodu')}`
    case 'FlatFee':
      return `${money(rate.amount)} ${pick('flat', 'paušál')}`
    case 'TieredArea':
      return `${pick('Area tiers', 'Pásma plochy')} (${rate.tiers.length})`
    case 'ByDiscreteParam':
      return `${pick('Lookup table', 'Tabulka')} (${Object.keys(rate.rates).length})`
    default:
      return absurd(rate)
  }
}

export function VolumeCurveSummary(props: {
  curve: VolumeCurve
  catalog: ProductCatalog | undefined
  lang: Language
}): JSX.Element {
  const pick = (en: string, cs: string) => (props.lang === 'Cs' ? cs : en)
  const scope = () => {
    const { categoryId, printingMethodId } = props.curve.scope
    const names = [
      categoryId && nameIn(props.catalog?.categories, categoryId, props.lang),
      printingMethodId && nameIn(props.catalog?.printingMethods, printingMethodId, props.lang),
    ].filter(Boolean)
    return names.join(' · ') || pick('All products', 'Vše')
  }
  const basis = () => {
    switch (props.curve.basis) {
      case 'FinishedUnits':
        return pick('units', 'kusy')
      case 'TotalPressSheets':
        return pick('sheets', 'archy')
      case 'TotalAreaSqM':
        return 'm²'
    }
  }
  return (
    <div style={rowWrap}>
      <span style={{ ...smallText, 'font-weight': '700' }}>{`${scope()} (${basis()}):`}</span>
      <For each={props.curve.tiers}>
        {tier => {
          const range = `${tier.minThreshold}${tier.maxThreshold ? `–${tier.maxThreshold}` : '+'}`
          return <Badge>{`${range} × ${tier.multiplier}`}</Badge>
        }}
      </For>
    </div>
  )
}

/** Overview of every rule of an agreement. */
export function AgreementSummary(props: {
  agreement: CustomerPriceAgreement
  catalog: ProductCatalog | undefined
  lang: Language
}): JSX.Element {
  const a = () => props.agreement
  const pick = (en: string, cs: string) => (props.lang === 'Cs' ? cs : en)
  const isEmpty = () =>
    !a().globalDiscount &&
    !a().minimumOrderOverride &&
    !a().customVolumeCurves &&
    [a().categoryDiscounts, a().materialDiscounts, a().finishDiscounts, a().fixedMaterialRates].every(
      rules => Object.keys(rules).length === 0,
    )

  /** A titled row of `name: value` badges, sorted by name; nothing when there are no rules. */
  const group = <V,>(
    title: () => string,
    tone: BadgeTone,
    rules: () => Readonly<Record<string, V>>,
    names: () => Named | undefined,
    show: (value: V) => string,
  ) => {
    const badges = () =>
      Object.entries(rules())
        .map(([id, value]) => ({ name: nameIn(names(), id, props.lang), value }))
        .sort((x, y) => (x.name < y.name ? -1 : 1))
    return (
      <Show when={badges().length > 0}>
        <div style={stackXs}>
          <span style={{ ...smallText, 'font-weight': '700' }}>{title()}</span>
          <div style={rowWrap}>
            <For each={badges()}>{b => <Badge tone={tone}>{`${b.name}: ${show(b.value)}`}</Badge>}</For>
          </div>
        </div>
      </Show>
    )
  }
  const discount = (percent: { toString(): string }) => `−${percent}%`

  return (
    <div style={stackSm}>
      <Show when={isEmpty()}>
        <span style={smallText}>{pick('This agreement has no rules yet.', 'Smlouva zatím nemá žádná pravidla.')}</span>
      </Show>
      {group(
        () => pick('Categories', 'Kategorie'),
        'Brand',
        () => a().categoryDiscounts,
        () => props.catalog?.categories,
        discount,
      )}
      {group(
        () => pick('Materials', 'Materiály'),
        'Emerald',
        () => a().materialDiscounts,
        () => props.catalog?.materials,
        discount,
      )}
      {group(
        () => pick('Finishes', 'Zušlechtění'),
        'Amber',
        () => a().finishDiscounts,
        () => props.catalog?.finishes,
        discount,
      )}
      {group(
        () => pick('Fixed material rates', 'Fixní sazby materiálů'),
        'Neutral',
        () => a().fixedMaterialRates,
        () => props.catalog?.materials,
        rate => describeRate(rate, a().currency, props.lang),
      )}
      <Show when={a().customVolumeCurves}>
        {curves => (
          <div style={stackXs}>
            <span style={{ ...smallText, 'font-weight': '700' }}>
              {pick('Custom volume curves', 'Vlastní množstevní křivky')}
            </span>
            <For each={curves()}>
              {curve => <VolumeCurveSummary curve={curve} catalog={props.catalog} lang={props.lang} />}
            </For>
          </div>
        )}
      </Show>
    </div>
  )
}
