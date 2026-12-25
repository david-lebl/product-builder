import {
  type AlignMode,
  type CutShape,
  type CutSpec,
  DesignDocument,
  type DesignElement,
  DesignGeometry,
  DesignSvg,
  type LayerMove,
} from '@mpb/design-core'
import { absurd, type Case, type Language } from '@mpb/shared'
import type { IconName } from '@mpb/ui-kit'
import { createMemo, For, type JSX, Match, Show, Switch } from 'solid-js'
import type { EditorController } from '../editor-controller.ts'
import { ChecksPanel } from './checks-panel.tsx'
import {
  Field,
  fmt,
  IconToggle,
  NumberInput,
  PanelButton,
  PanelSection,
  Slider,
  ToolButton,
} from './editor-widgets.tsx'
import { CalendarInspector } from './inspectors/calendar-inspector.tsx'
import { ClipartInspector, ShapeInspector } from './inspectors/graphic-inspectors.tsx'
import { ImageInspector } from './inspectors/image-inspector.tsx'
import { TextInspector } from './inspectors/text-inspector.tsx'

/** Right-hand property inspector: the selected element(s), or the page & design when nothing is selected. */
export function InspectorView(props: { ctrl: EditorController }): JSX.Element {
  const selected = createMemo(() => props.ctrl.selectedElements())
  const single = () => (selected().length === 1 ? selected()[0] : undefined)
  /** With the kind, because undoing a template change may bring back another element under the same id. */
  const elementKey = () => {
    const element = single()
    return element && `${element.content._tag}/${element.id}`
  }
  return (
    <section class={selected().length === 0 ? 've-inspector' : 've-inspector ve-inspector-has-selection'}>
      <Switch fallback={<PageInspector ctrl={props.ctrl} />}>
        <Match when={single()}>
          {/* Keyed: a half-typed value must not end up in the element selected next. */}
          <Show when={elementKey()} keyed>
            {_key => <ElementInspector ctrl={props.ctrl} element={single()} />}
          </Show>
        </Match>
        <Match when={selected().length > 1}>
          <div class="ve-stack">
            <Header ctrl={props.ctrl} titleKey="ve-insp-multi" />
            <p class="ve-hint">{props.ctrl.i18n.t('ve-insp-multi-count', { count: selected().length })}</p>
            <Arrange ctrl={props.ctrl} />
          </div>
        </Match>
      </Switch>
    </section>
  )
}

function Header(props: { ctrl: EditorController; titleKey: string; element?: DesignElement }): JSX.Element {
  const ctrl = props.ctrl
  return (
    <div class="ve-inspector-head">
      <h3 class="ve-panel-title">{ctrl.i18n.t(props.titleKey)}</h3>
      <div class="ve-row ve-row-tight">
        <Show when={props.element}>
          {element => (
            <IconToggle
              icon={element().locked ? 'Lock' : 'Shield'}
              label={element().locked ? 'Unlock' : 'Lock'}
              active={element().locked}
              onClick={() => ctrl.updateSelected(e => ({ ...e, locked: !e.locked }))}
            />
          )}
        </Show>
        <ToolButton icon="Copy" label="Duplicate" onClick={() => ctrl.duplicateSelected()} />
        <ToolButton icon="Trash" label="Delete" onClick={() => ctrl.deleteSelected()} />
        <ToolButton icon="Close" label="Deselect" onClick={() => ctrl.clearSelection()} />
      </div>
    </div>
  )
}

const alignments: readonly (readonly [IconName, string, AlignMode])[] = [
  ['ChevronLeft', 'Align left', 'Left'],
  ['Minus', 'Align centre', 'CenterH'],
  ['ChevronRight', 'Align right', 'Right'],
  ['ChevronUp', 'Align top', 'Top'],
  ['Grid', 'Align middle', 'Middle'],
  ['ChevronDown', 'Align bottom', 'Bottom'],
]
const layerMoves: readonly (readonly [string, LayerMove])[] = [
  ['ve-insp-to-front', 'ToFront'],
  ['ve-insp-forward', 'Forward'],
  ['ve-insp-backward', 'Backward'],
  ['ve-insp-to-back', 'ToBack'],
]

