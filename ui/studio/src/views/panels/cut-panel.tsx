import {
  type AutoContour,
  BorderFill,
  ContourSource,
  CutGeometry,
  CutShape,
  CutSpec,
  DesignColor,
  DesignPage,
  type ElementId,
  Rect,
} from '@mpb/design-core'
import { Icon, IconLabel, run } from '@mpb/ui-kit'
import { createMemo, type JSX, Match, Show, Switch } from 'solid-js'
import type { EditorController } from '../../editor-controller.ts'
import {
  ColorPicker,
  Field,
  fmt,
  PanelButton,
  PanelSection,
  SegButton,
  SelectBox,
  ValueSlider,
} from '../editor-widgets.tsx'

const mm = (v: number, decimals = 1): string => `${fmt(v, decimals)} mm`

/** `shape` when it is of kind `tag` (for `<Match>`). */
const shapeAs = <K extends CutShape['_tag']>(shape: CutShape, tag: K) =>
  shape._tag === tag ? (shape as Extract<CutShape, { _tag: K }>) : undefined

/** Die-cut, kiss-cut & auto-contour settings of the design. */
export function CutPanel(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const cut = createMemo(() => ctrl.doc().format.cut)
  return (
    <div class="ve-stack">
      <PanelSection title={t('ve-cut-mode')}>
        <div class="ve-seg">
          <SegButton label={t('ve-cut-none')} active={!cut()} onClick={() => ctrl.setCutSpec(undefined)} />
          <SegButton
            label={t('ve-cut-thru')}
            active={cut()?.kind === 'ThruCut'}
            onClick={() =>
              cut()
                ? ctrl.setCutKind('ThruCut')
                : ctrl.setCutSpec(CutSpec.make({ kind: 'ThruCut', shape: CutShape.Ellipse }))
            }
          />
          <SegButton
            label={t('ve-cut-kiss')}
            active={cut()?.kind === 'KissCut'}
            onClick={() =>
              cut()
                ? ctrl.setCutKind('KissCut')
                : ctrl.setCutSpec(CutSpec.make({ kind: 'KissCut', shape: CutShape.Rectangle(6) }))
            }
          />
        </div>
        <p class="ve-hint">
          {t(
            !cut()
              ? 've-cut-mode-hint-none'
              : cut()?.kind === 'ThruCut'
                ? 've-cut-mode-hint-thru'
                : 've-cut-mode-hint-kiss',
          )}
        </p>
        <Show when={cut()?.kind === 'KissCut' && cut()}>
          {spec => (
            <Field caption={t('ve-cut-backing')}>
              <ValueSlider
                current={spec().backingPaddingMm}
                min={0}
                max={15}
                step={0.5}
                label={mm(spec().backingPaddingMm)}
                onSlide={v => ctrl.setCutBackingPadding(v)}
              />
            </Field>
          )}
        </Show>
      </PanelSection>
      <Show when={cut()}>
        {spec => (
          <>
            <ShapeSection ctrl={ctrl} shape={spec().shape} />
            <BorderFillSection ctrl={ctrl} fill={spec().borderFill} />
            <PanelSection title={t('ve-cut-preview-section')}>
              <PanelButton
                class={
                  ctrl.previewCut()
                    ? 'mp-btn mp-btn-primary mp-btn-sm ve-toggle-row'
                    : 'mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row'
                }
                pressed={ctrl.previewCut()}
                onClick={() => ctrl.togglePreviewCut()}
                icon="Eye"
                iconSize={15}
                label={t(ctrl.previewCut() ? 've-cut-preview-off' : 've-cut-preview-on')}
              />
              <p class="ve-hint">{t('ve-cut-preview-hint')}</p>
            </PanelSection>
          </>
        )}
      </Show>
    </div>
  )
}

// ── Shape ────────────────────────────────────────────────────────────────────

type StandardShape = readonly [
  id: string,
  en: string,
  cs: string,
  matches: (shape: CutShape) => boolean,
  make: () => CutShape,
]
const isSquare = (s: CutShape) => s._tag === 'Rectangle' && s.cornerRadiusMm <= 0.1

