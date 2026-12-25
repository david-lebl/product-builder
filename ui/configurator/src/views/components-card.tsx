import {
  type Finish,
  FinishCategory,
  FinishType,
  InkConfiguration,
  type Material,
  type PrintingMethod,
  type ProductCatalog,
  ProductCategory,
} from '@mpb/catalog-core'
import { deepEqual, type FinishId, type Language, LocalizedString, type MaterialId } from '@mpb/shared'
import { ComboBox, type ComboBoxItem, labelStyle, mutedText, Palette, sectionTitle } from '@mpb/ui-kit'
import { finishCategoryLabel, formatMaterialWeight, materialFamilyLabel } from '@mpb/ui-shared'
import { createMemo, For, type JSX, Show } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import { allowedMethodIds, type DraftComponent, enabledEntry } from '../draft.ts'
import { MaterialSearch } from '../material-search.ts'
import { FinishCard } from './finish-card.tsx'
import { minorHeading, Pill, pillRow } from './form-controls.tsx'

const byName =
  (lang: Language) =>
  (a: { name: LocalizedString }, b: { name: LocalizedString }): number => {
    const [x, y] = [LocalizedString.text(a.name, lang), LocalizedString.text(b.name, lang)]
    return x < y ? -1 : x > y ? 1 : 0
  }

type EditorProps = {
  ctrl: ConfiguratorController
  catalog: ProductCatalog
  category: ProductCategory
  component: DraftComponent
  lang: Language
}

/** Step 2: material, printing method, inks and finishes of the active component. */
export function ComponentsCard(props: {
  ctrl: ConfiguratorController
  catalog: ProductCatalog
  category: ProductCategory
  lang: Language
}): JSX.Element {
  const active = () => {
    const { components, activeComponentKey } = props.ctrl.draft()
    return components.find(c => c.key === activeComponentKey) ?? components[0]
  }
  return (
    <div class="mp-card">
      <h2 style={{ ...sectionTitle, margin: '0' }}>{props.ctrl.i18n.t('cfg-section-components')}</h2>
      <Show when={ProductCategory.isMultiComponent(props.category)}>
        <div style={{ ...pillRow, gap: '8px' }}>
          <For each={props.category.components}>
            {template => (
              <Pill
                active={template.key === props.ctrl.draft().activeComponentKey}
                onClick={() => props.ctrl.selectComponentTab(template.key)}
              >
                {LocalizedString.text(template.label, props.lang)}
              </Pill>
            )}
          </For>
        </div>
      </Show>
      <Show when={active()}>{component => <ComponentEditor {...props} component={component()} />}</Show>
    </div>
  )
}

function ComponentEditor(props: EditorProps): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const template = () => ProductCategory.templateFor(props.category, props.component.key)
  const methods = createMemo(() =>
    allowedMethodIds(props.catalog, props.category, template())
      .flatMap(id => enabledEntry(props.catalog.printingMethods, id) ?? [])
      .sort(byName(props.lang)),
  )
  const method = () => enabledEntry(props.catalog.printingMethods, props.component.printingMethodId ?? '')

  return (
    <div style={{ 'flex-direction': 'column', gap: '18px' }}>
      <MaterialPicker {...props} />
      <Show
        when={template()?.printable !== false}
        fallback={
          <div
            style={{
              padding: '10px 12px',
              'border-radius': '10px',
              'background-color': Palette.surfaceAlt,
              color: Palette.inkSecondary,
              'font-size': '13px',
            }}
          >
            {t('cfg-non-printable')}
          </div>
        }
      >
        <div style={{ 'flex-direction': 'column', gap: '16px' }}>
          <div style={{ 'flex-direction': 'column', gap: '8px' }}>
            <label style={labelStyle}>{t('cfg-component-print-method')}</label>
            <div style={{ ...pillRow, gap: '8px' }}>
              <For each={methods()}>
                {m => (
                  <Pill
                    active={props.component.printingMethodId === m.id}
                    onClick={() => props.ctrl.updatePrintingMethod(props.component.key, m.id)}
                  >
                    {LocalizedString.text(m.name, props.lang)}
                  </Pill>
                )}
              </For>
            </div>
          </div>
          <div style={{ 'flex-direction': 'column', gap: '8px' }}>
            <label style={labelStyle}>{t('cfg-component-ink')}</label>
            <InkSelector ctrl={props.ctrl} component={props.component} method={method()} lang={props.lang} />
          </div>
        </div>
      </Show>
      <FinishPicker {...props} />
    </div>
  )
}

