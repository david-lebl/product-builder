import type { ConfiguredProduct, ImpositionResult } from '@mpb/catalog-core'
import { InkConfiguration, ProductDimensions } from '@mpb/catalog-core'
import { absurd, type Currency, Decimals, type Language, LocalizedString, Money } from '@mpb/shared'
import { type ProductBuilderQuoteResult, StorefrontError } from '@mpb/storefront-api'
import {
  AlertBanner,
  Badge,
  Palette,
  PriceSkeleton,
  rowBetween,
  Segmented,
  SkeletonBlock,
  smallText,
} from '@mpb/ui-kit'
import { formatDimension, formatMoney, formatWeight, speedLabel } from '@mpb/ui-shared'
import { For, Index, type JSX, Show } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import { minorHeading } from './form-controls.tsx'

/** The parts of the live price summary shared by the desktop sidebar and the mobile dock. */
export type QuoteProps = { ctrl: ConfiguratorController; quote: ProductBuilderQuoteResult; lang: Language }

const effectiveQuote = (q: ProductBuilderQuoteResult) => q.pricing.effectiveQuote

/** The net price per piece. */
export const unitNetOf = (quote: ProductBuilderQuoteResult): Money => {
  const q = effectiveQuote(quote)
  return Money.rounded(Money.div(q.netTotal, Math.max(1, q.quantity)))
}

/** The savings against the walk-in price, when there are any. */
export const savingsOf = ({ pricing }: ProductBuilderQuoteResult): Money | undefined =>
  pricing.savingsNet?.gt(0) ? pricing.savingsNet : undefined

/** What is wrong with the configuration, one line per problem. */
export const quoteErrors = (error: StorefrontError): string[] =>
  error._tag === 'CatalogFailure' && error.error._tag === 'ConfigurationValidationFailed'
    ? error.error.errors.map(e => StorefrontError.message({ _tag: 'CatalogFailure', error: e }))
    : [StorefrontError.message(error)]

export function QuoteErrorBanner(props: { ctrl: ConfiguratorController; error: StorefrontError }): JSX.Element {
  return (
    <AlertBanner
      tone="Rose"
      title={<span>{props.ctrl.i18n.t('cfg-errors-title')}</span>}
      lines={quoteErrors(props.error)}
    />
  )
}

/** Placeholder of the price block, savings line and (sidebar only) the footprint of the buttons. */
export function QuoteSkeleton(props: { ctrl: ConfiguratorController; withButtons: boolean }): JSX.Element {
  return (
    <div style={{ 'flex-direction': 'column', gap: '14px' }}>
      <PriceSkeleton label={props.ctrl.i18n.t('cfg-quote-calculating')} />
      <div class="mp-skel-stack" aria-hidden="true">
        <SkeletonBlock width="100%" height={12} />
        <SkeletonBlock width="70%" height={12} />
        <Show when={props.withButtons}>
          <SkeletonBlock width="100%" height={44} class="mp-skel-btn" />
          <SkeletonBlock width="100%" height={40} class="mp-skel-btn" />
        </Show>
      </div>
    </div>
  )
}

export function CurrencySwitch(props: { ctrl: ConfiguratorController; lang: Language }): JSX.Element {
  const option = (value: Currency) => ({ value, label: <span>{value}</span> })
  return (
    <Segmented<Currency>
      options={[option('CZK'), option('EUR')]}
      current={props.ctrl.displayCurrency()}
      onSelect={currency => props.ctrl.setDisplayCurrency(currency)}
      ariaLabel={props.lang === 'Cs' ? 'Měna' : 'Currency'}
    />
  )
}

