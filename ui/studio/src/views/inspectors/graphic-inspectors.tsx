import { DesignColor, type ElementContent, Fill, Stroke } from '@mpb/design-core'
import type { Case } from '@mpb/shared'
import { type JSX, Show } from 'solid-js'
import type { EditorController } from '../../editor-controller.ts'
import { ColorPicker, Field, PanelSection, Slider, TextToggle } from '../editor-widgets.tsx'

type Shape = Case<ElementContent, 'Shape'>

/** The colour the picker shows for a fill (the first one of a gradient). */
const colorOf = (fill: Fill): DesignColor | undefined =>
  fill._tag === 'Solid' ? fill.color : fill._tag === 'Gradient' ? fill.from : undefined
const defaultStroke = Stroke.make(DesignColor.Ink, 0.5)

export function ShapeInspector(props: { ctrl: EditorController; content: Shape }): JSX.Element {
  const t = (key: string) => props.ctrl.i18n.t(key)
  const change = (f: (shape: Shape) => Partial<Shape>, coalesce: string) =>
    props.ctrl.updateSelectedContent(c => (c._tag === 'Shape' ? { ...c, ...f(c) } : c), coalesce)
  const setStroke = (patch: Partial<Stroke>, coalesce: string) =>
    change(s => ({ stroke: s.stroke && { ...s.stroke, ...patch } }), coalesce)
  return (
    <div class="ve-stack">
      <PanelSection title={t('ve-insp-fill')}>
        <div class="ve-row">
          <TextToggle
            text="∅"
            label="No fill"
            active={props.content.fill._tag === 'NoFill'}
            onClick={() => change(() => ({ fill: Fill.NoFill }), 'fill')}
          />
        </div>
        <ColorPicker
          current={colorOf(props.content.fill)}
          onPick={color => change(() => ({ fill: Fill.Solid(color) }), 'fill')}
        />
      </PanelSection>
      <PanelSection title={t('ve-insp-border')}>
        <div class="ve-row">
          <TextToggle
            text="—"
            label="No border"
            active={!props.content.stroke}
            onClick={() => change(() => ({ stroke: undefined }), 'stroke')}
          />
          <TextToggle
            text="▢"
            label="Border"
            active={props.content.stroke !== undefined}
            onClick={() => change(s => ({ stroke: s.stroke ?? defaultStroke }), 'stroke')}
          />
          <TextToggle
            text="┄"
            label="Dashed"
            active={props.content.stroke?.dash === 'Dashed'}
            onClick={() => change(s => ({ stroke: { ...(s.stroke ?? defaultStroke), dash: 'Dashed' } }), 'stroke')}
          />
        </div>
        <Show when={props.content.stroke}>
          {stroke => (
            <div class="ve-stack">
              <Field caption={t('ve-insp-border-width')}>
                <Slider
                  current={stroke().widthMm}
                  min={0.1}
                  max={6}
                  step={0.1}
                  onSlide={widthMm => setStroke({ widthMm }, 'sw')}
                />
              </Field>
              <ColorPicker current={stroke().color} onPick={color => setStroke({ color }, 'sc')} />
            </div>
          )}
        </Show>
      </PanelSection>
      <Show when={props.content.kind === 'Rectangle'}>
        <Field caption={t('ve-insp-radius')}>
          <Slider
            current={props.content.cornerRadiusMm}
            min={0}
            max={40}
            step={0.5}
            onSlide={cornerRadiusMm => change(() => ({ cornerRadiusMm }), 'radius')}
          />
        </Field>
      </Show>
    </div>
  )
}

export function ClipartInspector(props: {
  ctrl: EditorController
  content: Case<ElementContent, 'Clipart'>
}): JSX.Element {
  return (
    <PanelSection title={props.ctrl.i18n.t('ve-insp-color')}>
      <ColorPicker
        current={props.content.color}
        onPick={color =>
          props.ctrl.updateSelectedContent(c => (c._tag === 'Clipart' ? { ...c, color } : c), 'clip-color')
        }
      />
    </PanelSection>
  )
}
