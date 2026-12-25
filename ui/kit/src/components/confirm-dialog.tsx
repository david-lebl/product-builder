import { type JSX, Show } from 'solid-js'
import { ref } from '../reactive/ref.ts'
import { run } from '../reactive/run.ts'
import { Palette } from '../theme/palette.ts'
import { labelStyle, rowBetween, stackXs } from '../theme/styles.ts'
import { Icon } from './icons.tsx'

export type DialogTone = 'Primary' | 'Amber' | 'Danger'

export type ConfirmDialogConfig = {
  title: string
  message: string
  confirmLabel: string
  cancelLabel: string
  tone?: DialogTone
  /** Set to ask for a free-text reason. */
  reasonLabel?: string
  reasonPlaceholder?: string
  reasonRequired?: boolean
  reasonErrorText?: string
  /** Called after the dialog closed, with the trimmed reason (absent when empty). */
  onConfirm: (reason?: string) => unknown
}

/** State of a confirmation dialog, opened from any action button and rendered once by `<ConfirmDialog>`. */
export class ConfirmDialogHandle {
  readonly config = ref<ConfirmDialogConfig | undefined>(undefined)
  readonly reason = ref('')
  readonly error = ref<string | undefined>(undefined)

  open(config: ConfirmDialogConfig): void {
    this.reason.set('')
    this.error.set(undefined)
    this.config.set(config)
  }

  close(): void {
    this.config.set(undefined)
    this.reason.set('')
    this.error.set(undefined)
  }

  /** Validates the reason, then closes the dialog and runs `onConfirm`. */
  confirm(): void {
    const config = this.config.peek()
    if (!config) return
    const reason = this.reason.peek().trim()
    if (config.reasonLabel !== undefined && config.reasonRequired && !reason) {
      this.error.set(config.reasonErrorText ?? 'Please provide a reason')
      return
    }
    this.close()
    run(() => config.onConfirm(reason || undefined))
  }
}

const confirmClass: Record<DialogTone, string> = {
  Danger: 'mp-btn mp-btn-danger',
  Amber: 'mp-btn mp-btn-secondary',
  Primary: 'mp-btn mp-btn-primary',
}
const amberButton: JSX.CSSProperties = {
  'background-color': Palette.amberSoft,
  color: Palette.amberInk,
  border: `1px solid ${Palette.amberBorder}`,
}

/** Confirmation modal with an optional or required reason text. */
export function ConfirmDialog(props: { handle: ConfirmDialogHandle }): JSX.Element {
  return (
    <Show when={props.handle.config()} keyed>
      {config => (
        <div class="mp-modal-backdrop">
          <div class="mp-modal">
            <div style={rowBetween}>
              <h3 style={{ margin: '0', 'font-size': '18px', 'font-weight': '800', color: Palette.ink }}>
                {config.title}
              </h3>
              <button class="mp-icon-btn mp-icon-btn-sm" aria-label="Close" onClick={() => props.handle.close()}>
                <Icon name="Close" size={16} />
              </button>
            </div>
            <p style={{ margin: '0', 'font-size': '14px', color: Palette.inkSecondary, 'line-height': '1.5' }}>
              {config.message}
            </p>
            <Show when={config.reasonLabel !== undefined}>
              <div style={stackXs}>
                <label style={labelStyle}>{config.reasonLabel}</label>
                <textarea
                  class="mp-input"
                  style={{ 'min-height': '84px' }}
                  value={props.handle.reason()}
                  placeholder={config.reasonPlaceholder ?? ''}
                  onInput={ev => {
                    props.handle.reason.set(ev.currentTarget.value)
                    props.handle.error.set(undefined)
                  }}
                />
                <Show when={props.handle.error()}>
                  <span style={{ 'font-size': '12px', 'font-weight': '600', color: Palette.roseInk }}>
                    {props.handle.error()}
                  </span>
                </Show>
              </div>
            </Show>
            <div style={{ 'flex-direction': 'row', 'justify-content': 'flex-end', gap: '10px', padding: '8px 0 0 0' }}>
              <button class="mp-btn mp-btn-secondary" onClick={() => props.handle.close()}>
                {config.cancelLabel}
              </button>
              <button
                class={confirmClass[config.tone ?? 'Primary']}
                style={config.tone === 'Amber' ? amberButton : {}}
                onClick={() => props.handle.confirm()}
              >
                {config.confirmLabel}
              </button>
            </div>
          </div>
        </div>
      )}
    </Show>
  )
}
