import { type ElementContent, type ElementId, FontCatalog, FontFace, TextStyle } from '@mpb/design-core'
import type { Case } from '@mpb/shared'
import type { JSX } from 'solid-js'
import type { EditorController } from '../../editor-controller.ts'
import { ColorPicker, Field, NumberInput, PanelSection, SelectBox, Slider, TextToggle } from '../editor-widgets.tsx'

export const fontOptions = FontCatalog.all.map(f => [f.key, f.family] as const)

const verticalAlignments = [
  ['Top', '↑'],
  ['Middle', '↕'],
  ['Bottom', '↓'],
] as const

export function TextInspector(props: {
  ctrl: EditorController
  elementId: ElementId
  content: Case<ElementContent, 'Text'>
}): JSX.Element {
  const t = (key: string) => props.ctrl.i18n.t(key)
  const style = () => props.content.style
  const change = (f: (style: TextStyle) => Partial<TextStyle>, coalesce: string) =>
    props.ctrl.updateSelectedContent(
      c => (c._tag === 'Text' ? { ...c, style: { ...c.style, ...f(c.style) } } : c),
      coalesce,
    )
  const setText = (text: string) =>
    props.ctrl.updateSelectedContent(c => (c._tag === 'Text' ? { ...c, text } : c), `text-${props.elementId}`)
  const Align = (p: { text: string; label: string; value: TextStyle['align'] }) => (
    <TextToggle
      text={p.text}
      label={p.label}
      active={style().align === p.value}
      onClick={() => change(() => ({ align: p.value }), 'align')}
    />
  )
  return (
    <div class="ve-stack">
      <textarea
        class="mp-input ve-textarea"
        data-ve-text-input={props.elementId}
        value={props.content.text}
        onInput={e => setText(e.currentTarget.value)}
      />
      <Field caption={t('ve-insp-font')}>
        <SelectBox
          options={fontOptions}
          current={style().fontKey}
          onSelect={fontKey =>
            change(s => ({ fontKey, weight: FontFace.nearestWeight(FontCatalog.get(fontKey), s.weight) }), 'font')
          }
        />
      </Field>
      <div class="ve-grid2">
        <Field caption={t('ve-insp-size')}>
          <NumberInput
            current={style().sizePt}
            onCommit={sizePt => change(() => ({ sizePt }), 'size')}
            step={1}
            min={3}
            max={400}
          />
        </Field>
        <Field caption={t('ve-insp-line-height')}>
          <NumberInput
            current={style().lineHeight}
            onCommit={lineHeight => change(() => ({ lineHeight }), 'lh')}
            step={0.05}
            min={0.6}
            max={4}
            decimals={2}
          />
        </Field>
      </div>
      <div class="ve-row ve-row-wrap">
        <TextToggle
          text="B"
          label="Bold"
          active={TextStyle.bold(style())}
          onClick={() =>
            change(
              s => ({ weight: TextStyle.bold(s) ? 400 : FontFace.nearestWeight(FontCatalog.get(s.fontKey), 700) }),
              'bold',
            )
          }
          class="ve-tool-bold"
        />
        <TextToggle
          text="I"
          label="Italic"
          active={style().italic}
          onClick={() => change(s => ({ italic: !s.italic }), 'italic')}
          class="ve-tool-italic"
        />
        <TextToggle
          text="U"
          label="Underline"
          active={style().underline}
          onClick={() => change(s => ({ underline: !s.underline }), 'underline')}
          class="ve-tool-underline"
        />
        <TextToggle
          text="Aa"
          label="Uppercase"
          active={style().uppercase}
          onClick={() => change(s => ({ uppercase: !s.uppercase }), 'upper')}
        />
        <span class="ve-divider" />
        <Align text="⇤" label="Left" value="Left" />
        <Align text="↔" label="Centre" value="Center" />
        <Align text="⇥" label="Right" value="Right" />
        <Align text="☰" label="Justify" value="Justify" />
      </div>
      <Field caption={t('ve-insp-valign')}>
        <SelectBox
          options={verticalAlignments}
          current={style().verticalAlign}
          onSelect={verticalAlign => change(() => ({ verticalAlign }), 'valign')}
        />
      </Field>
      <Field caption={t('ve-insp-letter-spacing')}>
        <Slider
          current={style().letterSpacingEm * 100}
          min={-10}
          max={50}
          step={1}
          onSlide={v => change(() => ({ letterSpacingEm: v / 100 }), 'ls')}
        />
      </Field>
      <PanelSection title={t('ve-insp-color')}>
        <ColorPicker current={style().color} onPick={color => change(() => ({ color }), 'color')} />
      </PanelSection>
    </div>
  )
}