const standardShapes: readonly StandardShape[] = [
  ['Circle', 'Circle / Ellipse', 'Kruh / elipsa', s => s._tag === 'Ellipse', () => CutShape.Ellipse],
  [
    'Rounded',
    'Rounded rectangle',
    'Zaoblený obdélník',
    s => s._tag === 'Rectangle' && !isSquare(s),
    () => CutShape.Rectangle(8),
  ],
  ['Square', 'Square / Rectangle', 'Čtverec / obdélník', isSquare, () => CutShape.Rectangle(0)],
  ['Pill', 'Pill', 'Pilulka', s => s._tag === 'Pill', () => CutShape.Pill],
  [
    'Polygon',
    'Polygon (Hexagon)',
    'Mnohoúhelník (šestiúhelník)',
    s => s._tag === 'Polygon',
    () => CutShape.Polygon(6, 2),
  ],
  ['Star', 'Star', 'Hvězda', s => s._tag === 'Star', () => CutShape.Star(5, 0.5)],
  ['Heart', 'Heart', 'Srdce', s => s._tag === 'Heart', () => CutShape.Heart],
  ['Arch', 'Arch', 'Oblouk', s => s._tag === 'Arch', () => CutShape.Arch],
  [
    'Badge',
    'Scalloped badge',
    'Vroubkovaný odznak',
    s => s._tag === 'ScallopedBadge',
    () => CutShape.ScallopedBadge(12),
  ],
]
/** Placeholder option shown while the contour is traced from the artwork. */
const CustomAuto = 'CustomAuto'

function ShapeSection(props: { ctrl: EditorController; shape: CutShape }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const isAuto = () => props.shape._tag === 'AutoContour'
  /** The selected photo, which can be the only source of the contour. */
  const selectedImage = (): ElementId | undefined =>
    ctrl.selection().find(id => {
      const content = DesignPage.element(ctrl.currentPage(), id)?.content
      return content?._tag === 'Image' && content.asset !== undefined
    })
  const options = () => {
    const cs = ctrl.language() === 'Cs'
    const auto = [CustomAuto, cs ? '— Vyberte standardní tvar —' : '— Choose standard shape —'] as const
    const shapes = standardShapes.map(([id, en, csName]) => [id, cs ? csName : en] as const)
    return isAuto() ? [auto, ...shapes] : shapes
  }
  const current = () => standardShapes.find(([, , , matches]) => matches(props.shape))?.[0] ?? CustomAuto
  const enableAuto = () => {
    const image = selectedImage()
    return ctrl.enableAutoContour(image === undefined ? ContourSource.WholePage : ContourSource.Element(image))
  }
  return (
    <PanelSection title={t('ve-cut-shape')}>
      {/* Auto-contour first: the primary sticker action. */}
      <button
        class={isAuto() ? 've-auto-cta ve-auto-cta-active' : 've-auto-cta'}
        aria-pressed={isAuto()}
        onClick={() => run(enableAuto)}
      >
        <span class="ve-auto-cta-icon">
          <Icon name="Sparkles" size={18} />
        </span>
        <div class="ve-auto-cta-text">
          <span class="ve-auto-cta-title">{t('ve-cut-shape-auto')}</span>
          <span class="ve-auto-cta-sub">{t('ve-cut-auto-short')}</span>
        </div>
      </button>
      <Field caption={t('ve-cut-standard-shape')}>
        <div class="ve-row ve-shape-select-row">
          <span class="ve-shape-preview-glyph">
            <Show when={!isAuto()} fallback={<Icon name="Scissors" size={18} />}>
              <ShapeGlyph shape={props.shape} />
            </Show>
          </span>
          <SelectBox
            options={options()}
            current={current()}
            onSelect={id => {
              const make = standardShapes.find(([shapeId]) => shapeId === id)?.[4]
              if (make) ctrl.setCutShape(make())
            }}
          />
        </div>
      </Field>
      <ShapeControls ctrl={ctrl} shape={props.shape} selectedImage={selectedImage()} />
    </PanelSection>
  )
}

function ShapeGlyph(props: { shape: CutShape }): JSX.Element {
  const d = () => CutGeometry.toSvgPathD(CutGeometry.shapePath(props.shape, Rect.make(4, 4, 32, 32)), 1)
  return (
    <svg viewBox="0 0 40 40" width="22" height="22">
      <path d={d()} fill="none" stroke="currentColor" stroke-width="2.4" />
    </svg>
  )
}

