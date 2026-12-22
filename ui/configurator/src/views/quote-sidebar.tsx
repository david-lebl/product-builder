import type { Case, Language } from '@mpb/shared'
import type { ProductBuilderQuoteResult } from '@mpb/storefront-api'
import { rowBetween, sectionTitle } from '@mpb/ui-kit'
import { type JSX, Match, Show, Switch } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import type { ConfiguratorHost } from '../configurator-host.ts'
import type { QuoteStatus } from '../statuses.ts'
import { AddToCartButton, EmailOrderButton, QuickOrderButton } from './order-buttons.tsx'
import {
  CurrencySwitch,
  PriceBlock,
  QuoteErrorBanner,
  QuoteFootnotes,
  QuoteSkeleton,
  SavingsAndBadges,
} from './quote-panel.tsx'

export const readyQuote = (status: QuoteStatus): ProductBuilderQuoteResult | undefined =>
  status._tag === 'Ready' ? status.result : undefined

export const asStorefront = (host: ConfiguratorHost): Case<ConfiguratorHost, 'Storefront'> | undefined =>
  host._tag === 'Storefront' ? host : undefined
export const asCalculator = (host: ConfiguratorHost): Case<ConfiguratorHost, 'Calculator'> | undefined =>
  host._tag === 'Calculator' ? host : undefined

/** The price summary by the quote's status; `children` renders the priced state. */
export function QuoteStatusSwitch(props: {
  ctrl: ConfiguratorController
  withButtons: boolean
  children: (quote: () => ProductBuilderQuoteResult) => JSX.Element
}): JSX.Element {
  const failure = () => {
    const status = props.ctrl.quoteStatus()
    return status._tag === 'Failed' ? status.error : undefined
  }
  return (
    <Switch fallback={<QuoteSkeleton ctrl={props.ctrl} withButtons={props.withButtons} />}>
      <Match when={failure()}>{error => <QuoteErrorBanner ctrl={props.ctrl} error={error()} />}</Match>
      <Match when={readyQuote(props.ctrl.quoteStatus())}>{quote => props.children(quote)}</Match>
    </Switch>
  )
}

/** Live price summary with the host's order buttons (desktop). */
export function QuoteSidebar(props: {
  ctrl: ConfiguratorController
  host: ConfiguratorHost
  lang: Language
}): JSX.Element {
  return (
    <div class="mp-card" style={{ gap: '16px' }}>
      <div style={rowBetween}>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{props.ctrl.i18n.t('cfg-quote-title')}</h2>
        <CurrencySwitch ctrl={props.ctrl} lang={props.lang} />
      </div>
      <QuoteStatusSwitch ctrl={props.ctrl} withButtons>
        {quote => (
          <div style={{ 'flex-direction': 'column', gap: '14px' }}>
            <PriceBlock ctrl={props.ctrl} quote={quote()} lang={props.lang} />
            <SavingsAndBadges ctrl={props.ctrl} quote={quote()} lang={props.lang} />
            <Show when={asStorefront(props.host)}>
              {host => (
                <div style={{ 'flex-direction': 'column', gap: '8px' }}>
                  <AddToCartButton ctrl={props.ctrl} host={host()} quote={quote()} class="mp-btn-lg" />
                  <QuickOrderButton ctrl={props.ctrl} host={host()} quote={quote()} class="mp-btn-lg" iconSize={17} />
                </div>
              )}
            </Show>
            <Show when={asCalculator(props.host)}>
              {host => (
                <EmailOrderButton
                  ctrl={props.ctrl}
                  host={host()}
                  quote={quote()}
                  class="mp-btn-lg"
                  labelKey="cfg-btn-email-order"
                />
              )}
            </Show>
            <QuoteFootnotes ctrl={props.ctrl} quote={quote()} lang={props.lang} />
          </div>
        )}
      </QuoteStatusSwitch>
    </div>
  )
}
