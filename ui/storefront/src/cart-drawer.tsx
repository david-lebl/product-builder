import { CartLine, type CartView, ComponentSnapshot } from '@mpb/ordering-core'
import { type Decimal, LocalizedString, Money } from '@mpb/shared'
import {
  Badge,
  Icon,
  labelStyle,
  mutedText,
  Palette,
  type Ref,
  ref,
  rowBetween,
  rowSm,
  run,
  sectionTitle,
  smallText,
} from '@mpb/ui-kit'
import {
  formatDimension,
  formatMoney,
  formatWeight,
  LineSpecFormat,
  ProductionNoteBox,
  speedLabel,
} from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { CartLineArtwork } from './cart-line-artwork.tsx'
import type { StorefrontState } from './storefront-state.ts'

const DEMO_PROMO_CODES = ['SAVE10', 'FREESHIP', 'FLAT100', 'VIP25', 'ONEUSE']

const box: JSX.CSSProperties = { padding: '14px', 'border-radius': '12px', border: `1px solid ${Palette.edge}` }

/** Slide-over shopping cart with copy steppers, promo code input + quick demo chips, and live totals. */
export function CartDrawer(props: { state: StorefrontState }): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  const promoInput = ref('')
  const close = () => state.cartDrawerOpen.set(false)
  const filledCart = () => {
    const cart = state.cart()
    return cart && cart.lines.length > 0 ? cart : undefined
  }
  return (
    <Show when={state.cartDrawerOpen()}>
      <div class="mp-backdrop mp-cart-backdrop" onClick={ev => ev.target === ev.currentTarget && close()}>
        <div class="mp-drawer" role="dialog" aria-modal="true">
          <div class="mp-drawer-grabber" aria-hidden="true" />
          <div class="mp-drawer-header">
            <div style={rowSm}>
              <span style={{ 'flex-direction': 'row', color: Palette.brand }}>
                <Icon name="Cart" size={20} />
              </span>
              <h2 style={{ ...sectionTitle, margin: '0' }}>{t('cart-title')}</h2>
            </div>
            <button class="mp-icon-btn mp-icon-btn-sm" aria-label="Close" onClick={close}>
              <Icon name="Close" size={17} />
            </button>
          </div>
          <Show
            when={filledCart()}
            fallback={
              <div class="mp-drawer-body">
                <div
                  style={{
                    'flex-direction': 'column',
                    'align-items': 'center',
                    'text-align': 'center',
                    gap: '10px',
                    padding: '40px 12px',
                  }}
                >
                  <h3 style={{ margin: '0', 'font-size': '17px', color: Palette.ink }}>{t('cart-empty-title')}</h3>
                  <p style={{ ...mutedText, margin: '0' }}>{t('cart-empty-desc')}</p>
                  <button
                    class="mp-btn mp-btn-primary"
                    onClick={() => {
                      close()
                      run(state.openCatalog)
                    }}
                  >
                    {t('cart-browse-cta')}
                  </button>
                </div>
              </div>
            }
          >
            {cart => <FilledCart state={state} cart={cart()} promoInput={promoInput} />}
          </Show>
        </div>
      </div>
    </Show>
  )
}

type CartProps = { state: StorefrontState; cart: CartView }

function FilledCart(props: CartProps & { promoInput: Ref<string> }): JSX.Element {
  const { state } = props
  const money = (amount: Money) => formatMoney(amount, props.cart.currency, state.i18n.language())
  return (
    <>
      <div class="mp-drawer-body">
        <div style={{ 'flex-direction': 'column', gap: '10px' }}>
          <For each={props.cart.lines}>{line => <Line state={state} cart={props.cart} line={line} />}</For>
        </div>
        <PromoCode {...props} />
        <Totals {...props} />
        {/* At the bottom of the scrollable body, away from the pinned checkout button. */}
        <button
          class="mp-btn mp-btn-ghost mp-btn-sm"
          style={{ width: '100%', color: Palette.roseInk }}
          onClick={() => run(() => state.clearCart())}
        >
          {state.i18n.t('cart-clear')}
        </button>
      </div>
      <div class="mp-drawer-footer">
        <div class="mp-num" style={rowBetween}>
          <div style={{ 'flex-direction': 'column', gap: '1px' }}>
            <span style={{ 'font-weight': '700', 'font-size': '14px', color: Palette.ink }}>
              {state.i18n.t('cart-total-gross')}
            </span>
            <span style={smallText}>
              {state.i18n.t('cart-excl-vat-summary', { amount: money(props.cart.netTotal) })}
            </span>
          </div>
          <span style={{ 'font-weight': '800', 'font-size': '20px', color: Palette.ink }}>
            {money(props.cart.grossTotal)}
          </span>
        </div>
        <button
          class="mp-btn mp-btn-primary mp-btn-lg mp-drawer-cta"
          onClick={() => run(() => state.startCartCheckout())}
        >
          {state.i18n.t('cart-checkout-cta')}
        </button>
      </div>
    </>
  )
}

