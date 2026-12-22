import type { ProductCatalog } from '@mpb/catalog-core'
import { type Language, LocalizedString } from '@mpb/shared'
import {
  Badge,
  type Column,
  type DataTableState,
  type FilterGroup,
  Palette,
  type Ref,
  run,
  smallText,
} from '@mpb/ui-kit'
import { type JSX, Show } from 'solid-js'
import type { BackofficeState } from '../../state/index.ts'
import type { Texts } from '../manager-parts.tsx'

/** Columns, filters and controls shared by the six catalog tables. */

export type CatalogTableProps<K> = {
  state: BackofficeState
  catalog: ProductCatalog
  /** Search, sorting and selection; owned by the manager, so they survive switching tabs. */
  table: Ref<DataTableState<K>>
}

type Switchable = { enabled: boolean }

export function AvailabilityBadge(props: { enabled: boolean; texts: Texts }): JSX.Element {
  return (
    <Badge tone={props.enabled ? 'Emerald' : 'Rose'}>
      {props.enabled ? props.texts.pick('Enabled', 'Aktivní') : props.texts.pick('Disabled', 'Neaktivní')}
    </Badge>
  )
}

export const availabilityColumn = <T extends Switchable>(texts: Texts): Column<T> => ({
  id: 'status',
  header: texts.pick('Status', 'Stav'),
  sortKey: item => (item.enabled ? '0-enabled' : '1-disabled'),
  cell: item => <AvailabilityBadge enabled={item.enabled} texts={texts} />,
})

export const availabilityFilter = <T extends Switchable>(texts: Texts): FilterGroup<T> => ({
  id: 'availability',
  label: texts.pick('Availability', 'Dostupnost'),
  options: [
    { id: 'enabled', label: texts.pick('Enabled', 'Aktivní'), predicate: item => item.enabled },
    { id: 'disabled', label: texts.pick('Disabled', 'Neaktivní'), predicate: item => !item.enabled },
  ],
})

/** Enable / Disable button for managers. */
export function AvailabilityToggle(props: {
  state: BackofficeState
  enabled: boolean
  onToggle: () => Promise<void>
}): JSX.Element {
  return (
    <Show when={props.state.canManage()}>
      <button
        class={props.enabled ? 'mp-btn mp-btn-danger mp-btn-sm' : 'mp-btn mp-btn-primary mp-btn-sm'}
        onClick={() => run(props.onToggle)}
      >
        {props.state.i18n.t(props.enabled ? 'adm-cat-disable' : 'adm-cat-enable')}
      </button>
    </Show>
  )
}

/** Two-line cell: a name over its technical id. */
export function NameAndId(props: { name: string; id: string }): JSX.Element {
  return (
    <div style={{ 'flex-direction': 'column', gap: '2px' }}>
      <span style={{ 'font-weight': '700', color: Palette.ink }}>{props.name}</span>
      <span style={smallText}>{props.id}</span>
    </div>
  )
}

/** Both translations of a name, shown whatever the UI language is. */
export function Translations(props: { text: LocalizedString }): JSX.Element {
  return (
    <span style={smallText}>
      {`EN: ${LocalizedString.text(props.text, 'En')} · CS: ${LocalizedString.text(props.text, 'Cs')}`}
    </span>
  )
}

export const byName =
  (lang: Language) =>
  (item: { name: LocalizedString }): string =>
    LocalizedString.text(item.name, lang)

/** Whether any of `texts` (or a translation of it) contains `query`, ignoring case. */
export const anyContains = (query: string, ...texts: readonly (string | LocalizedString)[]): boolean =>
  texts.some(text =>
    typeof text === 'string'
      ? text.toLowerCase().includes(query)
      : anyContains(query, LocalizedString.text(text, 'En'), LocalizedString.text(text, 'Cs')),
  )
