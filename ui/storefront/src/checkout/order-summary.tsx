import { CartLine } from '@mpb/ordering-core'
import { LocalizedString, Money } from '@mpb/shared'
import type { CheckoutPreview } from '@mpb/storefront-api'
import { Badge, mutedText, Palette, rowBetween } from '@mpb/ui-kit'
import { formatMoney } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { CartLineArtwork } from '../cart-line-artwork.tsx'
import type { CheckoutProps } from './checkout-view.tsx'

/** The priced lines and totals of the checkout (sidebar on desktop, sheet of the dock below 960px). */
export function OrderSummary(props: CheckoutProps): JSX.Element {
  return (
    <Show
      when={props.session.previewRef()}
      fallback={<span style={mutedText}>{props.state.i18n.t('cfg-quote-calculating')}</span>}
    >
      {preview => (
        <div style={{ 'flex-direction': 'column', gap: '12px' }}>
          <div style={{ 'flex-direction': 'column', gap: '8px' }}>
            <For each={preview().lines}>{line => <SummaryLine {...props} preview={preview()} line={line} />}</For>
          </div>
          <Totals {...props} preview={preview()} />
        </div>
      )}
    </Show>
  )
}

function SummaryLine(props: CheckoutProps & { preview: CheckoutPreview; line: CartLine }): JSX.Element {
  const { state, session } = props
  const lang = state.i18n.language
  return (
    <div style={{ 'flex-direction': 'column', gap: '4px' }}>
      <div style={{ ...rowBetween, 'font-size': '13px' }}>
        <span style={{ color: Palette.inkSecondary }}>
          {`${props.line.copies}× ${LocalizedString.text(props.line.product.categoryName, lang())} (${props.line.runQuantity} pcs)`}
        </span>
        <span style={{ 'font-weight': '600' }}>
          {formatMoney(CartLine.lineNetTotal(props.line), props.preview.currency, lang())}
        </span>
      </div>
      <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', 'align-items': 'center', gap: '4px' }}>
        {/* Cart lines re-open for editing; a quick order is still in the configurator's hands. */}
        <CartLineArtwork
          state={state}
          line={props.line}
          onAddArtwork={
            session.source._tag === 'FromCart' ? () => state.editCartLine(props.line.lineId, 'Checkout') : undefined
          }
        />
        <Show when={props.line.productionNote !== undefined}>
          <Badge tone="Brand">{state.i18n.t('note-production-badge')}</Badge>
        </Show>
      </div>
    </div>
  )
}

function Totals(props: CheckoutProps & { preview: CheckoutPreview }): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  const money = (amount: Money) => formatMoney(amount, props.preview.currency, props.state.i18n.language())
  const row = (label: string, amount: () => Money) => (
    <div style={{ ...rowBetween, 'font-size': '13px' }}>
      <span style={{ color: Palette.inkSecondary }}>{t(label)}</span>
      <span>{money(amount())}</span>
    </div>
  )
  return (
    <div
      class="mp-num"
      style={{
        'flex-direction': 'column',
        gap: '6px',
        padding: '12px',
        'border-radius': '12px',
        'background-color': Palette.surfaceAlt,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      {row('cart-subtotal-net', () => props.preview.itemsNetTotal)}
      <Show when={Money.isPositive(props.preview.promoDiscountNet)}>
        <div style={{ ...rowBetween, 'font-size': '13px' }}>
          <span style={{ color: Palette.emeraldInk }}>{t('cart-promo-discount')}</span>
          <span style={{ color: Palette.emeraldInk, 'font-weight': '700' }}>
            {`−${money(props.preview.promoDiscountNet)}`}
          </span>
        </div>
      </Show>
      {row('checkout-shipping', () => props.preview.shippingNet)}
      {row('cart-tax', () => props.preview.taxTotal)}
      <div style={{ ...rowBetween, padding: '8px 0 0 0', 'border-top': `1px solid ${Palette.edge}` }}>
        <span style={{ 'font-weight': '700' }}>{t('cart-total-gross')}</span>
        <span style={{ 'font-size': '22px', 'font-weight': '800', color: Palette.ink }}>
          {money(props.preview.grandTotalGross)}
        </span>
      </div>
    </div>
  )
}