function Line(props: CartProps & { line: CartLine }): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  const lang = state.i18n.language
  const id = () => props.line.lineId
  const first = () => props.line.product.components[0]!
  const stepper = (label: string, delta: number) => (
    <button
      class="mp-btn mp-btn-secondary mp-btn-sm"
      style={{ padding: '2px 9px' }}
      onClick={() => run(() => state.updateCartLineCopies(id(), props.line.copies + delta))}
    >
      {label}
    </button>
  )
  return (
    <div style={{ ...box, 'flex-direction': 'column', gap: '8px', 'background-color': Palette.surfaceAlt }}>
      <div style={rowBetween}>
        <div style={{ 'flex-direction': 'column', gap: '2px' }}>
          <div style={{ 'font-weight': '700', 'font-size': '14px', color: Palette.ink }}>
            {LocalizedString.text(props.line.product.categoryName, lang())}
          </div>
          <div style={smallText}>
            {`${LocalizedString.text(first().materialName, lang())} · ${formatDimension(first().finishedSize)} · ${props.line.runQuantity} pcs`}
          </div>
          <div class="mp-cart-line-spec" style={smallText}>
            {LineSpecFormat.lineSummary(props.line.product, lang())}
          </div>
        </div>
        <button
          class="mp-btn mp-btn-ghost mp-btn-sm"
          style={{ color: Palette.roseInk, padding: '4px 8px' }}
          onClick={() => run(() => state.removeCartLine(id()))}
        >
          {t('cart-remove')}
        </button>
      </div>
      <div class="mp-cart-line-actions">
        <button
          class="mp-btn mp-btn-ghost mp-btn-sm mp-cart-line-edit"
          onClick={() => run(() => state.editCartLine(id()))}
        >
          <Icon name="Pencil" size={14} />
          <span>{t('cart-edit')}</span>
        </button>
        <button
          class="mp-btn mp-btn-ghost mp-btn-sm mp-cart-line-copy"
          onClick={() => run(() => state.copyCartLine(id()))}
        >
          <Icon name="Copy" size={14} />
          <span>{t('cart-copy')}</span>
        </button>
      </div>
      <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '6px' }}>
        <Badge tone="Brand">{speedLabel(props.line.speed, lang())}</Badge>
        <Show when={ComponentSnapshot.inkNotation(first())}>{ink => <Badge tone="Neutral">{ink()}</Badge>}</Show>
        <Show when={CartLine.totalWeightGrams(props.line)}>
          {(grams: () => Decimal) => <Badge tone="Neutral">{formatWeight(grams())}</Badge>}
        </Show>
        <CartLineArtwork state={state} line={props.line} onAddArtwork={() => state.editCartLine(id())} />
      </div>
      <div style={rowBetween}>
        <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '6px' }}>
          <span style={smallText}>{t('cart-copies')}</span>
          {stepper('−', -1)}
          <span style={{ 'font-weight': '700', 'font-size': '14px', 'min-width': '20px', 'text-align': 'center' }}>
            {props.line.copies}
          </span>
          {stepper('+', 1)}
        </div>
        <span style={{ 'font-weight': '800', 'font-size': '15px', color: Palette.ink }}>
          {formatMoney(CartLine.lineGrossTotal(props.line), props.cart.currency, lang())}
        </span>
      </div>
      {/* Changed only by editing the whole line (Edit above), like every other part of it. */}
      <Show when={props.line.productionNote}>{note => <ProductionNoteBox note={note()} i18n={state.i18n} />}</Show>
    </div>
  )
}

