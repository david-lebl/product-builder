import { For, type JSX, Show } from 'solid-js'
import { ref } from '../reactive/ref.ts'
import { type Action, run } from '../reactive/run.ts'
import { Icon } from './icons.tsx'

export type ItemTone = 'Default' | 'Primary' | 'Amber' | 'Danger'

export type ActionMenuItem = {
  label: JSX.Element
  onClick: Action
  tone?: ItemTone
  dividerBefore?: boolean
}

/** Tracks which menu (by key) of a page is open. */
export class ActionMenuHandle {
  readonly openKey = ref<string | undefined>(undefined)

  toggle(key: string): void {
    this.openKey.update(open => (open === key ? undefined : key))
  }

  close(): void {
    this.openKey.set(undefined)
  }
}

const toneClass: Record<ItemTone, string> = {
  Default: 'mp-action-menu-item',
  Primary: 'mp-action-menu-item mp-action-menu-item-primary',
  Amber: 'mp-action-menu-item mp-action-menu-item-amber',
  Danger: 'mp-action-menu-item mp-action-menu-item-danger',
}

/** Compact dropdown menu ("Actions ▾") collapsing secondary and destructive actions into one control. Renders nothing
 * without items.
 */
export function ActionMenu(props: {
  handle: ActionMenuHandle
  key: string
  label: JSX.Element
  items: readonly ActionMenuItem[]
  buttonClass?: string
}): JSX.Element {
  const isOpen = () => props.handle.openKey() === props.key
  return (
    <Show when={props.items.length > 0}>
      <div class="mp-action-menu-wrap">
        <Show when={isOpen()}>
          <div class="mp-action-menu-backdrop" onClick={() => props.handle.close()} />
        </Show>
        <button
          class={props.buttonClass ?? 'mp-btn mp-btn-secondary mp-btn-sm'}
          style={{ 'white-space': 'nowrap' }}
          onClick={() => props.handle.toggle(props.key)}
        >
          {props.label}
          <span style={{ 'flex-direction': 'row', transition: 'all 140ms ease-out', opacity: '0.75' }}>
            <Icon name="ChevronDown" size={14} />
          </span>
        </button>
        <Show when={isOpen()}>
          <div class="mp-action-menu-panel">
            <For each={props.items}>
              {item => (
                <>
                  <Show when={item.dividerBefore}>
                    <div class="mp-action-menu-divider" />
                  </Show>
                  <button
                    class={toneClass[item.tone ?? 'Default']}
                    onClick={() => {
                      props.handle.close()
                      run(item.onClick)
                    }}
                  >
                    {item.label}
                  </button>
                </>
              )}
            </For>
          </div>
        </Show>
      </div>
    </Show>
  )
}