function Arrange(props: { ctrl: EditorController }): JSX.Element {
  return (
    <PanelSection title={props.ctrl.i18n.t('ve-insp-arrange')}>
      <div class="ve-row ve-row-wrap">
        <For each={alignments}>
          {([icon, label, mode]) => (
            <ToolButton icon={icon} label={label} onClick={() => props.ctrl.alignSelected(mode)} />
          )}
        </For>
      </div>
      <div class="ve-row ve-row-wrap">
        <For each={layerMoves}>
          {([key, move]) => (
            <PanelButton label={props.ctrl.i18n.t(key)} onClick={() => props.ctrl.reorderSelected(move)} />
          )}
        </For>
      </div>
    </PanelSection>
  )
}

function Geometry(props: { ctrl: EditorController; element: DesignElement }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const frame = () => props.element.frame
  return (
    <PanelSection title={t('ve-insp-position')}>
      <div class="ve-grid2">
        <Field caption={t('ve-insp-x')}>
          <NumberInput current={frame().x} onCommit={x => ctrl.setSelectedPlacement({ x })} />
        </Field>
        <Field caption={t('ve-insp-y')}>
          <NumberInput current={frame().y} onCommit={y => ctrl.setSelectedPlacement({ y })} />
        </Field>
        <Field caption={t('ve-insp-w')}>
          <NumberInput current={frame().width} onCommit={width => ctrl.setSelectedPlacement({ width })} min={0.5} />
        </Field>
        <Field caption={t('ve-insp-h')}>
          <NumberInput current={frame().height} onCommit={height => ctrl.setSelectedPlacement({ height })} min={0.2} />
        </Field>
        <Field caption={t('ve-insp-rotation')}>
          <NumberInput
            current={frame().rotation}
            onCommit={v => ctrl.setSelectedPlacement({ rotation: DesignGeometry.normalizeAngle(v) })}
            step={1}
            min={-360}
            max={360}
          />
        </Field>
        <Field caption={t('ve-insp-opacity')}>
          <Slider
            current={props.element.opacity * 100}
            min={0}
            max={100}
            step={1}
            onSlide={v => ctrl.updateSelected(e => ({ ...e, opacity: v / 100 }), 'opacity')}
          />
        </Field>
      </div>
    </PanelSection>
  )
}

const titleKeys = {
  Text: 've-insp-text',
  Image: 've-insp-image',
  Shape: 've-insp-shape',
  Clipart: 've-insp-clipart',
  Calendar: 've-insp-calendar',
}

/** Inspector of one element, whose kind never changes. Follows `element` until it is deselected or gone. */
function ElementInspector(props: { ctrl: EditorController; element: DesignElement | undefined }): JSX.Element {
  // The last version stays readable while the view is being taken down.
  const element = createMemo<DesignElement>(last => props.element ?? last, props.element!)
  const content = () => element().content
  const kind = content()._tag
  const as = <K extends typeof kind>() => content() as Case<DesignElement['content'], K>
  const specific = (): JSX.Element => {
    switch (kind) {
      case 'Text':
        return <TextInspector ctrl={props.ctrl} elementId={element().id} content={as<'Text'>()} />
      case 'Image':
        return <ImageInspector ctrl={props.ctrl} frame={element().frame} content={as<'Image'>()} />
      case 'Shape':
        return <ShapeInspector ctrl={props.ctrl} content={as<'Shape'>()} />
      case 'Clipart':
        return <ClipartInspector ctrl={props.ctrl} content={as<'Clipart'>()} />
      case 'Calendar':
        return <CalendarInspector ctrl={props.ctrl} spec={as<'Calendar'>().spec} scope="Element" />
      default:
        return absurd(kind)
    }
  }
  return (
    <div class="ve-stack">
      <Header ctrl={props.ctrl} titleKey={titleKeys[kind]} element={element()} />
      <Show when={element().locked}>
        <p class="ve-hint">{props.ctrl.i18n.t('ve-insp-locked-hint')}</p>
      </Show>
      {specific()}
      <Geometry ctrl={props.ctrl} element={element()} />
      <Arrange ctrl={props.ctrl} />
    </div>
  )
}

// ── Page & design inspector ──────────────────────────────────────────────────

