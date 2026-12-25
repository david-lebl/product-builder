import type { ComponentTemplate, ProductCategory } from '@mpb/catalog-core'
import { type CategoryId, LocalizedString } from '@mpb/shared'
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
import { Languages } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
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

const columns = (t: Texts): Column<ProductCategory>[] => [
  {
    id: 'name',
    header: t.pick('Category', 'Kategorie'),
    sortKey: byName(t.lang()),
    cell: c => <NameAndId name={byName(t.lang())(c)} id={c.id} />,
  },
  availabilityColumn(t),
  {
    id: 'components',
    header: t.pick('Components', 'Komponenty'),
    numericSortKey: c => c.components.length,
    alignRight: true,
    cell: c => <Badge>{c.components.length}</Badge>,
  },
  {
    id: 'presets',
    header: t.pick('Presets', 'Šablony'),
    numericSortKey: c => c.presets.length,
    alignRight: true,
    cell: c => <Badge tone="Brand">{c.presets.length}</Badge>,
  },
  {
    id: 'methods',
    header: t.pick('Print Methods', 'Tiskové metody'),
    numericSortKey: c => c.allowedPrintingMethodIds.length,
    alignRight: true,
    cell: c => <span style={smallText}>{c.allowedPrintingMethodIds.length}</span>,
  },
]

const filters = (t: Texts): FilterGroup<ProductCategory>[] => [
  availabilityFilter(t),
  {
    id: 'presets',
    label: t.pick('Presets', 'Šablony'),
    options: [
      { id: 'hasPresets', label: t.pick('With Presets', 'Se šablonami'), predicate: c => c.presets.length > 0 },
      { id: 'multiComp', label: t.pick('Multi-Component', 'Vícekomponentní'), predicate: c => c.components.length > 1 },
    ],
  },
]

export function CategoriesTable(props: CatalogTableProps<CategoryId>): JSX.Element {
  const t = textsOf(props.state.i18n)
  const name = (c: ProductCategory) => byName(t.lang())(c)
  return (
    <DataTable
      tableId="catalog.categories"
      title={<span>{t.pick('Product Categories', 'Kategorie produktů')}</span>}
      rows={Object.values(props.catalog.categories)}
      rowKey={c => c.id}
      columns={columns(t)}
      state={props.table}
      searchPlaceholder={t.pick('Search category name or ID...', 'Hledat kategorii nebo ID...')}
      matchesSearch={(c, q) => anyContains(q, c.id, c.name)}
      filterGroups={filters(t)}
      detailTitle={name}
      renderDetail={category => (
        <div style={stackMd}>
          <DetailHead
            title={name(category())}
            action={
              <AvailabilityToggle
                state={props.state}
                enabled={category().enabled}
                onToggle={() => props.state.upsertCategory({ ...category(), enabled: !category().enabled })}
              />
            }
            tags={
              <>
                <AvailabilityBadge enabled={category().enabled} texts={t} />
                <Badge>{category().id}</Badge>
                <Badge tone="Brand">{`${category().components.length} ${t.pick('comp.', 'komp.')}`}</Badge>
                <Badge tone="Emerald">{`${category().presets.length} ${t.pick('presets', 'šablon')}`}</Badge>
              </>
            }
          >
            <Translations text={category().name} />
          </DetailHead>
          <div style={stackXs}>
            <span style={labelStyle}>{t.pick('Component Templates', 'Komponenty')}</span>
            <For each={category().components}>{template => <ComponentCard template={template} texts={t} />}</For>
          </div>
          <Show when={category().presets.length > 0}>
            <div style={stackXs}>
              <span style={labelStyle}>{t.pick('Product Presets', 'Přednastavené šablony (Presets)')}</span>
              <div style={rowWrap}>
                <For each={category().presets}>
                  {p => <Badge tone="Brand">{`${LocalizedString.text(p.name, t.lang())} (${p.id})`}</Badge>}
                </For>
              </div>
            </div>
          </Show>
          <div style={rowWrap}>
            <span style={{ ...smallText, 'font-weight': '700' }}>
              {t.pick('Allowed Print Methods:', 'Povolené tiskové metody:')}
            </span>
            <For each={category().allowedPrintingMethodIds.toSorted()}>{id => <Badge>{id}</Badge>}</For>
          </div>
        </div>
      )}
      emptyMessage={t.pick('No categories match the current filter.', 'Žádné kategorie neodpovídají filtru.')}
      locale={Languages.toLocale(t.lang())}
    />
  )
}

function ComponentCard(props: { template: ComponentTemplate; texts: Texts }): JSX.Element {
  const { pick, lang } = props.texts
  const ids = (label: string, allowed: readonly string[]) => (
    <span style={smallText}>{`${label} (${allowed.length}): ${allowed.toSorted().join(', ')}`}</span>
  )
  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '4px',
        padding: '10px',
        'border-radius': '8px',
        'background-color': Palette.surface,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <div style={rowWrap}>
        <span style={{ 'font-weight': '700', color: Palette.ink }}>
          {`${props.template.key} (${LocalizedString.text(props.template.label, lang())})`}
        </span>
        <Show when={props.template.required} fallback={<Badge>{pick('Optional', 'Volitelná')}</Badge>}>
          <Badge tone="Brand">{pick('Required', 'Povinná')}</Badge>
        </Show>
        <Show when={props.template.printable}>
          <Badge tone="Emerald">{pick('Printable', 'Tisknutelná')}</Badge>
        </Show>
      </div>
      {ids(pick('Allowed Materials', 'Povolené materiály'), props.template.allowedMaterialIds)}
      {ids(pick('Allowed Finishes', 'Povolená zušlechtění'), props.template.allowedFinishIds)}
    </div>
  )
}
