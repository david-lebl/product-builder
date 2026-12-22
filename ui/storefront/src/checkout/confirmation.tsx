import { OrderLine, type PaymentInstructions } from '@mpb/ordering-core'
import { LocalizedString } from '@mpb/shared'
import type { CheckoutConfirmation } from '@mpb/storefront-api'
import { Badge, mutedText, Palette, QrCodeVisual, rowBetween, run, sectionTitle, smallText } from '@mpb/ui-kit'
import { formatMoney, orderStatusLabel, speedLabel } from '@mpb/ui-shared'
import { For, type JSX, Match, Show, Switch } from 'solid-js'
import { AppRoute } from '../app-route.ts'
import { caseOf } from '../case-of.ts'
import { LinkToAccountCard } from '../order-link-view.tsx'
import type { StorefrontState } from '../storefront-state.ts'

/** The placed order: its number, how to pay it, what was ordered and where to follow it. */
export function Confirmation(props: { state: StorefrontState; confirmation: CheckoutConfirmation }): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  const lang = state.i18n.language
  const order = () => props.confirmation.order
  const fact = (label: string, style: JSX.CSSProperties, value: () => string) => (
    <div class="mp-field">
      <span style={{ ...smallText, 'font-weight': '700' }}>{t(label)}</span>
      <span style={style}>{value()}</span>
    </div>
  )
  const factStyle: JSX.CSSProperties = { 'font-weight': '700', 'font-size': '15px' }
  return (
    <div style={{ 'flex-direction': 'column', gap: '20px', 'max-width': '820px', margin: '0 auto', width: '100%' }}>
      <div class="mp-card" style={{ gap: '16px' }}>
        <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '10px' }}>
          <Badge tone="Emerald">{t('confirm-badge')}</Badge>
          <span style={{ 'font-weight': '800', 'font-size': '15px', color: Palette.ink }}>{order().orderNumber}</span>
        </div>
        <h1 style={{ margin: '0', 'font-size': '26px', 'font-weight': '800', color: Palette.ink }}>
          {t('confirm-title')}
        </h1>
        <div class="mp-field-row">
          {fact('confirm-order-number', factStyle, () => order().orderNumber)}
          {fact('confirm-status', factStyle, () => orderStatusLabel(order().status, lang()))}
          {fact('confirm-amount', { 'font-weight': '800', 'font-size': '18px', color: Palette.brand }, () =>
            formatMoney(order().totals.grandTotalGross, order().totals.currency, lang()),
          )}
        </div>
      </div>

      <div class="mp-card">
        <h2 style={{ ...sectionTitle, margin: '0' }}>{t('confirm-payment-title')}</h2>
        <Payment state={state} instructions={props.confirmation.paymentInstructions} />
      </div>

      <div class="mp-card">
        <h2 style={{ ...sectionTitle, margin: '0' }}>{t('confirm-items-title')}</h2>
        <div style={{ 'flex-direction': 'column', gap: '8px' }}>
          <For each={order().lines}>
            {line => (
              <div style={{ ...rowBetween, 'font-size': '14px' }}>
                <span>
                  {`${line.copies}× ${LocalizedString.text(line.product.categoryName, lang())} · ${line.runQuantity} pcs (${speedLabel(line.speed, lang())})`}
                </span>
                <span style={{ 'font-weight': '700' }}>
                  {formatMoney(OrderLine.lineGrossTotal(line), line.price.currency, lang())}
                </span>
              </div>
            )}
          </For>
        </div>
        <div
          style={{
            'flex-direction': 'row',
            'flex-wrap': 'wrap',
            gap: '10px',
            padding: '12px 0 0 0',
            'border-top': `1px solid ${Palette.edge}`,
          }}
        >
          <button class="mp-btn mp-btn-primary" onClick={() => run(() => state.openBuilder())}>
            {t('confirm-btn-new')}
          </button>
          {/* A guest follows the order through its own page (the link e-mailed with it), customers in their account. */}
          <Show
            when={order().accessKey}
            fallback={
              <button class="mp-btn mp-btn-secondary" onClick={() => run(state.openAccount)}>
                {t('confirm-btn-orders')}
              </button>
            }
          >
            {key => (
              <button
                class="mp-btn mp-btn-secondary"
                onClick={() => run(() => state.navigate(AppRoute.OrderLink(key())))}
              >
                {t('confirm-btn-order-link')}
              </button>
            )}
          </Show>
        </div>
        <Show when={order().accessKey}>
          <p style={{ ...mutedText, margin: '0' }}>{t('confirm-order-link-note')}</p>
        </Show>
      </div>
      <Show when={order().accessKey}>{key => <LinkToAccountCard state={state} accessKey={key()} />}</Show>
    </div>
  )
}

