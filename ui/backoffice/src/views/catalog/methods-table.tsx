import { type PrintingMethod, PrintingProcessType } from '@mpb/catalog-core'
import type { PrintingMethodId } from '@mpb/shared'
import { Badge, type Column, DataTable, type FilterGroup, smallText, stackMd } from '@mpb/ui-kit'
import { Languages } from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import { DetailHead, type Texts, textsOf } from '../manager-parts.tsx'
import {
  AvailabilityBadge,
  AvailabilityToggle,
  anyContains,
  availabilityColumn,
  availabilityFilter,
  byName,
  type CatalogTableProps,
  NameAndId,
  Translations,
} from './catalog-parts.tsx'

const duplex = (m: PrintingMethod) => (m.supportsDoubleSided ? 'Duplex' : 'Simplex')

const columns = (t: Texts): Column<PrintingMethod>[] => [
  {
    id: 'name',
    header: t.pick('Print Method', 'Tisková metoda'),
    sortKey: byName(t.lang()),
    cell: m => <NameAndId name={byName(t.lang())(m)} id={m.id} />,
  },
  availabilityColumn(t),
  {
    id: 'process',
    header: t.pick('Process Type', 'Technologie'),
    sortKey: m => m.processType,
    cell: m => <Badge tone="Brand">{m.processType}</Badge>,
  },
  {
    id: 'duplex',
    header: t.pick('Duplex', 'Oboustranný tisk'),
    sortKey: duplex,
    cell: m => <Badge tone={m.supportsDoubleSided ? 'Emerald' : 'Amber'}>{duplex(m)}</Badge>,
  },
  {
    id: 'colors',
    header: t.pick('Max Colors / Side', 'Max barev / stranu'),
    numericSortKey: m => m.maxColorsPerSide ?? 0,
    alignRight: true,
    cell: m => <span style={smallText}>{m.maxColorsPerSide ?? '∞'}</span>,
  },
]

const filters = (t: Texts): FilterGroup<PrintingMethod>[] => [
  availabilityFilter(t),
  {
    id: 'process',
    label: t.pick('Process', 'Technologie'),
    options: PrintingProcessType.options.map(p => ({ id: p, label: p, predicate: m => m.processType === p })),
  },
  {
    id: 'duplex',
    label: t.pick('Siding', 'Strany'),
    options: [
      { id: 'duplex', label: 'Duplex', predicate: m => m.supportsDoubleSided },
      { id: 'simplex', label: 'Simplex', predicate: m => !m.supportsDoubleSided },
    ],
  },
]

export function MethodsTable(props: CatalogTableProps<PrintingMethodId>): JSX.Element {
  const t = textsOf(props.state.i18n)
  const name = (m: PrintingMethod) => byName(t.lang())(m)
  return (
    <DataTable
      tableId="catalog.printingMethods"
      title={<span>{t.pick('Print Methods', 'Tiskové metody')}</span>}
      rows={Object.values(props.catalog.printingMethods)}
      rowKey={m => m.id}
      columns={columns(t)}
      state={props.table}
      searchPlaceholder={t.pick('Search print method or process...', 'Hledat tiskovou metodu nebo technologii...')}
      matchesSearch={(m, q) => anyContains(q, m.id, m.name, m.processType)}
      filterGroups={filters(t)}
      detailTitle={name}
      renderDetail={method => (
        <div style={stackMd}>
          <DetailHead
            title={name(method())}
            action={
              <AvailabilityToggle
                state={props.state}
                enabled={method().enabled}
                onToggle={() => props.state.upsertPrintingMethod({ ...method(), enabled: !method().enabled })}
              />
            }
            tags={
              <>
                <AvailabilityBadge enabled={method().enabled} texts={t} />
                <Badge>{method().id}</Badge>
                <Badge tone="Brand">{method().processType}</Badge>
                <Badge tone={method().supportsDoubleSided ? 'Emerald' : 'Amber'}>
                  {method().supportsDoubleSided ? 'Duplex Supported' : 'Single-Sided Only'}
                </Badge>
                <Show when={method().maxColorsPerSide}>{max => <Badge>{`Max ${max()} colors/side`}</Badge>}</Show>
              </>
            }
          >
            <Translations text={method().name} />
          </DetailHead>
        </div>
      )}
      emptyMessage={t.pick('No print methods match the current filter.', 'Žádné tiskové metody neodpovídají filtru.')}
      locale={Languages.toLocale(t.lang())}
    />
  )
}
