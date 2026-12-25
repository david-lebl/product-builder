import {
  DesignColor,
  DesignFormat,
  DesignSvg,
  type DesignTemplate,
  DesignTemplates,
  Fill,
  type PageLayout,
  PageLayouts,
  type Rect,
} from '@mpb/design-core'
import { LocalizedString } from '@mpb/shared'
import { createMemo, For, type JSX, Show } from 'solid-js'
import type { EditorController } from '../../editor-controller.ts'
import { ColorPicker, PageArt, PanelButton, PanelSection } from '../editor-widgets.tsx'

// ── Templates ────────────────────────────────────────────────────────────────

export function TemplatesPanel(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const templates = createMemo(() => DesignTemplates.forKind(ctrl.doc().product.kind))
  const art = (template: DesignTemplate) => {
    const doc = DesignTemplates.instantiate(template, { language: ctrl.language(), year: 2027 })
    return DesignSvg.renderPage(doc, doc.pages[0]!, {
      assetUrl: () => undefined,
      idPrefix: `tp-${template.key}`,
      clipToTrim: true,
    })
  }
  return (
    <div class="ve-stack">
      <p class="ve-hint">{t('ve-templates-hint')}</p>
      <Show when={ctrl.confirmTemplate()}>
        {key => (
          <div class="ve-confirm">
            <p>{t('ve-templates-confirm')}</p>
            <div class="ve-row">
              <PanelButton
                class="mp-btn mp-btn-primary mp-btn-sm"
                label={t('ve-templates-apply')}
                onClick={() => ctrl.applyTemplate(key())}
              />
              <PanelButton label={t('ve-cancel')} onClick={() => ctrl.confirmTemplate.set(undefined)} />
            </div>
          </div>
        )}
      </Show>
      <Show when={templates().length > 0} fallback={<p class="ve-hint">{t('ve-templates-none')}</p>}>
        <div class="ve-template-grid">
          <For each={templates()}>
            {template => (
              <button class="ve-template-card" onClick={() => ctrl.confirmTemplate.set(template.key)}>
                <PageArt svg={art(template)} />
                <span class="ve-template-name">{LocalizedString.text(template.name, ctrl.language())}</span>
              </button>
            )}
          </For>
        </div>
      </Show>
    </div>
  )
}

// ── Background ───────────────────────────────────────────────────────────────

const gradients: readonly (readonly [from: string, to: string, angle: number])[] = [
  ['#1e1b4b', '#4f46e5', 35],
  ['#f97316', '#db2777', 120],
  ['#0284c7', '#14b8a6', 60],
  ['#fef3c7', '#fde68a', 90],
  ['#111827', '#374151', 90],
  ['#f5efe6', '#e7d8c2', 45],
]

export function BackgroundPanel(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const background = () => ctrl.currentPage().background
  const color = () => {
    const fill = background()
    return fill._tag === 'Solid' ? fill.color : undefined
  }
  return (
    <div class="ve-stack">
      <PanelSection title={t('ve-bg-color')}>
        <ColorPicker current={color()} onPick={c => ctrl.setBackground(Fill.Solid(c), false)} />
      </PanelSection>
      <PanelSection title={t('ve-bg-gradients')}>
        <div class="ve-gradient-grid">
          <For each={gradients}>
            {([from, to, angle]) => (
              <button
                class="ve-gradient-btn"
                aria-label={`${from} → ${to}`}
                style={{ background: `linear-gradient(to bottom right, ${from} 0%, ${to} 100%)` }}
                onClick={() =>
                  ctrl.setBackground(Fill.Gradient(DesignColor.unsafe(from), DesignColor.unsafe(to), angle), false)
                }
              />
            )}
          </For>
        </div>
      </PanelSection>
      <div class="ve-row">
        <PanelButton
          label={t('ve-bg-reset')}
          onClick={() => ctrl.setBackground(Fill.Solid(DesignColor.White), false)}
        />
        <PanelButton label={t('ve-bg-apply-all')} onClick={() => ctrl.setBackground(background(), true)} />
      </div>
    </div>
  )
}

// ── Layouts ──────────────────────────────────────────────────────────────────

const layouts: readonly (readonly [PageLayout, string])[] = [
  ['FullBleed', 've-layout-full'],
  ['Framed', 've-layout-framed'],
  ['TwoColumns', 've-layout-two-cols'],
  ['TwoRows', 've-layout-two-rows'],
  ['Grid4', 've-layout-grid4'],
  ['PhotoWithCaption', 've-layout-caption'],
]
const box = ({ x, y, width, height }: Rect) => ({ x, y, width, height })

export function LayoutsPanel(props: { ctrl: EditorController }): JSX.Element {
  const t = (key: string) => props.ctrl.i18n.t(key)
  const format = createMemo(() => props.ctrl.doc().format)
  const page = () => DesignFormat.bleedBox(format())
  return (
    <div class="ve-stack">
      <p class="ve-hint">{t('ve-layouts-hint')}</p>
      <div class="ve-layout-grid">
        <For each={layouts}>
          {([layout, key]) => (
            <button class="ve-layout-btn" aria-label={t(key)} onClick={() => props.ctrl.applyLayout(layout)}>
              <svg viewBox={`${page().x} ${page().y} ${page().width} ${page().height}`} class="ve-layout-glyph">
                <rect class="ve-layout-page" {...box(page())} />
                <For each={PageLayouts.slots(layout, format())}>
                  {slot => <rect class="ve-layout-slot" {...box(slot)} />}
                </For>
                <Show when={PageLayouts.caption(layout, format())}>
                  {caption => <rect class="ve-layout-caption" {...box(caption())} />}
                </Show>
              </svg>
              <span>{t(key)}</span>
            </button>
          )}
        </For>
      </div>
    </div>
  )
}
