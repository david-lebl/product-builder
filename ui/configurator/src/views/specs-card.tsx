import { BindingMethod, type BindingSpec, type DeliveryFormat, type ProductCategory } from '@mpb/catalog-core'
import { deepEqual, type Language, Quantity, VersionCount } from '@mpb/shared'
import { Icon, labelStyle, Palette, rowBetween, run, sectionTitle, smallText } from '@mpb/ui-kit'
import { bindingMethodLabel, deliveryFormatLabel } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import { DimensionsEditor } from './dimensions-editor.tsx'
import { CustomPill, IntInput, Pill, pillRow, SmallFieldLabel } from './form-controls.tsx'

const standardQuantities: readonly number[] = [25, 50, 100, 250, 500, 1000, 2500, 5000]
const quantityPill: JSX.CSSProperties = { padding: '6px 12px' }

const deliveryFormats: readonly DeliveryFormat[] = [
  { _tag: 'CutSingles' },
  { _tag: 'KissCutSheets' },
  { _tag: 'RollLabels', coreDiameterMm: 76, unwindDirection: 1 },
  { _tag: 'PackedUnits' },
]

/** Step 3: dimensions, quantity, versions, orientation, binding and delivery format. */
export function SpecsCard(props: {
  ctrl: ConfiguratorController
  category: ProductCategory
  lang: Language
}): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const specs = () => props.ctrl.draft().specs
  const setQuantity = (q: number) => props.ctrl.updateSpecs(s => ({ ...s, quantity: Quantity.unsafe(q) }))
  const requirements = () => props.category.specRequirements

  return (
    <div class="mp-card">
      <h2 style={{ ...sectionTitle, margin: '0' }}>{t('cfg-section-specs')}</h2>
      <DimensionsEditor ctrl={props.ctrl} dimensions={specs().dimensions} lang={props.lang} />

      <div style={{ 'flex-direction': 'column', gap: '8px' }}>
        <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
          <label style={labelStyle}>{t('cfg-quantity-label')}</label>
          <button
            class="mp-btn mp-btn-ghost mp-btn-sm mp-matrix-trigger"
            onClick={() => run(() => props.ctrl.openPriceMatrix())}
          >
            <Icon name="Percent" size={14} />
            <span>{t('matrix-open-btn')}</span>
          </button>
        </div>
        <div style={pillRow}>
          <For each={standardQuantities}>
            {q => (
              <Pill active={specs().quantity === q} style={quantityPill} onClick={() => setQuantity(q)}>
                {q}
              </Pill>
            )}
          </For>
          <CustomPill
            show={!standardQuantities.includes(specs().quantity)}
            style={quantityPill}
            label={t('cfg-custom-option')}
          />
        </div>
        <div class="mp-field-row">
          <div class="mp-field">
            <SmallFieldLabel>{t('cfg-quantity-label')}</SmallFieldLabel>
            <IntInput current={specs().quantity} min={1} max={1_000_000} onValid={setQuantity} />
          </div>
          <div class="mp-field">
            <SmallFieldLabel>{t('cfg-versions-label')}</SmallFieldLabel>
            <IntInput
              current={specs().versionCount}
              min={1}
              max={50}
              onValid={v => props.ctrl.updateSpecs(s => ({ ...s, versionCount: VersionCount.unsafe(v) }))}
            />
            <span style={smallText}>{t('cfg-versions-hint')}</span>
          </div>
        </div>
      </div>

      <Show when={requirements().requiresOrientation || specs().orientation !== undefined}>
        <div style={{ 'flex-direction': 'column', gap: '6px' }}>
          <label style={labelStyle}>{t('cfg-orientation-label')}</label>
          <div style={{ 'flex-direction': 'row', gap: '8px' }}>
            <For each={['Portrait', 'Landscape'] as const}>
              {orientation => (
                <Pill
                  active={(specs().orientation ?? 'Portrait') === orientation}
                  onClick={() => props.ctrl.updateSpecs(s => ({ ...s, orientation }))}
                >
                  {t(orientation === 'Portrait' ? 'cfg-orientation-portrait' : 'cfg-orientation-landscape')}
                </Pill>
              )}
            </For>
          </div>
        </div>
      </Show>

      <Show when={requirements().requiresBinding || specs().binding !== undefined}>
        <BindingEditor
          ctrl={props.ctrl}
          lang={props.lang}
          binding={specs().binding ?? { method: 'SaddleStitch', totalPages: 16, selfCover: false }}
        />
      </Show>

      <div style={{ 'flex-direction': 'column', gap: '6px' }}>
        <label style={labelStyle}>{t('cfg-delivery-format')}</label>
        <div style={pillRow}>
          <For each={deliveryFormats}>
            {format => (
              <Pill
                active={deepEqual(specs().deliveryFormat, format)}
                onClick={() => props.ctrl.updateSpecs(s => ({ ...s, deliveryFormat: format }))}
              >
                {deliveryFormatLabel(format, props.lang)}
              </Pill>
            )}
          </For>
        </div>
      </div>
    </div>
  )
}

function BindingEditor(props: { ctrl: ConfiguratorController; lang: Language; binding: BindingSpec }): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const change = (next: Partial<BindingSpec>) => {
    const binding = { ...props.binding, ...next }
    props.ctrl.updateSpecs(s => ({ ...s, binding }))
  }
  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '10px',
        padding: '12px',
        'border-radius': '12px',
        'background-color': Palette.surfaceAlt,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <label style={labelStyle}>{t('cfg-binding-method')}</label>
      <div style={pillRow}>
        <For each={BindingMethod.options}>
          {method => (
            <Pill active={method === props.binding.method} onClick={() => change({ method })}>
              {bindingMethodLabel(method, props.lang)}
            </Pill>
          )}
        </For>
      </div>
      <div class="mp-field-row">
        <div class="mp-field">
          <SmallFieldLabel>{t('cfg-binding-pages')}</SmallFieldLabel>
          <IntInput
            current={props.binding.totalPages}
            min={4}
            max={1000}
            onValid={totalPages => change({ totalPages })}
          />
        </div>
        <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '8px', padding: '18px 0 0 0' }}>
          <input
            type="checkbox"
            checked={props.binding.selfCover}
            onChange={ev => change({ selfCover: ev.currentTarget.checked })}
          />
          <span style={{ 'font-size': '13px', color: Palette.inkSecondary }}>{t('cfg-binding-self-cover')}</span>
        </div>
      </div>
    </div>
  )
}
