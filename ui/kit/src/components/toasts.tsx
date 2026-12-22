import { type JSX, Show } from 'solid-js'
import { type Ref, ref } from '../reactive/ref.ts'
import { type Action, run } from '../reactive/run.ts'
import { Icon } from './icons.tsx'

/** Transient notification that dismisses itself after a timeout. A new message replaces the current one and restarts
 * the timeout, so an earlier timer never dismisses a newer notification.
 */
export class ToastState {
  static readonly defaultTimeout = 4000

  readonly message: Ref<string | undefined> = ref<string | undefined>(undefined)
  readonly #timeout: number
  #timer: ReturnType<typeof setTimeout> | undefined

  constructor(timeoutMs: number = ToastState.defaultTimeout) {
    this.#timeout = timeoutMs
  }

  show(message: string, timeoutMs: number = this.#timeout): void {
    clearTimeout(this.#timer)
    this.message.set(message)
    this.#timer = setTimeout(() => this.dismiss(), timeoutMs)
  }

  dismiss(): void {
    clearTimeout(this.#timer)
    this.message.set(undefined)
  }
}

/** Bottom-right toast with a success glyph and dismiss button. */
export function Toast(props: { message: string; onDismiss: Action; dismissLabel?: string }): JSX.Element {
  return (
    <div
      class="mp-toast"
      role="status"
      aria-live="polite"
      style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '10px' }}
    >
      <span style={{ color: '#34D399', 'flex-direction': 'row', 'align-items': 'center' }}>
        <Icon name="CheckCircle" size={18} />
      </span>
      <span style={{ 'flex-grow': '1', 'min-width': '0' }}>{props.message}</span>
      <button
        class="mp-icon-btn mp-icon-btn-sm mp-toast-close"
        aria-label={props.dismissLabel ?? 'Dismiss'}
        onClick={() => run(props.onDismiss)}
      >
        <Icon name="Close" size={15} />
      </button>
    </div>
  )
}

/** The current message of `state` as a `<Toast>`, or nothing. */
export function Toasts(props: { state: ToastState; dismissLabel?: string }): JSX.Element {
  return (
    <Show when={props.state.message()}>
      {message => (
        <Toast
          message={message()}
          onDismiss={() => props.state.dismiss()}
          {...(props.dismissLabel === undefined ? {} : { dismissLabel: props.dismissLabel })}
        />
      )}
    </Show>
  )
}
