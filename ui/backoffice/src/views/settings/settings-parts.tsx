import { Palette, type Ref, rowBetween } from '@mpb/ui-kit'
import type { JSX } from 'solid-js'
import { Field } from '../manager-parts.tsx'

/** A labelled text input bound to `field`. */
export function TextField(props: {
  label: string
  field: Ref<string>
  placeholder?: string
  type?: 'text' | 'email'
}): JSX.Element {
  return (
    <Field label={props.label}>
      <input
        type={props.type ?? 'text'}
        class="mp-input"
        placeholder={props.placeholder ?? ''}
        value={props.field()}
        onInput={ev => props.field.set(ev.currentTarget.value)}
      />
    </Field>
  )
}

/** One configured record: its description on the left, its action on the right. */
export function SettingRow(props: { children: JSX.Element }): JSX.Element {
  return (
    <div
      style={{
        ...rowBetween,
        'flex-wrap': 'wrap',
        padding: '12px',
        'border-radius': '10px',
        'background-color': Palette.surfaceAlt,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      {props.children}
    </div>
  )
}

export function RowTitle(props: { children: JSX.Element }): JSX.Element {
  return <span style={{ 'font-weight': '700', color: Palette.ink }}>{props.children}</span>
}
