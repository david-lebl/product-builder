import { SplitRatio } from '@mpb/ui-kit'
import { LocalStore } from './local-storage.ts'

export const SplitRatioStoragePrefix = 'mpbuilder.dataTable.splitPct.'

type Split = { root: HTMLElement; master: HTMLElement; key: string }

/** The split root, master pane and `tableId` of the splitter under `target`. */
function splitOf(target: EventTarget | null): Split | undefined {
  const splitter = target instanceof Element ? target.closest('[data-mp-dt-splitter]') : null
  const root = splitter?.closest<HTMLElement>('[data-mp-dt-split-root]')
  const master = root?.querySelector<HTMLElement>('[data-mp-dt-master]')
  return splitter && root && master
    ? { root, master, key: splitter.getAttribute('data-mp-dt-splitter') ?? '' }
    : undefined
}

/** Drag / double-click handling for every `DataTable` `[data-mp-dt-splitter]` divider inside a `[data-mp-dt-split-root]`
 * container. While dragging, the master pane's `flex-basis` is moved directly in the DOM; on release the ratio is
 * committed to [[SplitRatio]] under the table's `tableId` and persisted as `<SplitRatioStoragePrefix><tableId>`, so each
 * table reopens with the split the user last chose for it.
 */
export function installMasterDetailSplitter(): void {
  const style = document.createElement('style')
  style.textContent = '[data-mp-dt-splitter]{cursor:col-resize;user-select:none;touch-action:none;}'
  document.head.appendChild(style)

  const saved = Object.entries(LocalStore.withPrefix(SplitRatioStoragePrefix)).filter(([, pct]) => /^\d+$/.test(pct))
  if (saved.length > 0) SplitRatio.restore(Object.fromEntries(saved.map(([key, pct]) => [key, Number(pct)])))
  SplitRatio.persistWith((key, pct) => LocalStore.set(SplitRatioStoragePrefix + key, String(pct)))

  let dragging: (Split & { pct?: number }) | undefined

  document.addEventListener('pointerdown', ev => {
    const split = splitOf(ev.target)
    if (!split) return
    ev.preventDefault()
    dragging = split
    document.body.style.cursor = 'col-resize'
    document.body.style.userSelect = 'none'
  })
  window.addEventListener('pointermove', ev => {
    if (!dragging) return
    const rect = dragging.root.getBoundingClientRect()
    if (rect.width <= 0) return
    dragging.pct = SplitRatio.clamp(((ev.clientX - rect.left) / rect.width) * 100)
    dragging.master.style.setProperty('flex-basis', `${dragging.pct.toFixed(2)}%`)
  })
  const release = () => {
    if (!dragging) return
    const { key, pct } = dragging
    dragging = undefined
    document.body.style.cursor = ''
    document.body.style.userSelect = ''
    if (pct !== undefined) SplitRatio.set(key, Math.round(pct))
  }
  window.addEventListener('pointerup', release)
  window.addEventListener('pointercancel', release)
  document.addEventListener('dblclick', ev => {
    const split = splitOf(ev.target)
    if (split) SplitRatio.reset(split.key)
  })
}
