import type { Language } from '@mpb/shared'
import { type AppI18n, Palette, smallText } from '@mpb/ui-kit'
import { createMemo, For, type JSX } from 'solid-js'

/** Copy written next to its use: `tr('Order', 'Objednávka')` in the current language (tracked). */
export type Tr = (en: string, cs: string) => string
export const inlineCopy =
  (i18n: AppI18n<Language>): Tr =>
  (en, cs) =>
    i18n.language() === 'Cs' ? cs : en

/** `<For>` over records that a refresh replaces with new objects: a row is kept as long as its key (`by`), so inputs,
 * menus and uploads inside it survive, and `row()` follows the reloaded record.
 */
export function ForKeyed<T>(props: {
  each: readonly T[]
  by: (row: T) => string
  children: (row: () => T, index: () => number) => JSX.Element
}): JSX.Element {
  const rows = createMemo(() => new Map(props.each.map(row => [props.by(row), row])))
  return (
    <For each={[...rows().keys()]}>
      {(key, index) => {
        // A removed row is asked once more before it is disposed: it keeps its last value.
        const row = createMemo<T>(previous => rows().get(key) ?? previous, rows().get(key)!)
        return props.children(row, index)
      }}
    </For>
  )
}

/** A small caption above a value. */
export function InfoRow(props: { label: string; value: string }): JSX.Element {
  return (
    <div style={{ 'flex-direction': 'column', gap: '2px' }}>
      <span style={{ ...smallText, 'font-weight': '700' }}>{props.label}</span>
      <span style={{ 'font-size': '13px', color: Palette.ink }}>{props.value}</span>
    </div>
  )
}