function Payment(props: { state: StorefrontState; instructions: PaymentInstructions }): JSX.Element {
  const { i18n } = props.state
  const t = (key: string, args?: Record<string, string>) => i18n.t(key, args)
  const row = (label: string, value: () => string) => (
    <div style={{ ...rowBetween, 'font-size': '13px' }}>
      <span style={{ color: Palette.inkSecondary }}>{t(label)}</span>
      <span style={{ 'font-weight': '700', color: Palette.ink }}>{value()}</span>
    </div>
  )
  const notice = (colors: JSX.CSSProperties, title: string, text: () => string) => (
    <div style={{ padding: '14px', 'border-radius': '12px', ...colors }}>
      <div style={{ 'font-weight': '700' }}>{t(title)}</div>
      <p style={{ margin: '4px 0 0 0', 'font-size': '14px' }}>{text()}</p>
    </div>
  )
  return (
    <Switch>
      <Match when={caseOf(props.instructions, 'BankTransferQR')}>
        {transfer => (
          <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '24px', 'align-items': 'flex-start' }}>
            <div style={{ 'flex-direction': 'column', 'align-items': 'center', gap: '8px' }}>
              <QrCodeVisual payload={transfer().qrPayload} size={168} />
              <span style={{ ...smallText, 'font-weight': '700' }}>{t('confirm-qr-title')}</span>
            </div>
            <div style={{ 'flex-direction': 'column', gap: '8px', 'flex-grow': '1', 'min-width': '240px' }}>
              {row('confirm-iban', () => transfer().iban)}
              <Show when={transfer().bic}>{bic => row('confirm-bic', bic)}</Show>
              {row('confirm-holder', () => transfer().accountHolder)}
              {row('confirm-vs', () => transfer().variableSymbol)}
              {row('confirm-amount', () => formatMoney(transfer().amount, transfer().currency, i18n.language()))}
              <div
                style={{
                  'flex-direction': 'column',
                  gap: '4px',
                  padding: '8px',
                  'border-radius': '8px',
                  'background-color': Palette.surfaceAlt,
                  border: `1px solid ${Palette.edge}`,
                }}
              >
                <span style={{ ...smallText, 'font-weight': '700' }}>{t('confirm-qr-payload')}</span>
                <code style={{ 'font-size': '11px', color: Palette.inkSecondary, 'font-family': 'monospace' }}>
                  {transfer().qrPayload}
                </code>
              </div>
            </div>
          </div>
        )}
      </Match>
      <Match when={caseOf(props.instructions, 'InvoiceScheduled')}>
        {invoice =>
          notice(
            {
              'background-color': Palette.emeraldSoft,
              border: `1px solid ${Palette.emeraldBorder}`,
              color: Palette.emeraldInk,
            },
            'confirm-invoice-title',
            () => t('confirm-invoice-desc', { ref: invoice().invoiceReference, days: String(invoice().dueDays) }),
          )
        }
      </Match>
      <Match when={caseOf(props.instructions, 'CardPending')}>
        {card =>
          notice(
            {
              'background-color': Palette.brandSoft,
              border: `1px solid ${Palette.brandBorder}`,
              color: Palette.brandDark,
            },
            'confirm-card-title',
            () => card().message,
          )
        }
      </Match>
    </Switch>
  )
}
