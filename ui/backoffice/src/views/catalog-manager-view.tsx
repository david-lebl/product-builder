import type { RuleId } from '@mpb/catalog-core'
import type { CategoryId, FinishId, MaterialId, PrintingMethodId } from '@mpb/shared'
import {
  Badge,
  makeTableState,
  mutedText,
  Palette,
  ref,
  rowBetween,
  rowSm,
  stackMd,
  TabBar,
  type TabItem,
} from '@mpb/ui-kit'
import { type JSX, Match, Show, Switch } from 'solid-js'
import type { BackofficeState } from '../state/index.ts'
import { CategoriesTable } from './catalog/categories-table.tsx'
import { FinishesTable } from './catalog/finishes-table.tsx'
import { MaterialsTable } from './catalog/materials-table.tsx'
import { MethodsTable } from './catalog/methods-table.tsx'
import { RulesTable } from './catalog/rules-table.tsx'
import { ShowcasesTable } from './catalog/showcases-table.tsx'
import { PageTitle, textsOf } from './manager-parts.tsx'

type Tab = 'Categories' | 'Materials' | 'Finishes' | 'Methods' | 'Rules' | 'Showcases'

/** Catalog & capabilities manager: one searchable, filterable master/detail table per catalog facet, with availability
 * switches for managers.
 */
export function CatalogManagerView(props: { state: BackofficeState }): JSX.Element {
  const { i18n, catalog, ruleset } = props.state
  const t = textsOf(i18n)
  const tab = ref<Tab>('Categories')
  const byName = { defaultSort: { columnId: 'name', ascending: true } }
  const tables = {
    categories: makeTableState<CategoryId>(byName),
    materials: makeTableState<MaterialId>(byName),
    finishes: makeTableState<FinishId>(byName),
    methods: makeTableState<PrintingMethodId>(byName),
    rules: makeTableState<RuleId>({ defaultSort: { columnId: 'id', ascending: true } }),
    showcases: makeTableState<CategoryId>({ defaultSort: { columnId: 'sortOrder', ascending: true }, pageSize: 25 }),
  }
  const size = (items: object | undefined) => items && Object.keys(items).length
  const tabs = (): TabItem<Tab>[] => [
    { value: 'Categories', label: t.pick('Categories', 'Kategorie'), count: size(catalog()?.categories) },
    { value: 'Materials', label: t.pick('Materials', 'Materiály'), count: size(catalog()?.materials) },
    { value: 'Finishes', label: t.pick('Finishes', 'Zušlechtění'), count: size(catalog()?.finishes) },
    { value: 'Methods', label: t.pick('Print Methods', 'Tiskové metody'), count: size(catalog()?.printingMethods) },
    { value: 'Rules', label: t.pick('Rules', 'Pravidla'), count: ruleset()?.rules.length },
    { value: 'Showcases', label: t.pick('Showcase', 'Výloha e-shopu'), count: size(catalog()?.showcases) },
  ]

  return (
    <div style={{ ...stackMd, width: '100%' }}>
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <PageTitle title={i18n.t('adm-cat-title')} subtitle={i18n.t('adm-cat-subtitle')} />
        <div style={rowSm}>
          <Show when={catalog()}>{c => <Badge tone="Brand">{`Catalog v${c().version}`}</Badge>}</Show>
          <Show when={ruleset()}>{r => <Badge>{`Ruleset v${r().version}`}</Badge>}</Show>
        </div>
      </div>

      <div
        style={{
          padding: '10px 14px',
          'border-radius': '10px',
          'background-color': Palette.surfaceAlt,
          border: `1px solid ${Palette.edge}`,
          'font-size': '12px',
          color: Palette.inkSecondary,
        }}
      >
        {i18n.t('adm-cat-inspect-note')}
      </div>

      <TabBar items={tabs()} active={tab()} onSelect={tab.set} />

      <Show
        when={catalog()}
        fallback={
          <div class="mp-card">
            <span style={mutedText}>{t.pick('Loading catalog...', 'Načítání katalogu...')}</span>
          </div>
        }
      >
        {current => (
          <Switch>
            <Match when={tab() === 'Categories'}>
              <CategoriesTable state={props.state} catalog={current()} table={tables.categories} />
            </Match>
            <Match when={tab() === 'Materials'}>
              <MaterialsTable state={props.state} catalog={current()} table={tables.materials} />
            </Match>
            <Match when={tab() === 'Finishes'}>
              <FinishesTable state={props.state} catalog={current()} table={tables.finishes} />
            </Match>
            <Match when={tab() === 'Methods'}>
              <MethodsTable state={props.state} catalog={current()} table={tables.methods} />
            </Match>
            <Match when={tab() === 'Rules'}>
              <RulesTable state={props.state} table={tables.rules} />
            </Match>
            <Match when={tab() === 'Showcases'}>
              <ShowcasesTable state={props.state} catalog={current()} table={tables.showcases} />
            </Match>
          </Switch>
        )}
      </Show>
    </div>
  )
}
