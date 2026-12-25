import { Money } from '@mpb/shared'
import { Icon, Palette, rowBetween, run, sectionTitle } from '@mpb/ui-kit'
import { formatMoney, pluralKey } from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import type { CheckoutProps } from './checkout-view.tsx'
import { OrderSummary } from './order-summary.tsx'

/** Below 960px the summary sidebar is hidden and this dock sticks to the bottom of the viewport: a compact bar (live
 * grand total + item count / shipping + "Place order") that expands into a sheet with the full summary. A validation
 * error is echoed right above the bar, so placing the order mid-form gives feedback without scrolling up.
 */
export function CheckoutDock(props: CheckoutProps): JSX.Element {
  const { session } = props
  const { i18n } = props.state
  const inLang = (cs: string, en: string) => (i18n.language() === 'Cs' ? cs : en)
  const expanded = session.dockExpanded
  return (
    <>
      <Show when={expanded()}>
        <div class="mp-dock-backdrop" aria-hidden="true" onClick={() => session.collapseDock()} />
      </Show>
      <div
        class={expanded() ? 'mp-dock mp-dock-open' : 'mp-dock'}
        role="region"
        aria-label={inLang('Shrnutí objednávky', 'Order Summary')}
      >
        <Show when={expanded()}>
          <div class="mp-dock-sheet">
            <div class="mp-dock-grabber" />
            <div style={{ ...rowBetween, gap: '10px' }}>
              <h2 style={{ ...sectionTitle, margin: '0', 'font-size': '16px' }}>{i18n.t('checkout-summary-title')}</h2>
              <button
                class="mp-icon-btn mp-icon-btn-sm"
                aria-label={inLang('Zavřít', 'Close')}
                onClick={() => session.collapseDock()}
              >
                <Icon name="Close" size={16} />
              </button>
            </div>
            <OrderSummary {...props} />
          </div>
        </Show>
        <Show when={session.errorRef()}>
          {message => (
            <div class="mp-dock-error" role="alert">
              <Icon name="AlertTriangle" size={15} />
              <span>{message()}</span>
            </div>
          )}
        </Show>
        <div class="mp-dock-bar">
          <button
            class="mp-dock-toggle"
            aria-expanded={expanded()}
            aria-label={inLang('Zobrazit shrnutí objednávky', 'Show order summary')}
            onClick={() => session.toggleDock()}
          >
            <DockTotal {...props} />
            <span class="mp-dock-chevron">
              <Icon name={expanded() ? 'ChevronDown' : 'ChevronUp'} size={18} />
            </span>
          </button>
          <button
            class="mp-btn mp-btn-primary mp-dock-cta"
            disabled={session.submittingRef() || !session.previewRef()}
            onClick={() => run(() => session.submitOrder())}
          >
            {i18n.t(session.submittingRef() ? 'checkout-placing' : 'checkout-place-order')}
          </button>
        </div>
      </div>
    </>
  )
}

function DockTotal(props: CheckoutProps): JSX.Element {
  const { i18n } = props.state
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
      <span class="mp-dock-label">{i18n.t('cart-total-gross')}</span>
      <Show
        when={props.session.previewRef()}
        fallback={
          <span class="mp-dock-price" style={{ color: Palette.inkMuted, 'font-size': '15px' }}>
            {i18n.t('cfg-quote-calculating')}
          </span>
        }
      >
        {preview => {
          const items = () => preview().lines.reduce((sum, l) => sum + l.copies, 0)
          return (
            <>
              <span class="mp-dock-price">
                {formatMoney(preview().grandTotalGross, preview().currency, i18n.language())}
              </span>
              <div class="mp-dock-sub" style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '5px' }}>
                <span>
                  {i18n.t(pluralKey('checkout-dock-items', items(), i18n.language()), { count: String(items()) })}
                </span>
                <Show when={Money.isZero(preview().shippingNet)}>
                  <span>·</span>
                  <span style={{ color: Palette.emeraldInk }}>{i18n.t('checkout-dock-free-shipping')}</span>
                </Show>
              </div>
            </>
          )
        }}
      </Show>
    </div>
  )
}
