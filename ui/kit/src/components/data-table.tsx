import { type Accessor, createMemo, For, type JSX, Show } from 'solid-js'
import type { Locale } from '../i18n/app-i18n.ts'
import { KitLabels } from '../i18n/kit-labels.ts'
import { structurallyEqual } from '../reactive/equality.ts'
import { type Ref, ref } from '../reactive/ref.ts'
import { run } from '../reactive/run.ts'
import { Palette } from '../theme/palette.ts'
import { rowBetween, rowSm, rowXs, smallText } from '../theme/styles.ts'
import { Icon } from './icons.tsx'
import { SplitRatio } from './split-ratio.ts'

/** A number, or any decimal with a `comparedTo` method. */
export type SortableNumber = number | { comparedTo(other: never): number }

export type Column<T> = {
  id: string
  header: string
  cell: (row: T) => JSX.Element
  /** Makes the column sortable by text (case-insensitive). */
  sortKey?: (row: T) => string
  /** Makes the column sortable by number; wins over `sortKey`. */
  numericSortKey?: (row: T) => SortableNumber
  alignRight?: boolean
}

export type FilterOption<T> = { id: string; label: string; predicate: (row: T) => boolean }
export type FilterGroup<T> = { id: string; label: string; options: readonly FilterOption<T>[] }
export type SortSpec = { columnId: string; ascending: boolean }

/** Creating a new item inside the detail pane. */
export type CreateConfig = {
  buttonLabel: JSX.Element
  title: JSX.Element
  renderForm: (close: () => void) => JSX.Element
}

export type DataTableState<K> = {
  search: string
  /** Selected option ids per filter group id. */
  activeFilters: Readonly<Record<string, readonly string[]>>
  filterSearch: Readonly<Record<string, string>>
  openDropdown?: string | undefined
  sort?: SortSpec | undefined
  page: number
  pageSize: number
  selectedKey?: K | undefined
  isCreating: boolean
}

export const makeTableState = <K,>(
  options: { defaultSort?: SortSpec; pageSize?: number } = {},
): Ref<DataTableState<K>> =>
  ref<DataTableState<K>>({
    search: '',
    activeFilters: {},
    filterSearch: {},
    sort: options.defaultSort,
    page: 0,
    pageSize: options.pageSize ?? 10,
    isCreating: false,
  })

export type DataTableProps<T, K> = {
  /** Stable, page-unique id (e.g. `orders.intake`) under which UI preferences such as the split ratio are kept. */
  tableId: string
  rows: readonly T[]
  rowKey: (row: T) => K
  columns: readonly Column<T>[]
  state: Ref<DataTableState<K>>
  searchPlaceholder: string
  /** `query` is trimmed and lower-cased, never empty. */
  matchesSearch: (row: T, query: string) => boolean
  title?: JSX.Element
  subtitle?: JSX.Element
  filterGroups?: readonly FilterGroup<T>[]
  /** Content of the detail pane, created once per selected key; `row()` follows reloads of the same row. */
  renderDetail?: ((row: Accessor<T>) => JSX.Element) | undefined
  detailTitle?: (row: T) => string
  onRowSelect?: ((row: T) => unknown) | undefined
  /** Adds a "Full View" button to the detail bar. */
  onOpenFullScreen?: ((row: T) => unknown) | undefined
  createConfig?: CreateConfig | undefined
  headerExtra?: JSX.Element
  emptyMessage?: string
  /** Filter groups with more options become a searchable multi-select instead of checkboxes. */
  multiSelectThreshold?: number
  locale?: Locale
}

const without = <V,>(record: Readonly<Record<string, V>>, key: string): Record<string, V> =>
  Object.fromEntries(Object.entries(record).filter(([k]) => k !== key))

const compareNumbers = (a: SortableNumber, b: SortableNumber): number =>
  typeof a === 'number' || typeof b === 'number' ? Number(a) - Number(b) : a.comparedTo(b as never)