function MaterialPicker(props: EditorProps): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const materials = createMemo(() => {
    const template = ProductCategory.templateFor(props.category, props.component.key)
    const ids = template?.allowedMaterialIds ?? Object.keys(props.catalog.materials)
    return ids.flatMap(id => enabledEntry(props.catalog.materials, id) ?? []).sort(byName(props.lang))
  })
  const selected = createMemo(() => materials().find(m => m.id === props.component.materialId))
  const variants = createMemo(() => {
    const material = selected()
    return material ? MaterialSearch.weightVariants(material, materials()) : []
  })
  const select = (id: MaterialId) => props.ctrl.updateMaterial(props.component.key, id)

  const item = (m: Material): ComboBoxItem<MaterialId> => ({
    key: m.id,
    label: LocalizedString.text(m.name, props.lang),
    group: materialFamilyLabel(m.family, props.lang),
    leading: () => <span class={`mp-combo-swatch mp-swatch-${m.surfaceCoating.toLowerCase()}`} />,
    meta: () => <span>{MaterialSearch.facets(m, props.lang).join(' · ')}</span>,
    trailing: () => <span class="mp-combo-weight">{formatMaterialWeight(m.weight)}</span>,
  })
  const selectedItem = createMemo(() => {
    const material = selected()
    return material && item(material)
  })

  return (
    <div style={{ 'flex-direction': 'column', gap: '8px' }}>
      <label style={labelStyle}>{t('cfg-component-material')}</label>
      <ComboBox<MaterialId>
        handle={props.ctrl.materialPicker}
        selected={selectedItem()}
        search={query => MaterialSearch.search(materials(), query, props.lang).map(item)}
        totalCount={materials().length}
        onSelect={select}
        labels={{
          searchPlaceholder: t('cfg-material-search-placeholder'),
          emptyTrigger: t('cfg-material-choose'),
          noResults: t('cfg-material-no-results'),
          clearSearch: t('cfg-material-clear-search'),
          keyboardHint: t('cfg-material-keyboard-hint'),
          resultCount: (shown, total) => t('cfg-material-count', { shown, total }),
        }}
        highlightTerms={MaterialSearch.highlightTerms}
        ariaLabel={props.lang === 'Cs' ? 'Materiál' : 'Material'}
        idKey={`material-${props.component.key}`}
      />
      <Show when={variants().length > 1}>
        <div class="mp-weight-variants">
          <span style={{ 'font-size': '12px', 'font-weight': '700', color: Palette.inkMuted }}>
            {t('cfg-material-weight-variants')}
          </span>
          <div style={pillRow}>
            <For each={variants()}>
              {v => {
                const active = () => v.id === props.component.materialId
                return (
                  <Pill active={active()} pressed={active()} onClick={() => select(v.id)}>
                    {formatMaterialWeight(v.weight)}
                  </Pill>
                )
              }}
            </For>
          </div>
        </div>
      </Show>
    </div>
  )
}