/** Headline price: optional struck-through walk-in price, gross, net, VAT and per-piece price. */
export function PriceBlock(props: QuoteProps): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const q = () => effectiveQuote(props.quote)
  const money = (amount: Money) => formatMoney(amount, q().currency, props.lang)
  return (
    <div
      class="mp-num"
      style={{
        'flex-direction': 'column',
        gap: '6px',
        padding: '16px',
        'border-radius': '14px',
        'background-color': Palette.surfaceAlt,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <Show when={props.quote.pricing.walkInBaseQuote}>
        {walkIn => (
          <div style={rowBetween}>
            <span style={smallText}>{t('cfg-quote-walkin')}</span>
            <span style={{ ...smallText, 'text-decoration': 'line-through' }}>{money(walkIn().grossTotal)}</span>
          </div>
        )}
      </Show>
      <div style={rowBetween}>
        <span style={{ 'font-size': '13px', 'font-weight': '600', color: Palette.inkSecondary }}>
          {t('cfg-quote-gross')}
        </span>
        <span style={{ 'font-size': '26px', 'font-weight': '800', color: Palette.ink }}>{money(q().grossTotal)}</span>
      </div>
      <div style={rowBetween}>
        <span style={smallText}>{t('cfg-quote-net')}</span>
        <span style={{ 'font-size': '13px', 'font-weight': '600', color: Palette.inkSecondary }}>
          {money(q().netTotal)}
        </span>
      </div>
      <div style={rowBetween}>
        <span style={smallText}>{t('cfg-quote-vat', { rate: q().tax.rate })}</span>
        <span style={smallText}>{money(q().tax.taxAmount)}</span>
      </div>
      <div style={rowBetween}>
        <span style={smallText}>{t('cfg-quote-unit')}</span>
        <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.brand }}>
          {money(unitNetOf(props.quote))}
        </span>
      </div>
    </div>
  )
}

/** B2B savings, volume multiplier and attached-artwork badges. */
export function SavingsAndBadges(props: QuoteProps): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const q = () => effectiveQuote(props.quote)
  const savings = () => {
    const [amount, percent] = [savingsOf(props.quote), props.quote.pricing.savingsPercent]
    return amount && percent && { amount, percent }
  }
  const volumePriced = () => !q().volumeMultiplier.eq(1)
  const attached = () => Object.keys(props.ctrl.draft().artworks).length
  return (
    <>
      <Show when={savings()}>
        {saved => (
          <div
            style={{
              padding: '10px 12px',
              'border-radius': '10px',
              'background-color': Palette.emeraldSoft,
              border: `1px solid ${Palette.emeraldBorder}`,
              color: Palette.emeraldInk,
              'font-size': '13px',
              'font-weight': '600',
            }}
          >
            {t('cfg-quote-savings', {
              amount: formatMoney(saved().amount, q().currency, props.lang),
              pct: Decimals.round(saved().percent, 1).toFixed(1),
            })}
          </div>
        )}
      </Show>
      <Show when={volumePriced() || attached() > 0}>
        <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '6px' }}>
          <Show when={volumePriced()}>
            <Badge tone="Brand">
              {`${props.lang === 'Cs' ? 'Množstevní koef.' : 'Volume mult.'}: ${q().volumeMultiplier}×`}
            </Badge>
          </Show>
          <Show when={attached() > 0}>
            <Badge tone="Emerald">{t('cfg-artwork-attached-badge', { count: attached() })}</Badge>
          </Show>
        </div>
      </Show>
    </>
  )
}

const footnote: JSX.CSSProperties = {
  'flex-direction': 'column',
  gap: '6px',
  'border-top': `1px solid ${Palette.edge}`,
  padding: '12px 0 0 0',
}

function FootnoteRow(props: { label: JSX.Element; value: JSX.Element }): JSX.Element {
  return (
    <div style={{ ...rowBetween, 'font-size': '12px', gap: '12px' }}>
      <span style={{ color: Palette.inkSecondary }}>{props.label}</span>
      <span style={{ 'font-weight': '600', color: Palette.ink }}>{props.value}</span>
    </div>
  )
}

