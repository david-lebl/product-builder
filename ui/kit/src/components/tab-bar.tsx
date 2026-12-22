import { For, type JSX, Show } from 'solid-js'
import { run } from '../reactive/run.ts'
import { Palette } from '../theme/palette.ts'

export type TabItem<T> = { value: T; label: string; count?: number | undefined }

/** Tab bar with a full-width bottom divider scoping all content below. `compact` is the smaller variant for secondary
 * tabs inside master/detail panes.
 */
export function TabBar<T>(props: {
  items: readonly TabItem<T>[]
  active: T
  onSelect: (value: T) => unknown
  compact?: boolean
}): JSX.Element {
  return (
    <div class={props.compact ? 'mp-tabs mp-tabs-sm' : 'mp-tabs'}>
      <For each={props.items}>
        {item => {
          const active = () => item.value === props.active
          return (
            <button
              class={`mp-tab${props.compact ? ' mp-tab-sm' : ''}${active() ? ' mp-tab-active' : ''}`}
              onClick={() => run(() => props.onSelect(item.value))}
            >
              <span>{item.label}</span>
              <Show when={item.count !== undefined}>
                <span
                  style={{
                    padding: '1px 6px',
                    'border-radius': '999px',
                    'font-size': '11px',
                    'font-weight': '700',
                    'background-color': active() ? Palette.brandSoft : Palette.surfaceAlt,
                    color: active() ? Palette.brand : Palette.inkMuted,
                  }}
                >
                  {item.count}
                </span>
              </Show>
            </button>
          )
        }}
      </For>
    </div>
  )
}
