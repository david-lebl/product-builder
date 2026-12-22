import { type CategoryPreset, type ProductCatalog, type ProductCategory, ProductDimensions } from '@mpb/catalog-core'
import { type CategoryId, type Language, LocalizedString } from '@mpb/shared'
import { Badge, labelStyle, mutedText, Palette, rowBetween, run, sectionTitle, smallText } from '@mpb/ui-kit'
import { catalogGroupLabel, formatDimension } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import { isPresetAvailable } from '../draft.ts'

/** Step 1: product category and quick-start presets. */
export function ProductCard(props: {
  ctrl: ConfiguratorController
  catalog: ProductCatalog
  category: ProductCategory
  lang: Language
}): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const text = (s: LocalizedString) => LocalizedString.text(s, props.lang)
  const sortOrder = (c: ProductCategory) => props.catalog.showcases[c.id]?.sortOrder ?? 999
  const categories = () =>
    Object.values(props.catalog.categories)
      .filter(c => c.enabled)
      .sort((a, b) => sortOrder(a) - sortOrder(b))
  const presets = () => props.category.presets.filter(p => isPresetAvailable(p, props.catalog))

  return (
    <div class="mp-card">
      <div style={rowBetween}>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{t('cfg-section-product')}</h2>
        <Show when={props.catalog.showcases[props.category.id]}>
          {showcase => <Badge tone="Brand">{catalogGroupLabel(showcase().group, props.lang)}</Badge>}
        </Show>
      </div>
      <div class="mp-field">
        <label style={labelStyle}>{t('cfg-category-label')}</label>
        <select class="mp-input" onChange={ev => props.ctrl.selectCategory(ev.currentTarget.value as CategoryId)}>
          <For each={categories()}>
            {c => (
              <option value={c.id} selected={c.id === props.category.id}>
                {text(c.name)}
              </option>
            )}
          </For>
        </select>
      </div>
      <Show when={props.category.description}>
        {description => <p style={{ ...mutedText, margin: '0' }}>{text(description())}</p>}
      </Show>
      <Show when={presets().length > 0}>
        <div style={{ 'flex-direction': 'column', gap: '8px' }}>
          <label style={labelStyle}>{t('cfg-presets-label')}</label>
          <div class="mp-option-grid">
            <For each={presets()}>
              {preset => (
                <PresetButton
                  preset={preset}
                  active={props.ctrl.draft().activePresetId === preset.id}
                  lang={props.lang}
                  onClick={() => props.ctrl.applyPreset(props.category.id, preset.id)}
                />
              )}
            </For>
          </div>
        </div>
      </Show>
    </div>
  )
}

function PresetButton(props: {
  preset: CategoryPreset
  active: boolean
  lang: Language
  onClick: () => void
}): JSX.Element {
  return (
    <button class={props.active ? 'mp-option-card-active' : 'mp-option-card'} onClick={() => run(props.onClick)}>
      <div style={{ 'font-weight': '700', 'font-size': '14px', color: Palette.ink }}>
        {LocalizedString.text(props.preset.name, props.lang)}
      </div>
      <Show when={props.preset.description}>
        {description => <div style={smallText}>{LocalizedString.text(description(), props.lang)}</div>}
      </Show>
      <div style={{ 'flex-direction': 'row', gap: '6px', 'flex-wrap': 'wrap', margin: '4px 0 0 0' }}>
        <Badge>{`${props.preset.defaultSpecs.quantity} pcs`}</Badge>
        <Badge>{formatDimension(ProductDimensions.finishedBoundingBox(props.preset.defaultSpecs.dimensions))}</Badge>
      </div>
    </button>
  )
}
