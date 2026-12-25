import { type Material, MaterialFamily, MaterialWeight } from '@mpb/catalog-core'
import type { MaterialId } from '@mpb/shared'
import {
  Badge,
  type Column,
  DataTable,
  type FilterGroup,
  labelStyle,
  Palette,
  rowWrap,
  smallText,
  stackMd,
  stackXs,
} from '@mpb/ui-kit'
import { formatMaterialWeight, Languages } from '@mpb/ui-shared'
import { For, type JSX } from 'solid-js'
import { describeValue } from '../describe-value.ts'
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

const columns = (t: Texts): Column<Material>[] => [
  {
    id: 'name',
    header: t.pick('Material', 'Materiál'),
    sortKey: byName(t.lang()),
    cell: m => <NameAndId name={byName(t.lang())(m)} id={m.id} />,
  },
  availabilityColumn(t),
  {
    id: 'family',
    header: t.pick('Family', 'Skupina'),
    sortKey: m => m.family,
    cell: m => <Badge tone="Brand">{m.family}</Badge>,
  },
  {
    id: 'weight',
    header: t.pick('Weight / Thickness', 'Gramáž / Tloušťka'),
    numericSortKey: m => MaterialWeight.grammageGsm(m.weight) ?? 0,
    cell: m => <Badge tone="Emerald">{formatMaterialWeight(m.weight)}</Badge>,
  },
  {
    id: 'coating',
    header: t.pick('Surface Coating', 'Povrch'),
    sortKey: m => m.surfaceCoating,
    cell: m => <span style={smallText}>{m.surfaceCoating}</span>,
  },
  {
    id: 'formats',
    header: t.pick('Stock Formats', 'Formáty'),
    numericSortKey: m => m.stockFormats.length,
    alignRight: true,
    cell: m => <span style={smallText}>{m.stockFormats.length}</span>,
  },
]

const filters = (t: Texts): FilterGroup<Material>[] => [
  availabilityFilter(t),
  {
    id: 'family',
    label: t.pick('Family', 'Skupina'),
    options: MaterialFamily.options.map(f => ({ id: f, label: f, predicate: m => m.family === f })),
  },
]

export function MaterialsTable(props: CatalogTableProps<MaterialId>): JSX.Element {
  const t = textsOf(props.state.i18n)
  const name = (m: Material) => byName(t.lang())(m)
  return (
    <DataTable
      tableId="catalog.materials"
      title={<span>{t.pick('Materials & Substrates', 'Materiály a substráty')}</span>}
      rows={Object.values(props.catalog.materials)}
      rowKey={m => m.id}
      columns={columns(t)}
      state={props.table}
      searchPlaceholder={t.pick('Search material name, ID, or property...', 'Hledat materiál, ID nebo vlastnost...')}
      matchesSearch={(m, q) => anyContains(q, m.id, m.name, m.family, m.surfaceCoating, ...m.properties)}
      filterGroups={filters(t)}
      detailTitle={name}
      renderDetail={material => (
        <div style={stackMd}>
          <DetailHead
            title={name(material())}
            action={
              <AvailabilityToggle
                state={props.state}
                enabled={material().enabled}
                onToggle={() => props.state.upsertMaterial({ ...material(), enabled: !material().enabled })}
              />
            }
            tags={
              <>
                <AvailabilityBadge enabled={material().enabled} texts={t} />
                <Badge>{material().id}</Badge>
                <Badge tone="Brand">{material().family}</Badge>
                <Badge tone="Emerald">{formatMaterialWeight(material().weight)}</Badge>
                <Badge>{material().surfaceCoating}</Badge>
              </>
            }
          >
            <Translations text={material().name} />
          </DetailHead>
          <div style={rowWrap}>
            <span style={{ ...smallText, 'font-weight': '700' }}>{t.pick('Properties:', 'Vlastnosti:')}</span>
            <For each={material().properties.toSorted()}>{p => <Badge>{p}</Badge>}</For>
          </div>
          <div style={stackXs}>
            <span style={labelStyle}>{t.pick('Available Stock Formats', 'Dostupné formáty archů / rolí')}</span>
            <For each={material().stockFormats}>
              {format => (
                <div
                  style={{
                    padding: '6px 10px',
                    'border-radius': '8px',
                    'background-color': Palette.surface,
                    border: `1px solid ${Palette.edge}`,
                    'font-size': '12px',
                    color: Palette.inkSecondary,
                  }}
                >
                  {describeValue(format)}
                </div>
              )}
            </For>
          </div>
        </div>
      )}
      emptyMessage={t.pick('No materials match the current filter.', 'Žádné materiály neodpovídají filtru.')}
      locale={Languages.toLocale(t.lang())}
    />
  )
}
