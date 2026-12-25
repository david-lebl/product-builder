import { type Action, Icon, type IconName, Palette, rowSm, rowXs, run, smallText } from '@mpb/ui-kit'
import { createUniqueId, For, type JSX, Show } from 'solid-js'
import type { Texts } from '../manager-parts.tsx'

/** Form-field and card building blocks of the Customer Manager screens. */

export type FieldKind = 'text' | 'email' | 'tel' | 'number'

/** Labelled input with a required marker and an inline error message (or a hint). */
export function FormField(props: {
  label: string
  value: string
  onInput: (value: string) => unknown
  error?: string | undefined
  required?: boolean
  placeholder?: string
  kind?: FieldKind
  hint?: string
}): JSX.Element {
  const id = createUniqueId()
  return (
    <div class="mp-field">
      <label for={id} style={{ ...smallText, 'font-weight': '600', color: Palette.inkSecondary }}>
        {props.label}
        <Show when={props.required}>
          <span class="mp-field-required"> *</span>
        </Show>
      </label>
      <input
        id={id}
        type={props.kind ?? 'text'}
        class={props.error ? 'mp-input mp-input-invalid' : 'mp-input'}
        value={props.value}
        placeholder={props.placeholder ?? ''}
        aria-invalid={props.error !== undefined}
        onInput={ev => {
          const { value } = ev.currentTarget
          run(() => props.onInput(value))
        }}
      />
      <Show
        when={props.error}
        fallback={
          <Show when={props.hint}>
            <span style={smallText}>{props.hint}</span>
          </Show>
        }
      >
        <span class="mp-field-error">{props.error}</span>
      </Show>
    </div>
  )
}

/** Rose box listing the validation problems after a failed save. */
export function ErrorSummary(props: { errors: readonly string[]; t: Texts }): JSX.Element {
  return (
    <Show when={props.errors.length > 0}>
      <div class="mp-cust-error-box" role="alert">
        <div style={rowXs}>
          <Icon name="AlertTriangle" size={15} />
          <span style={{ 'font-weight': '700' }}>
            {props.t.pick('Please fix the highlighted fields:', 'Opravte prosím zvýrazněná pole:')}
          </span>
        </div>
        <ul style={{ margin: '0', padding: '0 0 0 18px' }}>
          <For each={[...new Set(props.errors)]}>{error => <li>{error}</li>}</For>
        </ul>
      </div>
    </Show>
  )
}

/** Titled card with an icon and a slot for its action buttons on the right. */
export function SectionCard(props: {
  icon: IconName
  title: string
  actions?: JSX.Element
  editing?: boolean
  children: JSX.Element
}): JSX.Element {
  return (
    <div class={props.editing ? 'mp-cust-card mp-cust-card-editing' : 'mp-cust-card'}>
      <div class="mp-cust-card-head">
        <div style={{ ...rowSm, 'min-width': '0' }}>
          <span class="mp-cust-card-icon">
            <Icon name={props.icon} size={15} />
          </span>
          <h3 style={{ margin: '0', 'font-size': '14px', 'font-weight': '800', color: Palette.ink }}>{props.title}</h3>
        </div>
        <div style={{ ...rowXs, 'flex-shrink': '0', 'flex-wrap': 'wrap' }}>{props.actions}</div>
      </div>
      {props.children}
    </div>
  )
}

/** Small button of a card (Edit, Add, Remove, Make primary, …). */
export function CardButton(props: { icon?: IconName; label: string; onClick: Action; tone?: string }): JSX.Element {
  return (
    <button
      class={`mp-btn ${props.tone ?? 'mp-btn-ghost'} mp-btn-sm mp-cust-card-btn`}
      onClick={() => run(props.onClick)}
    >
      <Show when={props.icon}>{icon => <Icon name={icon()} size={14} />}</Show>
      <span>{props.label}</span>
    </button>
  )
}

/** Save & Cancel row closing an inline form. */
export function FormActions(props: {
  saveLabel: string
  cancelLabel: string
  onSave: Action
  onCancel: Action
}): JSX.Element {
  return (
    <div class="mp-cust-form-actions">
      <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(props.onSave)}>
        <Icon name="Check" size={14} />
        <span>{props.saveLabel}</span>
      </button>
      <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => run(props.onCancel)}>
        {props.cancelLabel}
      </button>
    </div>
  )
}

export function InlineNote(props: { children: JSX.Element }): JSX.Element {
  return (
    <div class="mp-cust-inline-note">
      <Icon name="Info" size={14} />
      {props.children}
    </div>
  )
}

export function EmptyHint(props: { children: string }): JSX.Element {
  return <span class="mp-cust-empty">{props.children}</span>
}