const inkOptions: readonly { ink: InkConfiguration; en: string; cs: string }[] = [
  { ink: InkConfiguration.cmyk4_0, en: '4/0 (Full Color 1-sided)', cs: '4/0 (Plnobarevný 1str.)' },
  { ink: InkConfiguration.cmyk4_4, en: '4/4 (Full Color 2-sided)', cs: '4/4 (Plnobarevný 2str.)' },
  { ink: InkConfiguration.cmyk4_1, en: '4/1 (Color / B&W)', cs: '4/1 (Barva / ČB)' },
  { ink: InkConfiguration.mono1_0, en: '1/0 (Black & White 1-sided)', cs: '1/0 (Černobílý 1str.)' },
  { ink: InkConfiguration.mono1_1, en: '1/1 (Black & White 2-sided)', cs: '1/1 (Černobílý 2str.)' },
  { ink: InkConfiguration.cmyk4W_0, en: '4+W/0 (CMYK + White)', cs: '4+W/0 (CMYK + Bílá 1str.)' },
  { ink: InkConfiguration.cmyk4W_4W, en: '4+W/4+W (CMYK + White 2s)', cs: '4+W/4+W (CMYK + Bílá 2str.)' },
]

const canPrint = (method: PrintingMethod | undefined, ink: InkConfiguration): boolean =>
  (method?.supportsDoubleSided !== false || InkConfiguration.isSingleSided(ink)) &&
  (method?.supportedSpecialInks.includes('White') || !InkConfiguration.allSpecialInks(ink).includes('White')) &&
  InkConfiguration.maxChannelsPerSide(ink) <= (method?.maxColorsPerSide ?? 8)

function InkSelector(props: {
  ctrl: ConfiguratorController
  component: DraftComponent
  method: PrintingMethod | undefined
  lang: Language
}): JSX.Element {
  return (
    <div style={{ ...pillRow, gap: '8px' }}>
      <For each={inkOptions.filter(o => canPrint(props.method, o.ink))}>
        {option => (
          <Pill
            active={deepEqual(props.component.inkConfiguration, option.ink)}
            onClick={() => props.ctrl.updateInk(props.component.key, option.ink)}
          >
            {props.lang === 'Cs' ? option.cs : option.en}
          </Pill>
        )}
      </For>
    </div>
  )
}

/** The compatible finishes, grouped by category. Iterates ids rather than finishes: every quote brings new finish
 * objects, and a card being edited must keep its fields.
 */
function FinishPicker(props: EditorProps): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const finishes = createMemo(() =>
    (props.ctrl.compatibleFinishesMap()[props.component.key] ?? []).toSorted(byName(props.lang)),
  )
  const inCategory = (category: FinishCategory) =>
    finishes().filter(f => FinishType.category(f.finishType) === category)
  const card = (id: FinishId) => {
    const finish = createMemo<Finish | undefined>(last => finishes().find(f => f.id === id) ?? last)
    return (
      <Show when={finish()}>
        {f => (
          <FinishCard
            ctrl={props.ctrl}
            component={props.component}
            finish={f()}
            limit={props.ctrl.finishLimitsMap()[props.component.key]?.[f().finishType]}
            lang={props.lang}
          />
        )}
      </Show>
    )
  }
  return (
    <div style={{ 'flex-direction': 'column', gap: '10px' }}>
      <label style={labelStyle}>{t('cfg-component-finishes')}</label>
      <Show when={finishes().length > 0} fallback={<div style={mutedText}>{t('cfg-no-finishes')}</div>}>
        <div style={{ 'flex-direction': 'column', gap: '14px' }}>
          <For each={FinishCategory.options.filter(c => inCategory(c).length > 0)}>
            {category => (
              <div style={{ 'flex-direction': 'column', gap: '8px' }}>
                <div style={{ ...minorHeading, 'letter-spacing': '0.4px' }}>
                  {finishCategoryLabel(category, props.lang).toUpperCase()}
                </div>
                <div class="mp-option-grid">
                  <For each={inCategory(category).map(f => f.id)}>{card}</For>
                </div>
              </div>
            )}
          </For>
        </div>
      </Show>
    </div>
  )
}
