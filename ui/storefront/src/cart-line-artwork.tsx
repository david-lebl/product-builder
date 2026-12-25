import { type CartLine, ComponentSnapshot } from '@mpb/ordering-core'
import type { ComponentKey } from '@mpb/shared'
import { Badge, Icon, run } from '@mpb/ui-kit'
import { type JSX, Match, Show, Switch } from 'solid-js'
import type { StorefrontState } from './storefront-state.ts'

/** Printed components of `line` that have no artwork attached yet. */
export const missingArtwork = (line: CartLine): ComponentKey[] =>
  line.product.components.filter(c => ComponentSnapshot.isPrinted(c) && !line.artworkIds[c.key]).map(c => c.key)

/** Artwork state of a cart line (cart drawer & checkout summary). A printed component without artwork gets an "Add
 * artwork" button that re-opens the line in the configurator, where artwork is uploaded like any other option.
 */
export function CartLineArtwork(props: {
  state: StorefrontState
  line: CartLine
  onAddArtwork?: (() => unknown) | undefined
}): JSX.Element {
  const t = (key: string, args?: Record<string, string>) => props.state.i18n.t(key, args)
  const attached = () => Object.keys(props.line.artworkIds).length
  return (
    <>
      <Show when={attached() > 0}>
        <Badge tone="Emerald">{t('cfg-artwork-attached-badge', { count: String(attached()) })}</Badge>
      </Show>
      <Show when={missingArtwork(props.line).length > 0}>
        <Switch fallback={<Badge tone="Amber">{t('cart-artwork-missing')}</Badge>}>
          <Match when={props.onAddArtwork}>
            <button
              class="mp-btn mp-btn-secondary mp-btn-sm mp-cart-add-artwork"
              onClick={() => run(() => props.onAddArtwork?.())}
            >
              <Icon name="Upload" size={14} />
              <span>{t('cart-add-artwork')}</span>
            </button>
          </Match>
          <Match when={attached() === 0}>
            <Badge tone="Neutral">{t('cfg-artwork-none-badge')}</Badge>
          </Match>
        </Switch>
      </Show>
    </>
  )
}
