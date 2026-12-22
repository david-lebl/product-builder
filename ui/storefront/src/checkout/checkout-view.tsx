import { AlertBanner, Palette, rowBetween, run, sectionTitle } from '@mpb/ui-kit'
import { type JSX, Show } from 'solid-js'
import type { StorefrontState } from '../storefront-state.ts'
import { CheckoutDock } from './checkout-dock.tsx'
import type { CheckoutSession } from './checkout-session.ts'
import { ContactStep, DeliveryStep, NoteStep, PaymentStep } from './checkout-steps.tsx'
import { Confirmation } from './confirmation.tsx'
import { OrderSummary } from './order-summary.tsx'

export type CheckoutProps = { state: StorefrontState; session: CheckoutSession }

/** Checkout form of a `CheckoutSession`, replaced by the confirmation once the order is placed. */
export function CheckoutView(props: CheckoutProps): JSX.Element {
  return (
    <Show when={props.session.confirmationRef()} fallback={<CheckoutForm {...props} />}>
      {confirmation => <Confirmation state={props.state} confirmation={confirmation()} />}
    </Show>
  )
}

function CheckoutForm(props: CheckoutProps): JSX.Element {
  const { state, session } = props
  const t = (key: string) => state.i18n.t(key)
  return (
    <div style={{ 'flex-direction': 'column', gap: '20px', width: '100%' }}>
      <div style={rowBetween}>
        <h1 style={{ margin: '0', 'font-size': '26px', 'font-weight': '800', color: Palette.ink }}>
          {t('checkout-title')}
        </h1>
        <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => run(state.openCatalog)}>
          ← {t('checkout-back-catalog')}
        </button>
      </div>
      <Show when={session.source._tag === 'QuickSingleLine'}>
        <div
          style={{
            padding: '12px 14px',
            'border-radius': '12px',
            'background-color': Palette.brandSoft,
            border: `1px solid ${Palette.brandBorder}`,
            color: Palette.brandDark,
            'font-size': '13px',
            'font-weight': '600',
          }}
        >
          {t('checkout-quick-banner')}
        </div>
      </Show>
      <Show when={session.errorRef()}>
        {message => <AlertBanner tone="Rose" title={<span>Error</span>} lines={[message()]} />}
      </Show>
      <div class="mp-split-layout">
        <div class="mp-split-main">
          <ContactStep {...props} />
          <DeliveryStep {...props} />
          <PaymentStep {...props} />
          <NoteStep {...props} />
        </div>
        {/* Desktop summary; at 960px and below the sticky bottom dock takes over. */}
        <div class="mp-split-aside mp-dock-aside">
          <div class="mp-card">
            <h2 style={{ ...sectionTitle, margin: '0' }}>{t('checkout-summary-title')}</h2>
            <OrderSummary {...props} />
            <Show when={session.previewRef()}>
              <button
                class="mp-btn mp-btn-primary mp-btn-lg"
                disabled={session.submittingRef()}
                onClick={() => run(() => session.submitOrder())}
              >
                {t(session.submittingRef() ? 'checkout-placing' : 'checkout-place-order')}
              </button>
            </Show>
          </div>
        </div>
      </div>
      <CheckoutDock {...props} />
    </div>
  )
}
