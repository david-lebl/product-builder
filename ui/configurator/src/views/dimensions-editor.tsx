import { FoldType, type ProductDimensions } from '@mpb/catalog-core'
import { type Case, Dimension2D, deepEqual, type Language } from '@mpb/shared'
import { Badge, labelStyle, rowBetween } from '@mpb/ui-kit'
import { foldTypeLabel } from '@mpb/ui-shared'
import { For, type JSX, Match, Show, Switch } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import { CustomPill, MmField, Pill, pillRow, SmallFieldLabel, smallPill } from './form-controls.tsx'

type NamedSize = { name: string; size: Dimension2D }

const standardSizes: readonly NamedSize[] = [
  { name: '85×55', size: Dimension2D.unsafeMm(85, 55) },
  { name: '90×50', size: Dimension2D.unsafeMm(90, 50) },
  { name: 'A6', size: Dimension2D.A6 },
  { name: 'DL', size: Dimension2D.DL },
  { name: 'A5', size: Dimension2D.A5 },
  { name: 'A4', size: Dimension2D.A4 },
  { name: 'A3', size: Dimension2D.A3 },
]
const foldedSizes = standardSizes.filter(s => /^(A|DL)/.test(s.name))

/** The size fields of the product's archetype: flat, folded, box, circular or a print area. */
export function DimensionsEditor(props: {
  ctrl: ConfiguratorController
  dimensions: ProductDimensions
  lang: Language
}): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const dims = <T extends ProductDimensions['_tag']>(tag: T) =>
    props.dimensions._tag === tag ? (props.dimensions as Case<ProductDimensions, T>) : undefined
  const change = (dimensions: ProductDimensions) => props.ctrl.updateSpecs(specs => ({ ...specs, dimensions }))

  const widthAndHeight = (size: () => Dimension2D, onChange: (size: Dimension2D) => void) => (
    <div class="mp-field-row">
      <MmField label={t('cfg-width-mm')} current={size().width} onValid={width => onChange({ ...size(), width })} />
      <MmField label={t('cfg-height-mm')} current={size().height} onValid={height => onChange({ ...size(), height })} />
    </div>
  )
  const sizePills = (sizes: readonly NamedSize[], size: () => Dimension2D, onChange: (size: Dimension2D) => void) => (
    <div style={pillRow}>
      <For each={sizes}>
        {s => (
          <Pill active={deepEqual(s.size, size())} style={smallPill} onClick={() => onChange(s.size)}>
            {s.name}
          </Pill>
        )}
      </For>
      <CustomPill show={!sizes.some(s => deepEqual(s.size, size()))} style={smallPill} label={t('cfg-custom-option')} />
    </div>
  )
  const title = () => <label style={labelStyle}>{t('cfg-dimensions-label')}</label>

  return (
    <Switch>
      <Match when={dims('Flat2D')}>
        {flat => {
          const size = () => flat().size
          const resize = (next: Dimension2D) => change({ _tag: 'Flat2D', size: next })
          return (
            <div style={{ 'flex-direction': 'column', gap: '8px' }}>
              {title()}
              {sizePills(standardSizes, size, resize)}
              {widthAndHeight(size, resize)}
            </div>
          )
        }}
      </Match>
      <Match when={dims('Folded2D')}>
        {folded => {
          const size = () => folded().finishedSize
          const resize = (finishedSize: Dimension2D) => change({ ...folded(), finishedSize })
          return (
            <div style={{ 'flex-direction': 'column', gap: '10px' }}>
              {title()}
              {sizePills(foldedSizes, size, resize)}
              {widthAndHeight(size, resize)}
              <div style={{ 'flex-direction': 'column', gap: '6px' }}>
                <SmallFieldLabel>{t('cfg-fold-type')}</SmallFieldLabel>
                <div style={pillRow}>
                  <For each={FoldType.options}>
                    {foldType => (
                      <Pill
                        active={foldType === folded().foldType}
                        style={smallPill}
                        onClick={() => change({ ...folded(), foldType })}
                      >
                        {foldTypeLabel(foldType, props.lang)}
                      </Pill>
                    )}
                  </For>
                </div>
              </div>
            </div>
          )
        }}
      </Match>
      <Match when={dims('Box3D')}>
        {dimensions => {
          const box = () => dimensions().box
          const resize = (next: Partial<ReturnType<typeof box>>) =>
            change({ ...dimensions(), box: { ...box(), ...next } })
          return (
            <div style={{ 'flex-direction': 'column', gap: '8px' }}>
              {title()}
              <div class="mp-field-row">
                <MmField label={t('cfg-length-mm')} current={box().length} onValid={length => resize({ length })} />
                <MmField label={t('cfg-width-mm')} current={box().width} onValid={width => resize({ width })} />
                <MmField label={t('cfg-height-mm')} current={box().height} onValid={height => resize({ height })} />
              </div>
            </div>
          )
        }}
      </Match>
      <Match when={dims('Circular')}>
        {circular => (
          <div style={{ 'flex-direction': 'column', gap: '8px' }}>
            {title()}
            <div class="mp-field-row">
              <MmField
                label={t('cfg-diameter-mm')}
                current={circular().diameter}
                onValid={diameter => change({ _tag: 'Circular', diameter })}
              />
            </div>
          </div>
        )}
      </Match>
      <Match when={dims('PrintArea')}>
        {printArea => (
          <div style={{ 'flex-direction': 'column', gap: '8px' }}>
            <div style={rowBetween}>
              {title()}
              <Show when={printArea().variantLabel}>{label => <Badge tone="Brand">{label()}</Badge>}</Show>
            </div>
            {widthAndHeight(
              () => printArea().area,
              area => change({ ...printArea(), area }),
            )}
          </div>
        )}
      </Match>
    </Switch>
  )
}
