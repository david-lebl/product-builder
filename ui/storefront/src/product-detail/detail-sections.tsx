import { type CategoryPreset, InkConfiguration } from '@mpb/catalog-core'
import { LocalizedString } from '@mpb/shared'
import {
  Icon,
  type IconName,
  labelStyle,
  mutedText,
  Palette,
  rowBetween,
  sectionTitle,
  smallText,
  stackMd,
  stackXs,
} from '@mpb/ui-kit'
import { For, type JSX, Show } from 'solid-js'
import { PresetPrice } from './buy-box.tsx'
import type { DetailContext } from './context.ts'

type Section = { c: DetailContext }

const inlineIcon: JSX.CSSProperties = { 'flex-direction': 'row', 'align-items': 'center' }
const heading: JSX.CSSProperties = { ...sectionTitle, margin: '0' }

export function Description(props: Section): JSX.Element {
  const { c } = props
  const paragraphs = () => {
    const listing = c.listing()
    const { description } = c.cat()
    const texts = [
      listing ? LocalizedString.text(listing.detailedDescription, c.lang()) : '',
      description ? LocalizedString.text(description, c.lang()) : '',
    ]
    return [...new Set(texts)].filter(Boolean)
  }
  const bullet = (key: string) => (
    <li>
      <Icon name="Check" size={15} />
      <span>{c.t(key)}</span>
    </li>
  )
  return (
    <div class="mp-card">
      <h2 style={heading}>{c.t('detail-about-title')}</h2>
      <For each={paragraphs()}>
        {text => (
          <p style={{ 'font-size': '15px', 'line-height': '1.7', color: Palette.inkSecondary, margin: '0' }}>{text}</p>
        )}
      </For>
      <ul class="mp-pd-bullets">
        {bullet('detail-bullet-materials')}
        {bullet('detail-bullet-artwork')}
        {bullet('detail-bullet-imposition')}
      </ul>
    </div>
  )
}

export function PresetComparison(props: Section): JSX.Element {
  const { c } = props
  return (
    <div style={stackMd}>
      <div style={stackXs}>
        <h2 style={heading}>{c.t('detail-presets-title')}</h2>
        <p style={{ ...mutedText, margin: '0' }}>{c.t('detail-presets-subtitle')}</p>
      </div>
      <div class="mp-pd-compare">
        <For each={c.presets()}>{preset => <PresetCard c={c} preset={preset} />}</For>
      </div>
    </div>
  )
}

function PresetCard(props: Section & { preset: CategoryPreset }): JSX.Element {
  const { c } = props
  const active = () => c.activePreset()?.id === props.preset.id
  return (
    <div class={active() ? 'mp-pd-compare-card mp-pd-compare-card-active' : 'mp-pd-compare-card'}>
      <div style={stackXs}>
        <div style={rowBetween}>
          <h3 style={{ margin: '0', 'font-size': '16px', 'font-weight': '700', color: Palette.ink }}>
            {LocalizedString.text(props.preset.name, c.lang())}
          </h3>
          <Show when={active()}>
            <span style={{ ...inlineIcon, color: Palette.brand }}>
              <Icon name="CheckCircle" size={18} />
            </span>
          </Show>
        </div>
        <Show when={props.preset.description}>
          {text => <p style={{ ...smallText, margin: '0' }}>{LocalizedString.text(text(), c.lang())}</p>}
        </Show>
      </div>
      <PresetFacts c={c} preset={props.preset} />
      <div style={{ ...rowBetween, padding: '10px 0 0 0', 'border-top': `1px solid ${Palette.edge}` }}>
        <PresetPrice
          c={c}
          preset={props.preset}
          style={{ 'font-size': '18px', 'font-weight': '800', color: Palette.ink }}
          failedStyle={mutedText}
          width={88}
          height={20}
        />
        <button
          class={active() ? 'mp-btn mp-btn-secondary mp-btn-sm' : 'mp-btn mp-btn-ghost mp-btn-sm'}
          disabled={active()}
          onClick={() => c.props.selectedPreset.set(props.preset.id)}
        >
          {c.t(active() ? 'detail-selected' : 'detail-select')}
        </button>
      </div>
    </div>
  )
}