/** Prepress warnings, press imposition / weight and the localized price breakdown. */
export function QuoteFootnotes(props: QuoteProps): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const warnings = () => props.quote.configuration.warnings
  return (
    <>
      <Show when={warnings().length > 0}>
        <AlertBanner
          tone="Amber"
          title={<span>{t('cfg-warnings-title')}</span>}
          lines={warnings().map(w => LocalizedString.text(w.reason, props.lang))}
        />
      </Show>
      <PressDetails ctrl={props.ctrl} product={props.quote.configuration.product} />
      <Show when={props.quote.localizedBreakdown.length > 0}>
        <div style={footnote}>
          <div style={minorHeading}>{t('cfg-quote-breakdown')}</div>
          <div class="mp-num" style={{ 'flex-direction': 'column', gap: '4px' }}>
            <Index each={props.quote.localizedBreakdown}>
              {line => (
                <FootnoteRow
                  label={line().label}
                  value={formatMoney(line().total, effectiveQuote(props.quote).currency, props.lang)}
                />
              )}
            </Index>
          </div>
        </div>
      </Show>
    </>
  )
}

function impositionSummary(imposition: ImpositionResult): string {
  switch (imposition._tag) {
    case 'SheetImposition': {
      const { sheetsNeeded, sheetSize, piecesPerSheet } = imposition
      return `${sheetsNeeded} × ${formatDimension(sheetSize)} (${piecesPerSheet}/sh)`
    }
    case 'RollImposition': {
      const { linearMetersUsed, totalAreaSqM, rollWidth } = imposition
      const meters = Decimals.round(linearMetersUsed, 2).toFixed(2)
      const area = Decimals.round(totalAreaSqM, 2).toFixed(2)
      return `${meters} m (${area} m², ${Math.trunc(rollWidth.toNumber())}mm)`
    }
    case 'DiscreteUnit':
      return `${imposition.totalUnits} pcs`
    default:
      return absurd(imposition)
  }
}

function PressDetails(props: { ctrl: ConfiguratorController; product: ConfiguredProduct }): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  return (
    <div style={footnote}>
      <div style={minorHeading}>{t('cfg-quote-imposition')}</div>
      <Show when={props.product.weight}>
        {weight => <FootnoteRow label={t('cfg-quote-weight')} value={formatWeight(weight().totalWeight)} />}
      </Show>
      <For each={props.product.components}>
        {c => <FootnoteRow label={c.key} value={impositionSummary(c.geometry.imposition)} />}
      </For>
    </div>
  )
}

/** Compact "what you're ordering" recap shown in the expanded mobile sheet. */
export function ConfigRecap(props: QuoteProps): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const text = (s: LocalizedString) => LocalizedString.text(s, props.lang)
  const product = () => props.quote.configuration.product
  const component = (c: ConfiguredProduct['components'][number]) =>
    [
      text(c.material.name),
      ...(c.print ? [InkConfiguration.notation(c.print.ink)] : []),
      ...(c.finishes.length > 0 ? [c.finishes.map(f => text(f.finish.name)).join(', ')] : []),
    ].join(' · ')
  return (
    <div style={{ 'flex-direction': 'column', gap: '6px' }}>
      <div style={minorHeading}>{t('cfg-dock-recap')}</div>
      <RecapRow label={t('cfg-dock-recap-product')} value={text(product().categoryName)} />
      <RecapRow
        label={t('cfg-dock-recap-size')}
        value={formatDimension(ProductDimensions.finishedBoundingBox(product().specs.dimensions))}
      />
      <RecapRow
        label={t('cfg-dock-recap-quantity')}
        value={`${product().specs.quantity} ${props.lang === 'Cs' ? 'ks' : 'pcs'}`}
      />
      <RecapRow label={t('cfg-dock-recap-speed')} value={speedLabel(props.ctrl.draft().speed, props.lang)} />
      <For each={product().components}>
        {c => (
          <RecapRow
            label={product().components.length > 1 ? c.key : t('cfg-dock-recap-material')}
            value={component(c)}
          />
        )}
      </For>
    </div>
  )
}

function RecapRow(props: { label: string; value: string }): JSX.Element {
  return (
    <div style={{ ...rowBetween, 'font-size': '13px', gap: '12px', 'align-items': 'flex-start' }}>
      <span style={{ color: Palette.inkSecondary, 'flex-shrink': '0' }}>{props.label}</span>
      <span style={{ 'font-weight': '600', color: Palette.ink, 'text-align': 'right' }}>{props.value}</span>
    </div>
  )
}
