import type { Case } from '@mpb/shared'
import type { ProductBuilderQuoteResult } from '@mpb/storefront-api'
import { Icon, type IconName, run } from '@mpb/ui-kit'
import { type JSX, Show } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import type { ConfiguratorHost } from '../configurator-host.ts'
import type { CartFeedback } from '../statuses.ts'

type StorefrontHost = Case<ConfiguratorHost, 'Storefront'>
type ButtonLook = { tone: string; icon: IconName; label: string }

const lookOf = (feedback: CartFeedback, editing: boolean, compact: boolean): ButtonLook => {
  switch (feedback) {
    case 'Idle':
      return editing
        ? { tone: 'mp-btn-primary', icon: 'Check', label: compact ? 'cfg-dock-save-line' : 'cfg-btn-save-line' }
        : { tone: 'mp-btn-primary', icon: 'Cart', label: compact ? 'cfg-dock-add' : 'cfg-btn-add-cart' }
    case 'Adding':
      return { tone: 'mp-btn-primary', icon: 'Clock', label: editing ? 'cfg-btn-saving-line' : 'cfg-btn-adding' }
    case 'Added':
      return { tone: 'mp-btn-success', icon: 'Check', label: editing ? 'cfg-btn-saved-line' : 'cfg-btn-added' }
  }
}

/** Add-to-cart button with idle → adding → added ✓ feedback ("Save changes" while editing a cart line). */
export function AddToCartButton(props: {
  ctrl: ConfiguratorController
  host: StorefrontHost
  quote: ProductBuilderQuoteResult
  class: string
  compactLabel?: boolean
}): JSX.Element {
  const feedback = () => props.ctrl.cartFeedback()
  const look = () => lookOf(feedback(), props.ctrl.lineMode()?._tag === 'Edit', props.compactLabel === true)
  const add = () => props.ctrl.runAddToCart(() => props.host.onAddToCart(props.ctrl.draft.peek(), props.quote))
  return (
    <button
      class={`mp-btn ${look().tone} ${props.class}`}
      disabled={feedback() === 'Adding'}
      aria-live="polite"
      onClick={() => run(add)}
    >
      <Icon name={look().icon} size={18} />
      <span>{props.ctrl.i18n.t(look().label)}</span>
    </button>
  )
}

/** "Quick Order" for a new product; hidden while a cart line is re-opened (it belongs in the cart). */
export function QuickOrderButton(props: {
  ctrl: ConfiguratorController
  host: StorefrontHost
  quote: ProductBuilderQuoteResult
  class?: string
  iconSize: number
}): JSX.Element {
  const order = () => {
    props.ctrl.collapseDock()
    return props.host.onQuickOrder(props.ctrl.draft.peek(), props.quote)
  }
  return (
    <Show when={!props.ctrl.lineMode()}>
      <button
        class={props.class ? `mp-btn mp-btn-secondary ${props.class}` : 'mp-btn mp-btn-secondary'}
        style={{ width: '100%' }}
        onClick={() => run(order)}
      >
        <Icon name="Zap" size={props.iconSize} />
        <span>{props.ctrl.i18n.t('cfg-btn-quick-order')}</span>
      </button>
    </Show>
  )
}

/** The calculator's only action: request the order by e-mail. */
export function EmailOrderButton(props: {
  ctrl: ConfiguratorController
  host: Case<ConfiguratorHost, 'Calculator'>
  quote: ProductBuilderQuoteResult
  class: string
  labelKey: string
}): JSX.Element {
  return (
    <button
      class={`mp-btn mp-btn-primary ${props.class}`}
      onClick={() => run(() => props.host.onRequestEmailOrder(props.ctrl.draft.peek(), props.quote))}
    >
      <Icon name="Mail" size={17} />
      <span>{props.ctrl.i18n.t(props.labelKey)}</span>
    </button>
  )
}
