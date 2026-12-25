import { Icon, type IconName } from '@mpb/ui-kit'
import { type Component, For, type JSX, Show } from 'solid-js'
import { Dynamic } from 'solid-js/web'
import type { EditorController } from '../editor-controller.ts'
import type { LeftPanel } from '../editor-models.ts'
import { activeClass } from './editor-widgets.tsx'
import { CutPanel } from './panels/cut-panel.tsx'
import { ElementsPanel, PhotosPanel, TextPanel } from './panels/insert-panels.tsx'
import { BackgroundPanel, LayoutsPanel, TemplatesPanel } from './panels/page-panels.tsx'

type Tool = { icon: IconName; titleKey: string; panel: Component<{ ctrl: EditorController }> }

const tools: Record<LeftPanel, Tool> = {
  Templates: { icon: 'Layers', titleKey: 've-tab-templates', panel: TemplatesPanel },
  Text: { icon: 'FileText', titleKey: 've-tab-text', panel: TextPanel },
  Photos: { icon: 'Image', titleKey: 've-tab-photos', panel: PhotosPanel },
  Elements: { icon: 'Star', titleKey: 've-tab-elements', panel: ElementsPanel },
  Background: { icon: 'Palette', titleKey: 've-tab-background', panel: BackgroundPanel },
  Layouts: { icon: 'Grid', titleKey: 've-tab-layouts', panel: LayoutsPanel },
  Cut: { icon: 'Scissors', titleKey: 've-tab-cut', panel: CutPanel },
}

export function ToolRail(props: { ctrl: EditorController }): JSX.Element {
  return (
    <nav class="ve-rail" aria-label="Tools">
      <For each={Object.keys(tools) as LeftPanel[]}>
        {tool => {
          const active = () => props.ctrl.panel() === tool
          return (
            <button
              class={activeClass('ve-rail-btn', active())}
              aria-pressed={active()}
              onClick={() => props.ctrl.panel.set(active() ? undefined : tool)}
            >
              <Icon name={tools[tool].icon} size={20} />
              <span>{props.ctrl.i18n.t(tools[tool].titleKey)}</span>
            </button>
          )
        }}
      </For>
    </nav>
  )
}

/** The panel of the active tool. */
export function SidePanel(props: { ctrl: EditorController }): JSX.Element {
  return (
    <Show when={props.ctrl.panel()} keyed>
      {tool => (
        <section class="ve-panel">
          <div class="ve-panel-head">
            <h3 class="ve-panel-title">{props.ctrl.i18n.t(tools[tool].titleKey)}</h3>
            <button
              class="mp-icon-btn mp-icon-btn-sm ve-panel-close"
              aria-label="Close"
              onClick={() => props.ctrl.panel.set(undefined)}
            >
              <Icon name="Close" size={15} />
            </button>
          </div>
          <Dynamic component={tools[tool].panel} ctrl={props.ctrl} />
        </section>
      )}
    </Show>
  )
}