/** The parameters of the current shape. */
function ShapeControls(props: {
  ctrl: EditorController
  shape: CutShape
  selectedImage: ElementId | undefined
}): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  return (
    <Switch>
      <Match when={shapeAs(props.shape, 'Rectangle')}>
        {shape => (
          <Field caption={t('ve-cut-corner-radius')}>
            <ValueSlider
              current={shape().cornerRadiusMm}
              min={0}
              max={25}
              step={0.5}
              label={mm(shape().cornerRadiusMm)}
              onSlide={v => ctrl.setCutShape(CutShape.Rectangle(v))}
            />
          </Field>
        )}
      </Match>
      <Match when={shapeAs(props.shape, 'Polygon')}>
        {shape => (
          <div class="ve-stack-xs">
            <Field caption={t('ve-cut-sides')}>
              <ValueSlider
                current={shape().sides}
                min={3}
                max={12}
                step={1}
                label={String(shape().sides)}
                onSlide={v => ctrl.setCutShape(CutShape.Polygon(Math.trunc(v), shape().cornerRadiusMm))}
              />
            </Field>
            <Field caption={t('ve-cut-corner-radius')}>
              <ValueSlider
                current={shape().cornerRadiusMm}
                min={0}
                max={15}
                step={0.5}
                label={mm(shape().cornerRadiusMm)}
                onSlide={v => ctrl.setCutShape(CutShape.Polygon(shape().sides, v))}
              />
            </Field>
          </div>
        )}
      </Match>
      <Match when={shapeAs(props.shape, 'Star')}>
        {shape => (
          <div class="ve-stack-xs">
            <Field caption={t('ve-cut-star-points')}>
              <ValueSlider
                current={shape().points}
                min={4}
                max={12}
                step={1}
                label={String(shape().points)}
                onSlide={v => ctrl.setCutShape(CutShape.Star(Math.trunc(v), shape().innerRatio))}
              />
            </Field>
            <Field caption={t('ve-cut-star-inner')}>
              <ValueSlider
                current={shape().innerRatio}
                min={0.25}
                max={0.85}
                step={0.05}
                label={`${Math.round(shape().innerRatio * 100)}%`}
                onSlide={v => ctrl.setCutShape(CutShape.Star(shape().points, v))}
              />
            </Field>
          </div>
        )}
      </Match>
      <Match when={shapeAs(props.shape, 'ScallopedBadge')}>
        {shape => (
          <Field caption={t('ve-cut-scallops')}>
            <ValueSlider
              current={shape().scallops}
              min={8}
              max={24}
              step={2}
              label={String(shape().scallops)}
              onSlide={v => ctrl.setCutShape(CutShape.ScallopedBadge(Math.trunc(v)))}
            />
          </Field>
        )}
      </Match>
      <Match when={shapeAs(props.shape, 'AutoContour')}>
        {shape => <AutoContourControls ctrl={ctrl} contour={shape()} selectedImage={props.selectedImage} />}
      </Match>
    </Switch>
  )
}

// ── Auto-contour ─────────────────────────────────────────────────────────────

const toggleClass = (on: boolean) => `mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row${on ? ' ve-toggle-on' : ''}`

function AutoContourControls(props: {
  ctrl: EditorController
  contour: AutoContour
  selectedImage: ElementId | undefined
}): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const fromElement = () => props.contour.source._tag === 'Element'
  const setSource = (source: ContourSource) =>
    ctrl.updateAutoContour(contour => ({ ...contour, source }), { forceMask: true })
  const set = (patch: Partial<AutoContour>, coalesce: string) =>
    ctrl.updateAutoContour(contour => ({ ...contour, ...patch }), { coalesce })
  return (
    <div class="ve-stack-xs ve-auto-box">
      <div class="ve-seg">
        <SegButton
          label={t('ve-cut-auto-whole')}
          active={!fromElement()}
          onClick={() => setSource(ContourSource.WholePage)}
        />
        <SegButton
          label={t('ve-cut-auto-element')}
          active={fromElement()}
          disabled={props.selectedImage === undefined && !fromElement()}
          onClick={() => {
            const image = props.selectedImage
            return image === undefined ? undefined : setSource(ContourSource.Element(image))
          }}
        />
      </div>
      <Field caption={t('ve-cut-auto-offset')}>
        <ValueSlider
          current={props.contour.offsetMm}
          min={0}
          max={10}
          step={0.5}
          label={mm(props.contour.offsetMm)}
          onSlide={offsetMm => set({ offsetMm }, 'ac-offset')}
        />
      </Field>
      <Field caption={t('ve-cut-auto-bridge')}>
        <ValueSlider
          current={props.contour.bridgeGapsMm}
          min={0}
          max={8}
          step={0.5}
          label={mm(props.contour.bridgeGapsMm)}
          onSlide={bridgeGapsMm => set({ bridgeGapsMm }, 'ac-bridge')}
        />
      </Field>
      <Field caption={t('ve-cut-auto-smooth')}>
        <ValueSlider
          current={props.contour.smoothingMm}
          min={0.1}
          max={1.5}
          step={0.05}
          label={mm(props.contour.smoothingMm, 2)}
          onSlide={smoothingMm => set({ smoothingMm }, 'ac-smooth')}
        />
      </Field>
      <PanelButton
        class={toggleClass(props.contour.includeHoles)}
        icon={props.contour.includeHoles ? 'CheckCircle' : 'Plus'}
        iconSize={13}
        label={t('ve-cut-auto-holes')}
        onClick={() => ctrl.updateAutoContour(c => ({ ...c, includeHoles: !c.includeHoles }))}
      />
      <PanelButton
        class={toggleClass(ctrl.removeSolidBg())}
        icon={ctrl.removeSolidBg() ? 'CheckCircle' : 'Wand'}
        iconSize={13}
        label={t('ve-cut-auto-strip-bg')}
        onClick={() => ctrl.setRemoveSolidBg(!ctrl.removeSolidBg())}
      />
      <PanelButton icon="Refresh" label={t('ve-cut-auto-retrace')} onClick={() => ctrl.retraceAutoContour(true)} />
      <TraceStatus ctrl={ctrl} />
    </div>
  )
}