function PresetFacts(props: Section & { preset: CategoryPreset }): JSX.Element {
  const { c } = props
  const name = (entry: { name: LocalizedString } | undefined) => entry && LocalizedString.text(entry.name, c.lang())
  const facts = (): { icon: IconName; text: string }[] => {
    const catalog = c.catalog()
    const ofComponents = props.preset.components.flatMap(p => {
      const method = p.printingMethodId && name(catalog.printingMethods[p.printingMethodId])
      const ink = p.inkConfiguration && InkConfiguration.notation(p.inkConfiguration)
      const printing = [method, ink && method ? `(${ink})` : ink].filter(Boolean).join(' ')
      const finishes = p.finishes.flatMap(f => name(catalog.finishes[f.finishId]) ?? []).join(', ')
      return [
        { icon: 'Layers' as const, text: name(catalog.materials[p.materialId]) ?? '' },
        { icon: 'Printer' as const, text: printing },
        { icon: 'Sparkles' as const, text: finishes },
      ]
    })
    const summary = { icon: 'Ruler' as const, text: c.presetSummary(props.preset, c.quantityOf(props.preset)) }
    return [summary, ...ofComponents].filter(f => f.text)
  }
  return (
    <ul class="mp-pd-facts">
      <For each={facts()}>
        {fact => (
          <li>
            <span style={{ ...inlineIcon, color: Palette.inkMuted }}>
              <Icon name={fact.icon} size={14} />
            </span>
            <span>{fact.text}</span>
          </li>
        )}
      </For>
    </ul>
  )
}

export function Specs(props: Section): JSX.Element {
  const { c } = props
  const rows = (): { label: string; value: string }[] => {
    const catalog = c.catalog()
    const preset = c.activePreset()
    const enabled = <A extends { enabled: boolean }>(all: Readonly<Record<string, A>>, ids: readonly string[]) =>
      ids.flatMap(id => all[id] ?? []).filter(x => x.enabled)
    const methods = enabled(catalog.printingMethods, c.cat().allowedPrintingMethodIds)
      .map(m => LocalizedString.text(m.name, c.lang()))
      .sort()
    const bleed = preset?.defaultSpecs.bleed
    return [
      ...c.cat().components.map(component => {
        const materials = enabled(catalog.materials, component.allowedMaterialIds).length
        const finishes = enabled(catalog.finishes, component.allowedFinishIds).length
        return {
          label: LocalizedString.text(component.label, c.lang()),
          value: c.isCs()
            ? `${materials} materiálů · ${finishes} úprav`
            : `${materials} materials · ${finishes} finishes`,
        }
      }),
      ...(methods.length > 0 ? [{ label: c.t('detail-spec-printing'), value: methods.join(', ') }] : []),
      ...(preset
        ? [{ label: c.t('detail-starting-specs'), value: c.presetSummary(preset, preset.defaultSpecs.quantity) }]
        : []),
      ...(bleed ? [{ label: c.t('detail-spec-bleed'), value: `${bleed} mm` }] : []),
    ]
  }
  return (
    <div class="mp-card">
      <h2 style={heading}>{c.t('detail-specs-title')}</h2>
      <div style={{ 'flex-direction': 'column' }}>
        <For each={rows()}>
          {row => (
            <div class="mp-pd-spec-row">
              <span style={labelStyle}>
                <span>{row.label}</span>
              </span>
              <span style={{ 'font-size': '13px', color: Palette.ink, 'text-align': 'right' }}>{row.value}</span>
            </div>
          )}
        </For>
      </div>
    </div>
  )
}

export function HowItWorks(props: Section): JSX.Element {
  return (
    <div class="mp-card">
      <h2 style={heading}>{props.c.t('detail-how-title')}</h2>
      <ol class="mp-pd-steps">
        <For each={[1, 2, 3, 4]}>
          {n => (
            <li>
              <span class="mp-pd-step-num">{n}</span>
              <span style={{ 'font-size': '13px', color: Palette.inkSecondary, 'line-height': '1.45' }}>
                {props.c.t(`detail-how-${n}`)}
              </span>
            </li>
          )}
        </For>
      </ol>
    </div>
  )
}