const compareTexts = (a: string, b: string): number => (a < b ? -1 : a > b ? 1 : 0)

function sortRows<T>(rows: readonly T[], columns: readonly Column<T>[], sort: SortSpec | undefined): readonly T[] {
  const column = columns.find(c => c.id === sort?.columnId)
  if (!sort || !column) return rows
  const { numericSortKey, sortKey } = column
  if (!numericSortKey && !sortKey) return rows
  const sorted = numericSortKey
    ? rows.toSorted((a, b) => compareNumbers(numericSortKey(a), numericSortKey(b)))
    : rows
        .map(row => ({ row, key: sortKey!(row).toLowerCase() }))
        .sort((a, b) => compareTexts(a.key, b.key))
        .map(x => x.row)
  return sort.ascending ? sorted : sorted.toReversed()
}

/** Universal responsive master/detail table.
 *
 *   - Header toolbar above the surface: title & subtitle on the left (wrapping), search, extra controls and the create
 *     button on the right.
 *   - Filters: options OR within a group, AND across groups; checkbox toggles for few options, a searchable
 *     multi-select above `multiSelectThreshold`.
 *   - Desktop: full-width table, or a resizable split (`mp-dt-splitter`, drag handled by the browser glue, arrow keys
 *     here; the ratio is kept per `tableId` in `SplitRatio`) once a row is selected or an item is being created.
 *   - Mobile (<= 960px): the detail / create pane replaces the table, with a Back button.
 */
