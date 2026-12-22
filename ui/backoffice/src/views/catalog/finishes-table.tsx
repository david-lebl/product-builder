import { type Finish, FinishCategory, FinishType } from '@mpb/catalog-core'
import type { FinishId } from '@mpb/shared'
import { Badge, type Column, DataTable, type FilterGroup, Palette, smallText, stackMd, stackXs } from '@mpb/ui-kit'
import { finishCategoryLabel, Languages } from '@mpb/ui-shared'
import type { JSX } from 'solid-js'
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

const categoryOf = (f: Finish) => FinishType.category(f.finishType)

const columns = (t: Texts): Column<Finish>[] => [
  {
    id: 'name',
    header: t.pick('Finish', 'Zušlechtění'),
    sortKey: byName(t.lang()),
    cell: f => <NameAndId name={byName(t.lang())(f)} id={f.id} />,
  },
  availabilityColumn(t),
  {
    id: 'type',
    header: t.pick('Finish Type', 'Typ'),
    sortKey: f => f.finishType,
    cell: f => <Badge tone="Brand">{f.finishType}</Badge>,
  },
  {
    id: 'category',
    header: t.pick('Category', 'Kategorie'),
    sortKey: categoryOf,
    cell: f => <Badge>{finishCategoryLabel(categoryOf(f), t.lang())}</Badge>,
  },
  {
    id: 'sidePolicy',
    header: t.pick('Side Policy', 'Strany'),
    sortKey: f => describeValue(f.sidePolicy),
    cell: f => <span style={smallText}>{describeValue(f.sidePolicy)}</span>,
  },
]

const filters = (t: Texts): FilterGroup<Finish>[] => [
  availabilityFilter(t),
  {
    id: 'category',
    label: t.pick('Category', 'Kategorie'),
    options: FinishCategory.options.map(c => ({
      id: c,
      label: finishCategoryLabel(c, t.lang()),
      predicate: f => categoryOf(f) === c,
    })),
  },
]

export function FinishesTable(props: CatalogTableProps<FinishId>): JSX.Element {
  const t = textsOf(props.state.i18n)
  const name = (f: Finish) => byName(t.lang())(f)
  return (
    <DataTable
      tableId="catalog.finishes"
      title={<span>{t.pick('Finishes', 'Zušlechtění')}</span>}
      rows={Object.values(props.catalog.finishes)}
      rowKey={f => f.id}
      columns={columns(t)}
      state={props.table}
      searchPlaceholder={t.pick('Search finish name, ID, or type...', 'Hledat zušlechtění nebo ID...')}
      matchesSearch={(f, q) => anyContains(q, f.id, f.name, f.finishType)}
      filterGroups={filters(t)}
      detailTitle={name}
      renderDetail={finish => (
        <div style={stackMd}>
          <DetailHead
            title={name(finish())}
            action={
              <AvailabilityToggle
                state={props.state}
                enabled={finish().enabled}
                onToggle={() => props.state.upsertFinish({ ...finish(), enabled: !finish().enabled })}
              />
            }
            tags={
              <>
                <AvailabilityBadge enabled={finish().enabled} texts={t} />
                <Badge>{finish().id}</Badge>
                <Badge tone="Brand">{finish().finishType}</Badge>
                <Badge>{finishCategoryLabel(categoryOf(finish()), t.lang())}</Badge>
              </>
            }
          >
            <Translations text={finish().name} />
          </DetailHead>
          <div style={stackXs}>
            <span style={{ 'font-size': '13px', color: Palette.ink }}>
              {`${t.pick('Side Policy', 'Pravidlo stran')}: ${describeValue(finish().sidePolicy)}`}
            </span>
          </div>
        </div>
      )}
      emptyMessage={t.pick('No finishes match the current filter.', 'Žádná zušlechtění neodpovídají filtru.')}
      locale={Languages.toLocale(t.lang())}
    />
  )
}
