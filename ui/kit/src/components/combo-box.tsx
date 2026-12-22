import { createMemo, For, type JSX, onMount, Show } from 'solid-js'
import { ref } from '../reactive/ref.ts'
import { run } from '../reactive/run.ts'
import { Palette } from '../theme/palette.ts'
import { Icon } from './icons.tsx'

export type ComboBoxItem<K> = {
  key: K
  label: string
  /** Consecutive items with the same group are shown under one heading. */
  group?: string | undefined
  // Functions, because an item can be on screen twice (trigger and list) and most are never rendered at all.
  leading?: (() => JSX.Element) | undefined
  meta?: (() => JSX.Element) | undefined
  trailing?: (() => JSX.Element) | undefined
}

export type ComboBoxLabels = {
  searchPlaceholder: string
  emptyTrigger: string
  noResults: string
  clearSearch: string
  keyboardHint: string
  resultCount: (shown: number, total: number) => string
}

/** Open / query / active-index state of one combo box (lives in the owning state class). */
export class ComboBoxHandle {
  readonly open = ref(false)
  readonly query = ref('')
  readonly active = ref(0)

  openAt(index: number): void {
    this.query.set('')
    this.active.set(Math.max(0, index))
    this.open.set(true)
  }

  close(): void {
    this.open.set(false)
    this.query.set('')
  }

  /** Changes the query and moves back to the first result. */
  search(query: string): void {
    this.query.set(query)
    this.active.set(0)
  }
}

const diacritics = new Map(
  'aáàâäãåā cčćç dď eéèêëěē iíìîïī lľĺł nňńñ oóòôöõő rřŕ sšś tť uúùûüůűū yýÿ zžźż 2² 3³'
    .split(' ')
    .flatMap(group => [...group.slice(1)].map(c => [c, group.charAt(0)] as const)),
)

/** Lower-cases and strips diacritics char for char, so indices into the folded string map back 1:1. */
export function foldText(s: string): string {
  let out = ''
  for (let i = 0; i < s.length; i++) {
    const lower = s.charAt(i).toLowerCase()
    out += diacritics.get(lower) ?? (lower.length === 1 ? lower : s.charAt(i))
  }
  return out
}

/** Splits `text` into runs, marking every (diacritic/case-insensitive) occurrence of any term as a `hit`. */
export function highlightSegments(text: string, terms: readonly string[]): { text: string; hit: boolean }[] {
  const folded = foldText(text)
  const marks = new Array<boolean>(text.length).fill(false)
  for (const needle of new Set(terms.map(foldText).filter(Boolean)))
    for (let at = folded.indexOf(needle); at >= 0; at = folded.indexOf(needle, at + 1))
      marks.fill(true, at, at + needle.length)
  const runs: { text: string; hit: boolean }[] = []
  let start = 0
  for (let i = 1; i <= text.length; i++)
    if (i === text.length || marks[i] !== marks[start]) {
      runs.push({ text: text.slice(start, i), hit: marks[start]! })
      start = i
    }
  return runs
}

export function Highlight(props: { text: string; terms: readonly string[] }): JSX.Element {
  return (
    <For each={highlightSegments(props.text, props.terms)}>
      {segment => <span class={segment.hit ? 'mp-combo-mark' : undefined}>{segment.text}</span>}
    </For>
  )
}

function ItemBody<K>(props: { item: ComboBoxItem<K>; terms: readonly string[] }): JSX.Element {
  return (
    <>
      <Show when={props.item.leading}>{leading => <div class="mp-combo-leading">{leading()()}</div>}</Show>
      <div class="mp-combo-text">
        <div class="mp-combo-label">
          <Highlight text={props.item.label} terms={props.terms} />
        </div>
        <Show when={props.item.meta}>{meta => <div class="mp-combo-meta">{meta()()}</div>}</Show>
      </div>
      <Show when={props.item.trailing}>{trailing => <div class="mp-combo-trailing">{trailing()()}</div>}</Show>
    </>
  )
}

const words = (query: string) => query.trim().split(/\s+/).filter(Boolean)

type Entry<K> = { item: ComboBoxItem<K>; index: number }

export type ComboBoxProps<K> = {
  handle: ComboBoxHandle
  selected?: ComboBoxItem<K> | undefined
  /** The filtered, display-ordered items for a query (empty query → all items), so domain-specific matching stays
   * outside the component.
   */
  search: (query: string) => readonly ComboBoxItem<K>[]
  /** Number of items available without a query (for the "x of y" counter). */
  totalCount: number
  onSelect: (key: K) => unknown
  labels: ComboBoxLabels
  /** Text fragments of a query to highlight in labels (default: its words). */
  highlightTerms?: (query: string) => readonly string[]
  ariaLabel?: string
  /** Page-unique suffix of the listbox element id. */
  idKey?: string
}

/** Rich, searchable single-select combo box.
 *
 * Closed, it shows the selected item as a rich trigger (leading visual, label, meta line, trailing badge). Open, it
 * shows a search input plus a grouped listbox with match highlighting, keyboard navigation (↑ / ↓ / PgUp / PgDn /
 * Enter / Esc / Tab) and a result counter.
 */