function PageInspector(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const format = () => ctrl.doc().format
  const calendar = () => {
    for (const { content } of DesignDocument.allElements(ctrl.doc()))
      if (content._tag === 'Calendar') return content.spec
    return undefined
  }
  return (
    <div class="ve-stack">
      <div class="ve-inspector-head">
        <h3 class="ve-panel-title">{DesignSvg.pageLabel(ctrl.doc(), ctrl.currentPage(), ctrl.language())}</h3>
      </div>
      <div class="ve-facts">
        <Fact label={t('ve-fact-format')} value={`${fmt(format().trimWidthMm)} × ${fmt(format().trimHeightMm)} mm`} />
        <Fact label={t('ve-fact-bleed')} value={`${fmt(format().bleedMm)} mm`} />
        <Fact label={t('ve-fact-safe')} value={`${fmt(format().safeMarginMm)} mm`} />
        <Show
          when={format().cut}
          fallback={<Fact label={t('ve-fact-pages')} value={String(ctrl.doc().pages.length)} />}
        >
          {cut => (
            <button class="ve-fact ve-fact-btn" onClick={() => ctrl.panel.set('Cut')}>
              <span class="ve-fact-label">{t('ve-fact-cut')}</span>
              <span class="ve-fact-value">{cutSummary(cut(), ctrl.language())}</span>
            </button>
          )}
        </Show>
      </div>
      <Legend ctrl={ctrl} cut={format().cut} />
      <Show when={calendar()}>
        {spec => (
          <PanelSection title={t('ve-cal-settings')}>
            <CalendarInspector ctrl={ctrl} spec={spec()} scope="Document" />
          </PanelSection>
        )}
      </Show>
      <ChecksPanel ctrl={ctrl} />
    </div>
  )
}

function Fact(props: { label: string; value: string }): JSX.Element {
  return (
    <div class="ve-fact">
      <span class="ve-fact-label">{props.label}</span>
      <span class="ve-fact-value">{props.value}</span>
    </div>
  )
}

/** What the guide lines on the canvas mean. */
function Legend(props: { ctrl: EditorController; cut: CutSpec | undefined }): JSX.Element {
  const entries = (): (readonly [swatch: string, key: string])[] => {
    switch (props.cut?.kind) {
      case undefined:
        return [
          ['ve-legend-bleed', 've-legend-bleed'],
          ['ve-legend-safe', 've-legend-safe'],
        ]
      case 'ThruCut':
        return [['ve-legend-bleed', 've-legend-cut']]
      case 'KissCut':
        return [
          ['ve-legend-kiss', 've-legend-kiss'],
          ['ve-legend-backing', 've-legend-backing'],
        ]
    }
  }
  return (
    <div class="ve-legend">
      <For each={entries()}>
        {([swatch, key]) => (
          <>
            <span class={`ve-legend-swatch ${swatch}`} />
            <span>{props.ctrl.i18n.t(key)}</span>
          </>
        )}
      </For>
    </div>
  )
}

function shapeName(shape: CutShape): readonly [en: string, cs: string] {
  switch (shape._tag) {
    case 'AutoContour':
      return ['Auto-contour', 'Auto-obrys']
    case 'Rectangle':
      return shape.cornerRadiusMm <= 0.1 ? ['Square', 'Čtverec'] : ['Rounded', 'Zaoblený']
    case 'Ellipse':
      return ['Circle', 'Kruh']
    case 'Pill':
      return ['Pill', 'Pilulka']
    case 'Polygon':
      return ['Polygon', 'Mnohoúhelník']
    case 'Star':
      return ['Star', 'Hvězda']
    case 'Heart':
      return ['Heart', 'Srdce']
    case 'Arch':
      return ['Arch', 'Oblouk']
    case 'ScallopedBadge':
      return ['Badge', 'Odznak']
    default:
      return absurd(shape)
  }
}

function cutSummary(spec: CutSpec, lang: Language): string {
  const kind = spec.kind === 'ThruCut' ? ['Die-cut', 'Výsek'] : ['Kiss-cut', 'Nářez']
  const i = lang === 'Cs' ? 1 : 0
  return `${kind[i]} · ${shapeName(spec.shape)[i]}`
}
