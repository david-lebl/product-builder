import type { Language } from '@mpb/shared'
import { LocalizedString } from '@mpb/shared'
import type { ProductBuilderQuoteResult } from '@mpb/storefront-api'
import { ConfiguratorView, type DraftConfig } from '@mpb/ui-configurator'
import { labelStyle, Palette, type Ref, rowBetween, run, sectionTitle, smallText } from '@mpb/ui-kit'
import { Languages } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import type { CalculatorState } from './calculator-state.ts'
import { formatEmailBody, formatEmailSummary } from './email-summary.ts'

export type CalculatorViewProps = {
  state: CalculatorState
  onCopyText: (text: string) => unknown
  onOpenMailto: (to: string, subject: string, body: string) => unknown
}

/** The standalone, embeddable price calculator: the shared configurator with an "order by e-mail" dialog. */
export function CalculatorView(props: CalculatorViewProps): JSX.Element {
  const i18n = props.state.configurator.i18n
  return (
    <div class="mp-calc-root">
      <div
        style={{
          'flex-direction': 'row',
          'flex-wrap': 'wrap',
          'justify-content': 'space-between',
          'align-items': 'center',
          gap: '12px',
        }}
      >
        <div style={{ 'flex-direction': 'column', gap: '2px' }}>
          <h2 style={{ margin: '0', 'font-size': '20px', 'font-weight': '800', color: Palette.ink }}>
            {i18n.t('calc-title')}
          </h2>
          <span style={smallText}>{i18n.t('brand-name')}</span>
        </div>
        <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '8px', 'flex-wrap': 'wrap' }}>
          <div
            style={{
              'flex-direction': 'row',
              gap: '2px',
              padding: '3px',
              'border-radius': '10px',
              'background-color': Palette.surface,
              border: `1px solid ${Palette.edge}`,
            }}
          >
            <For each={Languages.switchOptions}>
              {option => (
                <button
                  class={
                    i18n.language() === option.value
                      ? 'mp-btn mp-btn-primary mp-btn-sm'
                      : 'mp-btn mp-btn-ghost mp-btn-sm'
                  }
                  style={{ padding: '4px 8px', 'font-size': '12px' }}
                  onClick={() => i18n.setLanguage(option.value)}
                >
                  {option.label}
                </button>
              )}
            </For>
          </div>
        </div>
      </div>
      <div
        style={{
          padding: '10px 14px',
          'border-radius': '10px',
          'background-color': Palette.brandSoft,
          border: `1px solid ${Palette.brandBorder}`,
          color: Palette.brandDark,
          'font-size': '13px',
        }}
      >
        {i18n.t('calc-disclaimer')}
      </div>
      <ConfiguratorView ctrl={props.state.configurator} host={props.state.host} showHeader={false} />
      <Show when={props.state.emailRequest()}>
        {request => <EmailOrderDialog {...props} draft={request().draft} quote={request().quote} />}
      </Show>
    </div>
  )
}

function EmailOrderDialog(
  props: CalculatorViewProps & { draft: DraftConfig; quote: ProductBuilderQuoteResult },
): JSX.Element {
  const { i18n } = props.state.configurator
  const lang = (): Language => i18n.language()
  const summary = () =>
    formatEmailSummary(props.draft, props.quote, props.quote.pricing.effectiveQuote.currency, lang())
  const subject = () => {
    const product = LocalizedString.text(props.quote.configuration.product.categoryName, lang())
    const { quantity } = props.draft.specs
    return lang() === 'Cs'
      ? `Poptávka tisku: ${product} (${quantity} ks)`
      : `Print Quote Request: ${product} (${quantity} pcs)`
  }
  const openMailClient = () => {
    const { recipient, senderName, senderEmail, note } = props.state
    const sender = { name: senderName.peek(), email: senderEmail.peek(), note: note.peek() }
    return props.onOpenMailto(recipient.peek().trim(), subject(), formatEmailBody(sender, summary()))
  }
  const copy = async () => {
    await props.onCopyText(summary())
    props.state.copied.set(true)
  }
  const field = (labelKey: string, value: Ref<string>, type: 'text' | 'email', placeholder?: string) => (
    <div class="mp-field">
      <label style={labelStyle}>{i18n.t(labelKey)}</label>
      <input
        type={type}
        class="mp-input"
        value={value()}
        placeholder={placeholder}
        onInput={ev => value.set(ev.currentTarget.value)}
      />
    </div>
  )
  return (
    <div class="mp-modal-backdrop">
      <div class="mp-modal">
        <div style={rowBetween}>
          <h2 style={{ ...sectionTitle, margin: '0' }}>{i18n.t('calc-email-title')}</h2>
          <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => props.state.emailRequest.set(undefined)}>
            {i18n.t('nav-close')}
          </button>
        </div>
        <div class="mp-field-row">
          {field('calc-email-recipient', props.state.recipient, 'email')}
          {field('calc-email-your-name', props.state.senderName, 'text', 'Jan Novák')}
        </div>
        {field('calc-email-your-email', props.state.senderEmail, 'email', 'jan@example.com')}
        <div class="mp-field">
          <label style={labelStyle}>{i18n.t('calc-email-note')}</label>
          <textarea
            class="mp-input"
            style={{ 'min-height': '68px' }}
            value={props.state.note()}
            onInput={ev => props.state.note.set(ev.currentTarget.value)}
          />
        </div>
        <div style={{ 'flex-direction': 'column', gap: '6px' }}>
          <label style={labelStyle}>{i18n.t('calc-email-preview')}</label>
          <pre
            style={{
              margin: '0',
              padding: '12px',
              'border-radius': '10px',
              'background-color': Palette.surfaceAlt,
              border: `1px solid ${Palette.edge}`,
              'font-size': '12px',
              'font-family': 'monospace',
              'overflow-x': 'auto',
            }}
          >
            {summary()}
          </pre>
        </div>
        <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '8px' }}>
          <button class="mp-btn mp-btn-primary" style={{ 'flex-grow': '1' }} onClick={() => run(openMailClient)}>
            {i18n.t('calc-email-open-client')}
          </button>
          <button class="mp-btn mp-btn-secondary" onClick={() => run(copy)}>
            {i18n.t(props.state.copied() ? 'calc-email-copied' : 'calc-email-copy')}
          </button>
        </div>
      </div>
    </div>
  )
}