export function ComboBox<K>(props: ComboBoxProps<K>): JSX.Element {
  return (
    <div class="mp-combo">
      <Show when={props.handle.open()} fallback={<Trigger {...props} />}>
        <div class="mp-action-menu-backdrop" onClick={() => props.handle.close()} />
        <OpenPanel {...props} />
      </Show>
    </div>
  )
}

function Trigger<K>(props: ComboBoxProps<K>): JSX.Element {
  const open = () => props.handle.openAt(props.search('').findIndex(it => it.key === props.selected?.key))
  return (
    <button
      class="mp-combo-trigger"
      aria-haspopup="listbox"
      aria-expanded="false"
      aria-label={props.ariaLabel ?? ''}
      onKeyDown={ev => {
        if (ev.key === 'ArrowDown' || ev.key === 'Enter') open()
      }}
      onClick={open}
    >
      <Show
        when={props.selected}
        fallback={
          <div class="mp-combo-text">
            <span style={{ color: Palette.inkMuted }}>{props.labels.emptyTrigger}</span>
          </div>
        }
      >
        {item => <ItemBody item={item()} terms={[]} />}
      </Show>
      <span class="mp-combo-chevron">
        <Icon name="ChevronDown" size={16} />
      </span>
    </button>
  )
}

function OpenPanel<K>(props: ComboBoxProps<K>): JSX.Element {
  let input!: HTMLInputElement
  onMount(() => input.focus())

  const listboxId = () => `mp-combo-list-${props.idKey ?? 'combo'}`
  const query = () => props.handle.query()
  const results = createMemo(() => props.search(query()))
  const terms = createMemo(() => (props.highlightTerms ?? words)(query()))
  const groups = createMemo(() => {
    const out: { label: string | undefined; entries: Entry<K>[] }[] = []
    results().forEach((item, index) => {
      const last = out.at(-1)
      if (last && last.label === item.group) last.entries.push({ item, index })
      else out.push({ label: item.group, entries: [{ item, index }] })
    })
    return out
  })

  const choose = (key: K) => {
    props.handle.close()
    run(() => props.onSelect(key))
  }
  const move = (delta: number) => {
    const n = results().length
    if (n > 0) props.handle.active.update(at => (((at + delta) % n) + n) % n)
  }
  const onKey = (ev: KeyboardEvent) => {
    switch (ev.key) {
      case 'ArrowDown':
        return move(1)
      case 'ArrowUp':
        return move(-1)
      case 'PageDown':
        return move(5)
      case 'PageUp':
        return move(-5)
      case 'Enter': {
        ev.preventDefault()
        const active = results()[props.handle.active.peek()]
        if (active) choose(active.key)
        return
      }
      case 'Escape':
      case 'Tab':
        return props.handle.close()
    }
  }

  const option = (entry: Entry<K>) => {
    const selected = () => props.selected?.key === entry.item.key
    const classes = () =>
      [
        'mp-combo-option',
        entry.index === props.handle.active() && 'mp-combo-option-active',
        selected() && 'mp-combo-option-selected',
      ]
        .filter(Boolean)
        .join(' ')
    return (
      <button
        class={classes()}
        role="option"
        aria-selected={selected()}
        tabindex={-1}
        onClick={() => choose(entry.item.key)}
      >
        <ItemBody item={entry.item} terms={terms()} />
        <span class="mp-combo-check">
          <Show when={selected()}>
            <Icon name="Check" size={16} />
          </Show>
        </span>
      </button>
    )
  }

  return (
    <div class="mp-combo-open">
      <div class="mp-combo-search">
        <span style={{ 'flex-direction': 'row', color: Palette.inkMuted, 'flex-shrink': '0' }}>
          <Icon name="Search" size={16} />
        </span>
        <input
          ref={input}
          class="mp-combo-input"
          role="combobox"
          aria-expanded="true"
          aria-controls={listboxId()}
          aria-autocomplete="list"
          aria-label={props.ariaLabel ?? ''}
          value={query()}
          placeholder={props.labels.searchPlaceholder}
          onInput={ev => props.handle.search(ev.currentTarget.value)}
          onKeyDown={onKey}
        />
        <button class="mp-icon-btn mp-icon-btn-sm" aria-label="Close" onClick={() => props.handle.close()}>
          <Icon name="Close" size={14} />
        </button>
      </div>
      <div class="mp-combo-panel">
        <Show
          when={results().length > 0}
          fallback={
            <div class="mp-combo-empty">
              <span>{props.labels.noResults}</span>
              <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => props.handle.search('')}>
                {props.labels.clearSearch}
              </button>
            </div>
          }
        >
          <div class="mp-combo-scroll" id={listboxId()} role="listbox">
            <For each={groups()}>
              {group => (
                <div role="group" aria-label={group.label ?? ''}>
                  <Show when={group.label !== undefined}>
                    <div class="mp-combo-group">{group.label}</div>
                  </Show>
                  <For each={group.entries}>{option}</For>
                </div>
              )}
            </For>
          </div>
        </Show>
        <div class="mp-combo-footer">
          <span>{props.labels.resultCount(results().length, props.totalCount)}</span>
          <span class="mp-hide-sm">{props.labels.keyboardHint}</span>
        </div>
      </div>
    </div>
  )
}
