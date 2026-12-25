import { type JSX, Match, Show, Switch } from 'solid-js'
import type { EditorController } from './editor-controller.ts'
import { EditorView } from './views/editor-view.tsx'
import { HomeView } from './views/home-view.tsx'

/** Root of the Visual Editor: the home screen ("My designs" / templates) or the editing workspace. */
export function EditorApp(props: { ctrl: EditorController; embedded?: boolean }): JSX.Element {
  return (
    <div class={props.embedded ? 've-root ve-embedded' : 've-root'}>
      <Switch>
        <Match when={props.ctrl.screen() === 'Home'}>
          <HomeView ctrl={props.ctrl} />
        </Match>
        <Match when={props.ctrl.screen() === 'Editing'}>
          <EditorView ctrl={props.ctrl} />
        </Match>
      </Switch>
      <Show when={props.ctrl.toast.message()}>
        {key => (
          <div class="mp-toast ve-toast" role="status" aria-live="polite">
            <span>{props.ctrl.i18n.t(key())}</span>
            <button class="mp-icon-btn mp-icon-btn-sm" aria-label="Dismiss" onClick={() => props.ctrl.dismissToast()}>
              ×
            </button>
          </div>
        )}
      </Show>
    </div>
  )
}
