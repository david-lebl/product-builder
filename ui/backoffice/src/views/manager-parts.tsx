import type { Language } from '@mpb/shared'
import { type AppI18n, labelStyle, mutedText, Palette, run, stackXs } from '@mpb/ui-kit'
import { For, type JSX, Show } from 'solid-js'

/** Building blocks shared by the catalog, pricing and customer managers. */

/** The UI language with inline EN/CS copy: `t.pick('Status', 'Stav')`. */
export type Texts = { lang: () => Language; isCs: () => boolean; pick: <A>(en: A, cs: A) => A }

export const textsOf = (i18n: AppI18n<Language>): Texts => {
  const isCs = () => i18n.language() === 'Cs'
  return { lang: () => i18n.language(), isCs, pick: (en, cs) => (isCs() ? cs : en) }
}

export function PageTitle(props: { title: JSX.Element; subtitle: JSX.Element }): JSX.Element {
  return (
    <div style={stackXs}>
      <h1 style={{ margin: '0', 'font-size': '24px', 'font-weight': '800', color: Palette.ink }}>{props.title}</h1>
      <p style={{ ...mutedText, margin: '0' }}>{props.subtitle}</p>
    </div>
  )
}

/** Head of a detail pane: title with its action on the right, a row of tags and an optional closing line. */
export function DetailHead(props: {
  title: JSX.Element
  action?: JSX.Element
  tags: JSX.Element
  children?: JSX.Element
}): JSX.Element {
  return (
    <div class="mp-detail-head">
      <div class="mp-detail-head-row">
        <h3 style={{ margin: '0', 'font-size': '17px', 'font-weight': '800', color: Palette.ink }}>{props.title}</h3>
        {props.action}
      </div>
      <div class="mp-detail-tags-row">{props.tags}</div>
      {props.children}
    </div>
  )
}

export function AmberHint(props: { children: JSX.Element }): JSX.Element {
  return (
    <div
      style={{
        padding: '8px 12px',
        'border-radius': '8px',
        'background-color': Palette.amberSoft,
        border: `1px solid ${Palette.amberBorder}`,
        'font-size': '12px',
        color: Palette.amberInk,
      }}
    >
      {props.children}
    </div>
  )
}

/** A labelled form control. */
export function Field(props: { label: JSX.Element; children: JSX.Element }): JSX.Element {
  return (
    <div class="mp-field">
      <label style={labelStyle}>{props.label}</label>
      {props.children}
    </div>
  )
}

export type SelectOption<V extends string = string> = { value: V; label: string }

/** A `<select>` following `value`. The option is marked `selected` (rather than setting `value` on the `<select>`,
 * which browsers ignore until the matching option exists), so it survives a change of the options.
 */
export function Select<V extends string>(props: {
  value: string
  options: readonly SelectOption<V>[]
  onChange: (value: V) => unknown
  /** Text of an additional first option for "nothing chosen" (value `''`). */
  placeholder?: string
}): JSX.Element {
  return (
    <select class="mp-input" onChange={ev => run(() => props.onChange(ev.currentTarget.value as V))}>
      <Show when={props.placeholder !== undefined}>
        <option value="" selected={props.value === ''}>
          {props.placeholder}
        </option>
      </Show>
      <For each={props.options}>
        {o => (
          <option value={o.value} selected={o.value === props.value}>
            {o.label}
          </option>
        )}
      </For>
    </select>
  )
}

/** Options whose labels are their values. */
export const plainOptions = <V extends string>(values: readonly V[]): SelectOption<V>[] =>
  values.map(value => ({ value, label: value }))