export function DataTable<T, K>(props: DataTableProps<T, K>): JSX.Element {
  const state = () => props.state()
  const patch = (f: (current: DataTableState<K>) => Partial<DataTableState<K>>) =>
    props.state.update(current => ({ ...current, ...f(current) }))
  const labels = () => KitLabels.of(props.locale ?? 'en')
  const filterGroups = () => props.filterGroups ?? []
  const filters = createMemo(() => state().activeFilters, undefined, { equals: structurallyEqual })
  const search = createMemo(() => state().search.trim().toLowerCase())
  const sort = createMemo(() => state().sort, undefined, { equals: structurallyEqual })

  const sorted = createMemo(() => {
    const query = search()
    let rows = query ? props.rows.filter(row => props.matchesSearch(row, query)) : props.rows
    for (const group of filterGroups()) {
      const active = group.options.filter(o => filters()[group.id]?.includes(o.id))
      if (active.length > 0) rows = rows.filter(row => active.some(o => o.predicate(row)))
    }
    return sortRows(rows, props.columns, sort())
  })

  const total = () => sorted().length
  const pageSize = createMemo(() => Math.max(1, state().pageSize))
  const totalPages = () => Math.max(1, Math.ceil(total() / pageSize()))
  const page = createMemo(() => Math.min(Math.max(0, state().page), totalPages() - 1))
  const pageRows = createMemo(() => sorted().slice(page() * pageSize(), (page() + 1) * pageSize()))

  const isCreating = createMemo(() => state().isCreating)
  const selectedKey = createMemo(() => (isCreating() ? undefined : state().selectedKey), undefined, {
    equals: structurallyEqual,
  })
  const selectedRow = createMemo(
    () => {
      const key = selectedKey()
      return key === undefined ? undefined : props.rows.find(row => structurallyEqual(props.rowKey(row), key))
    },
    undefined,
    { equals: structurallyEqual },
  )
  const showCreate = createMemo(() => isCreating() && props.createConfig !== undefined)
  const showDetail = createMemo(() => !showCreate() && selectedRow() !== undefined && props.renderDetail !== undefined)
  const showSidePane = () => showCreate() || showDetail()
  const closeSidePane = () => patch(() => ({ selectedKey: undefined, isCreating: false }))

  const toggleFilter = (groupId: string, optionId: string) =>
    patch(({ activeFilters }) => {
      const ids = activeFilters[groupId] ?? []
      const next = ids.includes(optionId) ? ids.filter(id => id !== optionId) : [...ids, optionId]
      return {
        activeFilters: next.length > 0 ? { ...activeFilters, [groupId]: next } : without(activeFilters, groupId),
        page: 0,
      }
    })

  const clickRow = (row: T) => {
    if (props.renderDetail) {
      const key = props.rowKey(row)
      const current = props.state.peek()
      const deselect = !current.isCreating && structurallyEqual(current.selectedKey, key)
      patch(() => (deselect ? { selectedKey: undefined } : { selectedKey: key, isCreating: false }))
      if (deselect) return
    }
    if (props.onRowSelect) run(() => props.onRowSelect?.(row))
  }

  const rowClass = (row: T) => {
    if (props.renderDetail && selectedKey() !== undefined && structurallyEqual(selectedKey(), props.rowKey(row)))
      return 'mp-dt-row mp-dt-row-selected'
    return props.renderDetail || props.onRowSelect ? 'mp-dt-row' : ''
  }

  const toolbar = () => (
    <div class="mp-dt-header-top">
      <div class="mp-dt-title-block">
        <Show when={props.title !== undefined}>
          <h2
            style={{
              margin: '0',
              'font-size': '20px',
              'font-weight': '800',
              color: Palette.ink,
              'line-height': '1.25',
            }}
          >
            {props.title}
          </h2>
          <Show when={props.subtitle !== undefined}>
            <span style={{ ...smallText, 'line-height': '1.4' }}>{props.subtitle}</span>
          </Show>
        </Show>
      </div>
      <div class="mp-dt-controls">
        <input
          type="search"
          class="mp-input"
          style={{
            width: '230px',
            'min-width': '160px',
            'max-width': '300px',
            padding: '7px 11px',
            'font-size': '13px',
          }}
          value={state().search}
          placeholder={props.searchPlaceholder}
          onInput={ev => {
            const search = ev.currentTarget.value
            patch(() => ({ search, page: 0 }))
          }}
        />
        {props.headerExtra}
        <Show when={props.createConfig}>
          <button
            class={showCreate() ? 'mp-btn mp-btn-secondary mp-btn-sm' : 'mp-btn mp-btn-primary mp-btn-sm'}
            style={{ 'white-space': 'nowrap' }}
            onClick={() =>
              patch(s => (s.isCreating ? { isCreating: false } : { isCreating: true, selectedKey: undefined }))
            }
          >
            {props.createConfig?.buttonLabel}
          </button>
        </Show>
      </div>
    </div>
  )

  const headerCell = (column: Column<T>) => {
    const sortable = column.sortKey !== undefined || column.numericSortKey !== undefined
    const indicator = () => {
      const active = sort()
      if (active?.columnId === column.id) return active.ascending ? ' ↑' : ' ↓'
      return ' ↕'
    }
    const cycleSort = () =>
      patch(({ sort }) => ({
        sort:
          sort?.columnId !== column.id
            ? { columnId: column.id, ascending: true }
            : sort.ascending
              ? { columnId: column.id, ascending: false }
              : undefined,
        page: 0,
      }))
    return (
      <th class="mp-dt-th" style={{ 'text-align': column.alignRight ? 'right' : 'left' }}>
        <Show when={sortable} fallback={<span>{column.header}</span>}>
          <button
            class="mp-dt-th-btn"
            style={{ 'justify-content': column.alignRight ? 'flex-end' : 'flex-start' }}
            onClick={cycleSort}
          >
            {`${column.header}${indicator()}`}
          </button>
        </Show>
      </th>
    )
  }

  const table = () => (
    <div class="mp-dt-table-scroll">
      <table class="mp-dt-table">
        <tbody>
          <tr>
            <For each={props.columns}>{headerCell}</For>
          </tr>
          <For
            each={pageRows()}
            fallback={
              <tr>
                <td
                  colSpan={Math.max(1, props.columns.length)}
                  class="mp-dt-td"
                  style={{ 'text-align': 'center', padding: '28px 16px', color: Palette.inkMuted }}
                >
                  {props.emptyMessage ?? 'No items found'}
                </td>
              </tr>
            }
          >
            {row => (
              <tr class={rowClass(row)} onClick={() => clickRow(row)}>
                <For each={props.columns}>
                  {column => (
                    <td class="mp-dt-td" style={{ 'text-align': column.alignRight ? 'right' : 'left' }}>
                      {column.cell(row)}
                    </td>
                  )}
                </For>
              </tr>
            )}
          </For>
        </tbody>
      </table>
    </div>
  )

  const filterBar = () => (
    <Show when={filterGroups().length > 0}>
      <div class="mp-dt-header-filters">
        <For each={filterGroups()}>
          {group => (
            <div class="mp-dt-filter-group">
              <span class="mp-dt-filter-label">{`${group.label}:`}</span>
              <Show
                when={group.options.length <= (props.multiSelectThreshold ?? 5)}
                fallback={
                  <MultiSelect
                    group={group}
                    selected={filters()[group.id] ?? []}
                    search={state().filterSearch[group.id] ?? ''}
                    open={state().openDropdown === group.id}
                    labels={labels()}
                    onToggle={id => toggleFilter(group.id, id)}
                    onSearch={text =>
                      patch(s => ({ filterSearch: { ...s.filterSearch, [group.id]: text }, openDropdown: group.id }))
                    }
                    onToggleOpen={() =>
                      patch(s => ({ openDropdown: s.openDropdown === group.id ? undefined : group.id }))
                    }
                    onClear={() => patch(s => ({ activeFilters: without(s.activeFilters, group.id), page: 0 }))}
                    onDone={() =>
                      patch(s => ({ openDropdown: undefined, filterSearch: without(s.filterSearch, group.id) }))
                    }
                  />
                }
              >
                <For each={group.options}>
                  {option => {
                    const checked = () => filters()[group.id]?.includes(option.id) ?? false
                    return (
                      <button
                        class={checked() ? 'mp-dt-check mp-dt-check-active' : 'mp-dt-check'}
                        onClick={() => toggleFilter(group.id, option.id)}
                      >
                        <CheckBox checked={checked()} />
                        <span>{option.label}</span>
                      </button>
                    )
                  }}
                </For>
              </Show>
            </div>
          )}
        </For>
        <Show when={Object.values(filters()).some(ids => ids.length > 0)}>
          <button
            class="mp-btn mp-btn-ghost mp-btn-sm"
            style={{ padding: '3px 8px', 'font-size': '12px', color: Palette.brand }}
            onClick={() => patch(() => ({ activeFilters: {}, filterSearch: {}, openDropdown: undefined, page: 0 }))}
          >
            {labels().clearFilters}
          </button>
        </Show>
      </div>
    </Show>
  )

  const pager = () => (
    <Show when={total() > 0}>
      <div class="mp-dt-pager">
        <span style={smallText}>
          {labels().showing(page() * pageSize() + 1, page() * pageSize() + pageRows().length, total())}
        </span>
        <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '8px', 'flex-wrap': 'wrap' }}>
          <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '4px' }}>
            <span style={smallText}>{labels().perPage}</span>
            <For each={[10, 25, 50]}>
              {size => (
                <button
                  class={pageSize() === size ? 'mp-btn mp-btn-primary mp-btn-sm' : 'mp-btn mp-btn-ghost mp-btn-sm'}
                  style={{ padding: '3px 8px', 'font-size': '12px' }}
                  onClick={() => patch(() => ({ pageSize: size, page: 0 }))}
                >
                  {size}
                </button>
              )}
            </For>
          </div>
          <Show when={totalPages() > 1}>
            <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '6px' }}>
              <button
                class="mp-btn mp-btn-secondary mp-btn-sm"
                disabled={page() <= 0}
                onClick={() => patch(() => ({ page: page() - 1 }))}
              >
                {labels().prev}
              </button>
              <span style={{ ...smallText, 'font-weight': '700' }}>{`${page() + 1} / ${totalPages()}`}</span>
              <button
                class="mp-btn mp-btn-secondary mp-btn-sm"
                disabled={page() >= totalPages() - 1}
                onClick={() => patch(() => ({ page: page() + 1 }))}
              >
                {labels().next}
              </button>
            </div>
          </Show>
        </div>
      </div>
    </Show>
  )

  const splitter = () => (
    <div
      class="mp-dt-splitter"
      role="separator"
      tabindex={0}
      aria-orientation="vertical"
      aria-valuemin={SplitRatio.MinPct}
      aria-valuemax={SplitRatio.MaxPct}
      aria-valuenow={SplitRatio.current(props.tableId)}
      aria-label={labels().resizePanes}
      data-mp-dt-splitter={props.tableId}
      onKeyDown={ev => {
        if (ev.key === 'ArrowLeft') SplitRatio.adjust(props.tableId, -SplitRatio.StepPct)
        else if (ev.key === 'ArrowRight') SplitRatio.adjust(props.tableId, SplitRatio.StepPct)
        else if (ev.key === 'Home' || ev.key === 'Enter') SplitRatio.reset(props.tableId)
      }}
    >
      <div class="mp-dt-splitter-grip" />
    </div>
  )

  const backButton = () => (
    <button class="mp-btn mp-btn-secondary mp-btn-sm mp-dt-mobile-back" onClick={closeSidePane}>
      <Icon name="ArrowLeft" size={15} />
      <span>{labels().back}</span>
    </button>
  )
  const closeButton = () => (
    <button class="mp-icon-btn mp-icon-btn-sm" aria-label={labels().close} onClick={closeSidePane}>
      <Icon name="Close" size={16} />
    </button>
  )

  const createPane = () => (
    <div class="mp-dt-detail-pane" data-mp-dt-detail="true">
      <div class="mp-dt-detail-header">
        <div style={rowSm}>
          {backButton()}
          <h3 style={{ margin: '0', 'font-size': '15px', 'font-weight': '800', color: Palette.ink }}>
            {props.createConfig?.title}
          </h3>
        </div>
        {closeButton()}
      </div>
      <div class="mp-dt-detail-body">{props.createConfig?.renderForm(closeSidePane)}</div>
    </div>
  )

  /** `key` fixes the row this pane shows; a reload may replace the row's object, or remove it just before the pane
   * itself goes away.
   */
  const detailPane = (key: K) => {
    const row = createMemo<T>(shown => {
      const selected = selectedRow()
      return selected !== undefined && structurallyEqual(props.rowKey(selected), key) ? selected : shown
    }, selectedRow() as T)
    return (
      <div class="mp-dt-detail-pane" data-mp-dt-detail="true">
        <div class="mp-dt-detail-header">
          <div style={{ ...rowSm, 'min-width': '0' }}>
            {backButton()}
            <span style={{ 'font-size': '12px', 'font-weight': '700', color: Palette.inkMuted }}>
              {props.detailTitle?.(row()) ?? labels().detail}
            </span>
          </div>
          <div style={{ ...rowXs, 'flex-shrink': '0' }}>
            <Show when={props.onOpenFullScreen}>
              <button
                class="mp-btn mp-btn-ghost mp-btn-sm"
                style={{ padding: '4px 9px', 'font-size': '12px', 'white-space': 'nowrap' }}
                onClick={() => run(() => props.onOpenFullScreen?.(row()))}
              >
                {labels().fullView}
              </button>
            </Show>
            {closeButton()}
          </div>
        </div>
        <div class="mp-dt-detail-body">{props.renderDetail?.(row)}</div>
      </div>
    )
  }

  return (
    <div class="mp-dt-root">
      {toolbar()}
      <div class="mp-dt-split" data-mp-dt-split-root="true">
        <div
          class={showSidePane() ? 'mp-dt-list-pane mp-dt-list-pane-split' : 'mp-dt-list-pane'}
          data-mp-dt-master="true"
          style={showSidePane() ? { 'flex-basis': `${SplitRatio.current(props.tableId)}%` } : {}}
        >
          {filterBar()}
          {table()}
          {pager()}
        </div>
        <Show when={showSidePane()}>{splitter()}</Show>
        <Show when={showCreate()}>{createPane()}</Show>
        {/* Keyed: another row gets a fresh pane, the same row keeps its own (and the focus in it) across reloads. */}
        <Show when={showDetail() ? { key: selectedKey() as K } : undefined} keyed>
          {selected => detailPane(selected.key)}
        </Show>
      </div>
    </div>
  )
}

