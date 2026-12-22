import type { Language, Money } from '@mpb/shared'
import type { ProductBuilderQuoteResult } from '@mpb/storefront-api'
import { Icon, InlinePriceSkeleton, Palette, rowBetween, run, sectionTitle, smallText } from '@mpb/ui-kit'
import { formatMoney } from '@mpb/ui-shared'
import { type JSX, Match, Show, Switch } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import type { ConfiguratorHost } from '../configurator-host.ts'
import { AddToCartButton, EmailOrderButton, QuickOrderButton } from './order-buttons.tsx'
import {
  ConfigRecap,
  CurrencySwitch,
  PriceBlock,
  QuoteFootnotes,
  quoteErrors,
  SavingsAndBadges,
  savingsOf,
  unitNetOf,
} from './quote-panel.tsx'
import { asCalculator, asStorefront, QuoteStatusSwitch, readyQuote } from './quote-sidebar.tsx'

type DockProps = { ctrl: ConfiguratorController; host: ConfiguratorHost; lang: Language }

/** Mobile / tablet price dock. Below 960px the sidebar is hidden and this sticks to the bottom of the viewport: a
 * compact bar (live gross price, per-piece price, primary button) that expands into a sheet with the full summary,
 * configuration recap, breakdown and secondary actions. Adding to cart collapses the sheet and flips the button to
 * "Added ✓".
 */
export function PriceDock(props: DockProps): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const expanded = () => props.ctrl.dockExpanded()
  const isCs = () => props.lang === 'Cs'
  return (
    <>
      <Show when={expanded()}>
        <div class="mp-dock-backdrop" aria-hidden="true" onClick={() => props.ctrl.collapseDock()} />
      </Show>
      <div class={expanded() ? 'mp-dock mp-dock-open' : 'mp-dock'} role="region" aria-label={isCs() ? 'Cena' : 'Price'}>
        <Show when={expanded()}>
          <DockSheet {...props} />
        </Show>
        <div class="mp-dock-bar">
          <button
            class="mp-dock-toggle"
            aria-expanded={expanded()}
            aria-label={isCs() ? 'Zobrazit detail ceny' : 'Show price details'}
            onClick={() => run(() => props.ctrl.toggleDock())}
          >
            <DockPrice ctrl={props.ctrl} lang={props.lang} />
            <span class="mp-dock-chevron">
              <Icon name={expanded() ? 'ChevronDown' : 'ChevronUp'} size={18} />
            </span>
          </button>
          <Show
            when={readyQuote(props.ctrl.quoteStatus())}
            fallback={
              <button class="mp-btn mp-btn-primary mp-dock-cta" disabled>
                <Icon name="Cart" size={18} />
                <span>{t('cfg-dock-add')}</span>
              </button>
            }
          >
            {quote => (
              <>
                <Show when={asStorefront(props.host)}>
                  {host => (
                    <AddToCartButton ctrl={props.ctrl} host={host()} quote={quote()} class="mp-dock-cta" compactLabel />
                  )}
                </Show>
                <Show when={asCalculator(props.host)}>
                  {host => (
                    <EmailOrderButton
                      ctrl={props.ctrl}
                      host={host()}
                      quote={quote()}
                      class="mp-dock-cta"
                      labelKey="cfg-dock-email"
                    />
                  )}
                </Show>
              </>
            )}
          </Show>
        </div>
      </div>
    </>
  )
}

/** The bar's price: gross total with a per-piece / quantity line, or the loading / error state. */
function DockPrice(props: { ctrl: ConfiguratorController; lang: Language }): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const failure = () => {
    const status = props.ctrl.quoteStatus()
    return status._tag === 'Failed' ? status.error : undefined
  }
  return (
    <div
      class="mp-num"
      style={{
        'flex-direction': 'column',
        gap: '1px',
        'min-width': '0',
        'flex-grow': '1',
        'align-items': 'flex-start',
      }}
    >
      <Switch
        fallback={
          <>
            <span class="mp-dock-label">{t('cfg-quote-gross')}</span>
            <InlinePriceSkeleton label={t('cfg-quote-calculating')} width={110} height={20} />
            <span class="mp-skel mp-dock-sub" aria-hidden="true" style={{ width: '90px', height: '10px' }} />
          </>
        }
      >
        <Match when={failure()}>
          {error => (
            <>
              <span class="mp-dock-label" style={{ color: Palette.rose }}>
                {t('cfg-errors-title')}
              </span>
              <span class="mp-dock-price" style={{ color: Palette.roseInk, 'font-size': '15px' }}>
                {t('cfg-dock-fix', { count: quoteErrors(error()).length })}
              </span>
            </>
          )}
        </Match>
        <Match when={readyQuote(props.ctrl.quoteStatus())}>
          {quote => <ReadyDockPrice ctrl={props.ctrl} quote={quote()} lang={props.lang} />}
        </Match>
      </Switch>
    </div>
  )
}

function ReadyDockPrice(props: {
  ctrl: ConfiguratorController
  quote: ProductBuilderQuoteResult
  lang: Language
}): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const q = () => props.quote.pricing.effectiveQuote
  const money = (amount: Money) => formatMoney(amount, q().currency, props.lang)
  const walkInPrice = () => (savingsOf(props.quote) ? props.quote.pricing.walkInBaseQuote?.grossTotal : undefined)
  return (
    <>
      <span class="mp-dock-label">{t('cfg-quote-gross')}</span>
      <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '8px', 'min-width': '0' }}>
        <span class="mp-dock-price">{money(q().grossTotal)}</span>
        <Show when={walkInPrice()}>
          {price => (
            <span class="mp-hide-sm" style={{ ...smallText, 'text-decoration': 'line-through' }}>
              {money(price())}
            </span>
          )}
        </Show>
      </div>
      <span class="mp-dock-sub">{t('cfg-dock-unit', { unit: money(unitNetOf(props.quote)), qty: q().quantity })}</span>
    </>
  )
}

function DockSheet(props: DockProps): JSX.Element {
  return (
    <div class="mp-dock-sheet">
      <div class="mp-dock-grabber" />
      <div style={{ ...rowBetween, gap: '10px' }}>
        <h2 style={{ ...sectionTitle, margin: '0', 'font-size': '16px' }}>{props.ctrl.i18n.t('cfg-quote-title')}</h2>
        <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '6px' }}>
          <CurrencySwitch ctrl={props.ctrl} lang={props.lang} />
          <button
            class="mp-icon-btn mp-icon-btn-sm"
            aria-label={props.lang === 'Cs' ? 'Zavřít' : 'Close'}
            onClick={() => props.ctrl.collapseDock()}
          >
            <Icon name="Close" size={16} />
          </button>
        </div>
      </div>
      <QuoteStatusSwitch ctrl={props.ctrl} withButtons={false}>
        {quote => (
          <>
            <PriceBlock ctrl={props.ctrl} quote={quote()} lang={props.lang} />
            <SavingsAndBadges ctrl={props.ctrl} quote={quote()} lang={props.lang} />
            <ConfigRecap ctrl={props.ctrl} quote={quote()} lang={props.lang} />
            <QuoteFootnotes ctrl={props.ctrl} quote={quote()} lang={props.lang} />
            <Show when={asStorefront(props.host)}>
              {host => <QuickOrderButton ctrl={props.ctrl} host={host()} quote={quote()} iconSize={16} />}
            </Show>
          </>
        )}
      </QuoteStatusSwitch>
    </div>
  )
}