function PromoCode(props: CartProps & { promoInput: Ref<string> }): JSX.Element {
  const { state, promoInput } = props
  const t = (key: string) => state.i18n.t(key)
  const lang = state.i18n.language
  return (
    <div style={{ ...box, 'flex-direction': 'column', gap: '8px' }}>
      <label style={labelStyle}>{t('cart-promo-label')}</label>
      <Show
        when={props.cart.appliedPromo}
        fallback={
          <div style={{ 'flex-direction': 'column', gap: '8px' }}>
            <div style={{ 'flex-direction': 'row', gap: '8px' }}>
              <input
                class="mp-input"
                style={{ 'flex-grow': '1' }}
                value={promoInput()}
                onInput={ev => promoInput.set(ev.currentTarget.value)}
                placeholder="SAVE10, FREESHIP..."
              />
              <button
                class="mp-btn mp-btn-secondary"
                onClick={() => run(() => state.applyCartPromo(promoInput.peek()))}
              >
                {t('cart-promo-apply')}
              </button>
            </div>
            <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '6px', 'align-items': 'center' }}>
              <span style={smallText}>{t('cart-promo-try')}</span>
              <For each={DEMO_PROMO_CODES}>
                {code => (
                  <button
                    class="mp-pill"
                    style={{ padding: '3px 9px', 'font-size': '11px' }}
                    onClick={() => {
                      promoInput.set(code)
                      run(() => state.applyCartPromo(code))
                    }}
                  >
                    {code}
                  </button>
                )}
              </For>
            </div>
          </div>
        }
      >
        {promo => (
          <div
            style={{
              ...rowBetween,
              padding: '8px 10px',
              'border-radius': '8px',
              'background-color': Palette.emeraldSoft,
              border: `1px solid ${Palette.emeraldBorder}`,
            }}
          >
            <div style={{ 'flex-direction': 'row', gap: '6px', 'align-items': 'center' }}>
              <Badge tone="Emerald">{promo().code}</Badge>
              <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.emeraldInk }}>
                {promo().freeDelivery
                  ? lang() === 'Cs'
                    ? 'Doprava zdarma'
                    : 'Free Shipping'
                  : `−${formatMoney(promo().discountNet, props.cart.currency, lang())}`}
              </span>
            </div>
            <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => run(() => state.removeCartPromo())}>
              {t('cart-promo-remove')}
            </button>
          </div>
        )}
      </Show>
      <Show when={state.cartError()}>
        {message => (
          <div style={{ 'font-size': '12px', color: Palette.roseInk, 'font-weight': '600' }}>{message()}</div>
        )}
      </Show>
    </div>
  )
}

/** Itemized totals; the grand total is in the pinned footer. */
function Totals(props: CartProps): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  const money = (amount: Money) => formatMoney(amount, props.cart.currency, props.state.i18n.language())
  const row: JSX.CSSProperties = { ...rowBetween, 'font-size': '13px' }
  return (
    <div
      class="mp-num"
      style={{ ...box, 'flex-direction': 'column', gap: '6px', 'background-color': Palette.surfaceAlt }}
    >
      <div style={row}>
        <span style={{ color: Palette.inkSecondary }}>{t('cart-subtotal-net')}</span>
        <span style={{ 'font-weight': '600' }}>{money(props.cart.linesNetTotal)}</span>
      </div>
      <Show when={Money.isPositive(props.cart.promoDiscountNet)}>
        <div style={row}>
          <span style={{ color: Palette.emeraldInk }}>{t('cart-promo-discount')}</span>
          <span style={{ 'font-weight': '700', color: Palette.emeraldInk }}>
            {`−${money(props.cart.promoDiscountNet)}`}
          </span>
        </div>
      </Show>
      <div style={row}>
        <span style={{ color: Palette.inkSecondary }}>{t('cart-tax')}</span>
        <span>{money(props.cart.taxTotal)}</span>
      </div>
    </div>
  )
}
