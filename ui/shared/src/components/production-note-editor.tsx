import type { Language } from '@mpb/shared'
import { type AppI18n, labelStyle, Palette, ref, rowBetween, rowSm, run, smallText, stackXs } from '@mpb/ui-kit'
import { type JSX, Match, Show, Switch } from 'solid-js'

/** The instructions box without any edit control. */
export function ProductionNoteBox(props: { note: string; i18n: AppI18n<Language>; action?: JSX.Element }): JSX.Element {
  return (
    <div
      class="mp-production-note"
      style={{
        ...stackXs,
        padding: '8px 10px',
        'border-radius': '8px',
        'background-color': Palette.surface,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <div style={rowBetween}>
        <span style={{ ...smallText, 'font-weight': '700' }}>{props.i18n.t('note-production-label')}</span>
        {props.action}
      </div>
      <span style={{ 'font-size': '13px', color: Palette.inkSecondary, 'white-space': 'pre-wrap' }}>{props.note}</span>
    </div>
  )
}

/** Edit state of the production notes of one view: at most one line (identified by a string key) is edited at a time. */
export class ProductionNoteHandle {
  readonly editingKey = ref<string | undefined>(undefined)
  readonly text = ref('')

  start(key: string, current?: string): void {
    this.text.set(current ?? '')
    this.editingKey.set(key)
  }

  cancel(): void {
    this.editingKey.set(undefined)
  }
}

/** Shows a line's customer production instructions and, while editable, lets the customer add / change / clear them
 * inline. Cart lines only use [[ProductionNoteBox]]: their instructions change with the rest of the line in the
 * configurator.
 */
export function ProductionNoteEditor(props: {
  handle: ProductionNoteHandle
  noteKey: string
  current: string | undefined
  editable: boolean
  i18n: AppI18n<Language>
  /** Receives the trimmed note (`undefined` when blank) and returns whether it was saved. */
  onSave: (note: string | undefined) => boolean | Promise<boolean>
}): JSX.Element {
  const save = async () => {
    if (await props.onSave(props.handle.text.peek().trim() || undefined)) props.handle.cancel()
  }
  const start = () => props.handle.start(props.noteKey, props.current)
  return (
    <Switch>
      <Match when={props.editable && props.handle.editingKey() === props.noteKey}>
        <div class="mp-production-note-editor" style={{ ...stackXs, width: '100%' }}>
          <label style={labelStyle}>{props.i18n.t('note-production-label')}</label>
          <textarea
            class="mp-input"
            style={{ 'min-height': '64px' }}
            placeholder={props.i18n.t('cfg-production-note-placeholder')}
            value={props.handle.text()}
            onInput={ev => props.handle.text.set(ev.currentTarget.value)}
          />
          <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
            <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(save)}>
              {props.i18n.t('note-production-save')}
            </button>
            <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => props.handle.cancel()}>
              {props.i18n.t('note-production-cancel')}
            </button>
          </div>
        </div>
      </Match>
      <Match when={props.current}>
        {note => (
          <ProductionNoteBox
            note={note()}
            i18n={props.i18n}
            action={
              <Show when={props.editable}>
                <button class="mp-btn mp-btn-ghost mp-btn-sm" style={{ padding: '2px 8px' }} onClick={start}>
                  {props.i18n.t('note-production-edit')}
                </button>
              </Show>
            }
          />
        )}
      </Match>
      <Match when={props.editable}>
        <button
          class="mp-btn mp-btn-ghost mp-btn-sm mp-production-note-add"
          style={{ 'align-self': 'flex-start' }}
          onClick={start}
        >
          {props.i18n.t('note-production-add')}
        </button>
      </Match>
    </Switch>
  )
}