function CheckBox(props: { checked: boolean }): JSX.Element {
  return (
    <span class={props.checked ? 'mp-dt-check-box mp-dt-check-box-checked' : 'mp-dt-check-box'}>
      {props.checked ? '✓' : ''}
    </span>
  )
}

const bareButton: JSX.CSSProperties = {
  'background-color': 'transparent',
  border: '0 none transparent',
  cursor: 'pointer',
  'font-size': '11px',
}

/** Searchable multi-select of a filter group: tags of the selected options, a text field and a checklist dropdown. */
function MultiSelect<T>(props: {
  group: FilterGroup<T>
  selected: readonly string[]
  search: string
  open: boolean
  labels: KitLabels
  onToggle: (optionId: string) => void
  onSearch: (text: string) => void
  onToggleOpen: () => void
  onClear: () => void
  onDone: () => void
}): JSX.Element {
  const isSelected = (o: FilterOption<T>) => props.selected.includes(o.id)
  const selectedOptions = () => props.group.options.filter(isSelected)
  const matching = () => {
    const query = props.search.trim().toLowerCase()
    return query ? props.group.options.filter(o => o.label.toLowerCase().includes(query)) : props.group.options
  }
  return (
    <div class="mp-dt-ms-wrap">
      <div class="mp-dt-ms-box">
        <For each={selectedOptions()}>
          {option => (
            <span class="mp-dt-ms-tag">
              <span>{option.label}</span>
              <button
                style={{ ...bareButton, color: Palette.brandDark, padding: '0 2px', 'font-weight': '800' }}
                onClick={() => props.onToggle(option.id)}
              >
                ×
              </button>
            </span>
          )}
        </For>
        <input
          class="mp-dt-ms-input"
          value={props.search}
          placeholder={
            selectedOptions().length === 0 ? props.labels.filterGroup(props.group.label) : props.labels.filterAdd
          }
          onInput={ev => props.onSearch(ev.currentTarget.value)}
        />
        <button
          style={{ ...bareButton, color: Palette.inkMuted, padding: '2px 4px', 'font-weight': '700' }}
          onClick={() => props.onToggleOpen()}
        >
          {props.open ? '▴' : '▾'}
        </button>
      </div>
      <Show when={props.open}>
        <div class="mp-dt-ms-menu">
          <For
            each={matching()}
            fallback={<span style={{ ...smallText, padding: '6px 8px' }}>{props.labels.noOptions}</span>}
          >
            {option => (
              <button class="mp-dt-ms-option" onClick={() => props.onToggle(option.id)}>
                <CheckBox checked={isSelected(option)} />
                <span>{option.label}</span>
              </button>
            )}
          </For>
          <div style={{ ...rowBetween, padding: '6px 4px 2px 4px', 'border-top': `1px solid ${Palette.edge}` }}>
            <Show when={props.selected.length > 0} fallback={<span />}>
              <button
                class="mp-btn mp-btn-ghost mp-btn-sm"
                style={{ padding: '2px 8px', 'font-size': '11px' }}
                onClick={() => props.onClear()}
              >
                {props.labels.clear}
              </button>
            </Show>
            <button
              class="mp-btn mp-btn-primary mp-btn-sm"
              style={{ padding: '2px 10px', 'font-size': '11px' }}
              onClick={() => props.onDone()}
            >
              {props.labels.done}
            </button>
          </div>
        </div>
      </Show>
    </div>
  )
}