/** What the last trace found, with a one-click fix for the common problems. */
function TraceStatus(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const tag = () => ctrl.autoContourStatus()._tag
  const ready = () => {
    const status = ctrl.autoContourStatus()
    return status._tag === 'Ready' ? status : undefined
  }
  return (
    <Switch>
      <Match when={tag() === 'Tracing'}>
        <div class="ve-check ve-check-info">
          <span>{t('ve-cut-auto-status-tracing')}</span>
        </div>
      </Match>
      <Match when={tag() === 'NoArtwork'}>
        <div class="ve-check ve-check-warn">
          <span>{t('ve-cut-auto-status-empty')}</span>
        </div>
      </Match>
      <Match when={ready()?.hasTransparency === false}>
        <div class="ve-stack-xs">
          <div class="ve-check ve-check-info">
            <span>{t('ve-cut-auto-status-opaque')}</span>
          </div>
          <Show when={!ctrl.removeSolidBg()}>
            <PanelButton
              icon="Wand"
              iconSize={13}
              label={t('ve-cut-auto-strip-bg')}
              onClick={() => ctrl.setRemoveSolidBg(true)}
            />
          </Show>
        </div>
      </Match>
      <Match when={ready()?.islandCount === 1}>
        <div class="ve-check ve-check-ok">
          <IconLabel icon="CheckCircle" size={14}>
            {t('ve-cut-auto-status-ready')}
          </IconLabel>
        </div>
      </Match>
      <Match when={ready()}>
        {status => (
          <div class="ve-stack-xs">
            <div class="ve-check ve-check-warn">
              <IconLabel icon="AlertTriangle" size={14}>
                {ctrl.i18n.t('ve-cut-auto-status-islands', { count: status().islandCount })}
              </IconLabel>
            </div>
            <PanelButton
              icon="Plus"
              iconSize={13}
              label={t('ve-cut-auto-merge-btn')}
              onClick={() => ctrl.mergeAutoContourIslands()}
            />
          </div>
        )}
      </Match>
    </Switch>
  )
}

// ── Border fill ──────────────────────────────────────────────────────────────

const fillHints: Record<BorderFill['_tag'], string> = {
  Material: 've-cut-fill-hint-material',
  FullBleed: 've-cut-fill-hint-bleed',
  Solid: 've-cut-fill-hint-solid',
}

function BorderFillSection(props: { ctrl: EditorController; fill: BorderFill }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const color = () => (props.fill._tag === 'Solid' ? props.fill.color : undefined)
  return (
    <PanelSection title={t('ve-cut-border-fill')}>
      <div class="ve-seg">
        <SegButton
          label={t('ve-cut-fill-material')}
          active={props.fill._tag === 'Material'}
          onClick={() => ctrl.setCutBorderFill(BorderFill.Material)}
        />
        <SegButton
          label={t('ve-cut-fill-bleed')}
          active={props.fill._tag === 'FullBleed'}
          onClick={() => ctrl.setCutBorderFill(BorderFill.FullBleed)}
        />
        <SegButton
          label={t('ve-cut-fill-solid')}
          active={props.fill._tag === 'Solid'}
          onClick={() => ctrl.setCutBorderFill(BorderFill.Solid(DesignColor.White))}
        />
      </div>
      <p class="ve-hint">{t(fillHints[props.fill._tag])}</p>
      <Show when={color()}>
        {c => <ColorPicker current={c()} onPick={next => ctrl.setCutBorderFill(BorderFill.Solid(next))} />}
      </Show>
    </PanelSection>
  )
}
