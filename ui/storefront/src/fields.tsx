import type { Address } from '@mpb/shared'
import { labelStyle, Palette, type Ref, smallText } from '@mpb/ui-kit'
import type { JSX } from 'solid-js'

/** A labelled text input bound to `value`. */
export function TextField(props: {
  label: string
  value: Ref<string>
  placeholder: string
  type?: 'text' | 'email' | 'tel' | 'password'
}): JSX.Element {
  return (
    <div class="mp-field">
      <label style={labelStyle}>{props.label}</label>
      <input
        type={props.type}
        class="mp-input"
        value={props.value()}
        onInput={ev => props.value.set(ev.currentTarget.value)}
        placeholder={props.placeholder}
      />
    </div>
  )
}

/** A read-only heading / value pair. */
export function ProfileField(props: { title: string; children: JSX.Element }): JSX.Element {
  return (
    <div class="mp-field">
      <span style={{ ...smallText, 'font-weight': '700' }}>{props.title}</span>
      <span style={{ 'font-size': '14px', 'font-weight': '600', color: Palette.ink }}>{props.children}</span>
    </div>
  )
}

export const formatAddress = (a: Address): string => `${a.street}, ${a.postalCode} ${a.city}, ${a.countryCode}`
