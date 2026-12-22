import {
  DesignColor,
  DesignDocument,
  DesignGeometry,
  DesignPreflight,
  type ElementContent,
  type ImageCrop,
  type Placement,
  Stroke,
} from '@mpb/design-core'
import type { Case } from '@mpb/shared'
import { IconLabel } from '@mpb/ui-kit'
import { type JSX, Show } from 'solid-js'
import type { EditorController } from '../../editor-controller.ts'
import { ColorPicker, Field, PanelButton, PanelSection, SelectBox, Slider, TextToggle } from '../editor-widgets.tsx'

type Image = Case<ElementContent, 'Image'>

const filters = [
  ['Original', 'Original'],
  ['Grayscale', 'B&W'],
  ['Sepia', 'Sepia'],
] as const

const quality = (dpi: number): string =>
  dpi < DesignPreflight.MinDpi ? 'bad' : dpi < DesignPreflight.RecommendedDpi ? 'warn' : 'good'

export function ImageInspector(props: { ctrl: EditorController; frame: Placement; content: Image }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const crop = () => props.content.crop
  const change = (f: (image: Image) => Partial<Image>, coalesce: string) =>
    ctrl.updateSelectedContent(c => (c._tag === 'Image' ? { ...c, ...f(c) } : c), coalesce)
  const setCrop = (patch: Partial<ImageCrop>, coalesce: string) =>
    change(i => ({ crop: { ...i.crop, ...patch } }), coalesce)
  const setStroke = (patch: Partial<Stroke>, coalesce: string) =>
    change(i => ({ stroke: i.stroke && { ...i.stroke, ...patch } }), coalesce)

  const asset = () =>
    props.content.asset === undefined ? undefined : DesignDocument.asset(ctrl.doc(), props.content.asset)
  const Dpi = (p: { width: number; height: number }) => {
    const dpi = () => DesignGeometry.effectiveDpi(props.frame, crop(), p.width, p.height)
    return <span class={`ve-pill ve-pill-${quality(dpi())}`}>{`${dpi()} DPI`}</span>
  }
  const CropSlider = (p: { caption: string; field: 'zoom' | 'focusX' | 'focusY'; coalesce: string }) => {
    const zoom = p.field === 'zoom'
    return (
      <Field caption={t(p.caption)}>
        <Slider
          current={crop()[p.field] * 100}
          min={zoom ? 100 : 0}
          max={zoom ? 400 : 100}
          step={zoom ? 5 : 1}
          onSlide={v => setCrop({ [p.field]: v / 100 }, p.coalesce)}
        />
      </Field>
    )
  }
  return (
    <div class="ve-stack">
      <Show
        when={asset()}
        fallback={
          <div class="ve-callout">
            <p>{t('ve-insp-image-empty')}</p>
            <button class="mp-btn mp-btn-primary mp-btn-sm" data-ve-upload="true">
              <IconLabel icon="Upload" size={14}>
                {t('ve-photos-upload')}
              </IconLabel>
            </button>
          </div>
        }
      >
        {a => (
          <>
            <div class="ve-row ve-row-between">
              <span class="ve-file-name">{a().fileName}</span>
              <Dpi width={a().pixelWidth} height={a().pixelHeight} />
            </div>
            <div class="ve-stack">
              <div class="ve-row">
                <TextToggle
                  text="Fill"
                  label="Fill"
                  active={crop().fit === 'Cover'}
                  onClick={() => setCrop({ fit: 'Cover' }, 'fit')}
                />
                <TextToggle
                  text="Fit"
                  label="Fit"
                  active={crop().fit === 'Contain'}
                  onClick={() => setCrop({ fit: 'Contain' }, 'fit')}
                />
                <PanelButton
                  class="mp-btn mp-btn-ghost mp-btn-sm"
                  label={t('ve-insp-image-remove')}
                  onClick={() => change(() => ({ asset: undefined }), 'clear')}
                />
              </div>
              <CropSlider caption="ve-insp-zoom" field="zoom" coalesce="zoom" />
              <CropSlider caption="ve-insp-focus-x" field="focusX" coalesce="fx" />
              <CropSlider caption="ve-insp-focus-y" field="focusY" coalesce="fy" />
              <Field caption={t('ve-insp-filter')}>
                <SelectBox
                  options={filters}
                  current={props.content.filter}
                  onSelect={filter => change(() => ({ filter }), 'filter')}
                />
              </Field>
            </div>
          </>
        )}
      </Show>
      <Field caption={t('ve-insp-radius')}>
        <Slider
          current={props.content.cornerRadiusMm}
          min={0}
          max={30}
          step={0.5}
          onSlide={cornerRadiusMm => change(() => ({ cornerRadiusMm }), 'radius')}
        />
      </Field>
      <PanelSection title={t('ve-insp-border')}>
        <div class="ve-row">
          <TextToggle
            text="—"
            label="No border"
            active={!props.content.stroke}
            onClick={() => change(() => ({ stroke: undefined }), 'border')}
          />
          <TextToggle
            text="▢"
            label="Border"
            active={props.content.stroke !== undefined}
            onClick={() => change(i => ({ stroke: i.stroke ?? Stroke.make(DesignColor.White, 1.5) }), 'border')}
          />
        </div>
        <Show when={props.content.stroke}>
          {stroke => (
            <div class="ve-stack">
              <Field caption={t('ve-insp-border-width')}>
                <Slider
                  current={stroke().widthMm}
                  min={0.2}
                  max={8}
                  step={0.1}
                  onSlide={widthMm => setStroke({ widthMm }, 'bw')}
                />
              </Field>
              <ColorPicker current={stroke().color} onPick={color => setStroke({ color }, 'bc')} />
            </div>
          )}
        </Show>
      </PanelSection>
    </div>
  )
}
