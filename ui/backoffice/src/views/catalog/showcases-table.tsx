import { CatalogGroup, type ProductCatalog, type ShowcaseListing } from '@mpb/catalog-core'
import { type CategoryId, type Language, LocalizedString } from '@mpb/shared'
import { Badge, type Column, DataTable, type FilterGroup, Palette, smallText, stackMd, stackXs } from '@mpb/ui-kit'
import { catalogGroupLabel, Languages } from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import { AmberHint, DetailHead, type Texts, textsOf } from '../manager-parts.tsx'
import {
  AvailabilityBadge,
  AvailabilityToggle,
  anyContains,
  availabilityColumn,
  availabilityFilter,
  byName,
  type CatalogTableProps,
  NameAndId,
} from './catalog-parts.tsx'

const productName = (catalog: ProductCatalog, s: ShowcaseListing, lang: Language): string => {
  const category = catalog.categories[s.categoryId]
  return category ? byName(lang)(category) : s.categoryId
}

const columns = (t: Texts, name: (s: ShowcaseListing) => string): Column<ShowcaseListing>[] => [
  { id: 'sortOrder', header: '#', numericSortKey: s => s.sortOrder, cell: s => <Badge>{`#${s.sortOrder}`}</Badge> },
  {
    id: 'category',
    header: t.pick('Product', 'Produkt'),
    sortKey: name,
    cell: s => <NameAndId name={name(s)} id={s.categoryId} />,
  },
  availabilityColumn(t),
  {
    id: 'group',
    header: t.pick('Group', 'Sekce'),
    sortKey: s => catalogGroupLabel(s.group, t.lang()),
    cell: s => <Badge tone="Brand">{catalogGroupLabel(s.group, t.lang())}</Badge>,
  },
  {
    id: 'tagline',
    header: t.pick('Tagline', 'Podtitulek'),
    sortKey: s => LocalizedString.text(s.tagline, t.lang()),
    cell: s => (
      <span style={{ 'font-size': '12px', color: Palette.inkSecondary }}>
        {LocalizedString.text(s.tagline, t.lang())}
      </span>
    ),
  },
]

const filters = (t: Texts): FilterGroup<ShowcaseListing>[] => [
  availabilityFilter(t),
  {
    id: 'group',
    label: t.pick('Catalog Group', 'Sekce výlohy'),
    options: CatalogGroup.options.map(g => ({
      id: g,
      label: catalogGroupLabel(g, t.lang()),
      predicate: s => s.group === g,
    })),
  },
]

export function ShowcasesTable(props: CatalogTableProps<CategoryId>): JSX.Element {
  const t = textsOf(props.state.i18n)
  const name = (s: ShowcaseListing) => productName(props.catalog, s, t.lang())
  return (
    <DataTable
      tableId="catalog.showcase"
      title={<span>{t.pick('Storefront Showcase', 'Výloha e-shopu')}</span>}
      rows={Object.values(props.catalog.showcases)}
      rowKey={s => s.categoryId}
      columns={columns(t, name)}
      state={props.table}
      searchPlaceholder={t.pick('Search product, group, or tagline...', 'Hledat produkt, sekci nebo popis...')}
      matchesSearch={(s, q) => anyContains(q, name(s), s.categoryId, s.tagline, catalogGroupLabel(s.group, t.lang()))}
      filterGroups={filters(t)}
      detailTitle={name}
      renderDetail={listing => (
        <div style={stackMd}>
          <DetailHead
            title={name(listing())}
            action={
              <AvailabilityToggle
                state={props.state}
                enabled={listing().enabled}
                onToggle={() => props.state.upsertShowcaseListing({ ...listing(), enabled: !listing().enabled })}
              />
            }
            tags={
              <>
                <AvailabilityBadge enabled={listing().enabled} texts={t} />
                <Badge>{`#${listing().sortOrder}`}</Badge>
                <Badge tone="Brand">{catalogGroupLabel(listing().group, t.lang())}</Badge>
                <Badge>{listing().categoryId}</Badge>
              </>
            }
          />
          <Show when={props.catalog.categories[listing().categoryId]?.enabled === false}>
            <AmberHint>{props.state.i18n.t('adm-cat-category-disabled-hint')}</AmberHint>
          </Show>
          <div style={stackXs}>
            <span style={{ 'font-size': '13px', 'font-weight': '600', color: Palette.ink }}>
              {`Tagline EN: ${LocalizedString.text(listing().tagline, 'En')}`}
            </span>
            <span style={smallText}>{`Tagline CS: ${LocalizedString.text(listing().tagline, 'Cs')}`}</span>
            <p
              style={{
                margin: '4px 0 0 0',
                'font-size': '13px',
                color: Palette.inkSecondary,
                'line-height': '1.5',
              }}
            >
              {LocalizedString.text(listing().detailedDescription, t.lang())}
            </p>
          </div>
        </div>
      )}
      emptyMessage={t.pick('No showcase listings match the current filter.', 'Žádné karty výlohy neodpovídají filtru.')}
      locale={Languages.toLocale(t.lang())}
    />
  )
}
