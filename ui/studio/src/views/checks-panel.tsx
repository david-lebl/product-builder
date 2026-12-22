import { DesignDocument, type DesignIssue, DesignSvg, type IssueKind } from '@mpb/design-core'
import { absurd, type Language } from '@mpb/shared'
import { type AppI18n, Icon, IconLabel } from '@mpb/ui-kit'
import { createMemo, For, type JSX, Show } from 'solid-js'
import type { EditorController } from '../editor-controller.ts'
import { fmt, PanelSection } from './editor-widgets.tsx'

const MaxIssues = 30
const tones = { Error: 've-check-error', Warning: 've-check-warn', Info: 've-check-info' }

export function issueText(i18n: AppI18n<Language>, kind: IssueKind): string {
  switch (kind._tag) {
    case 'VeryLowResolution':
      return i18n.t('ve-issue-very-low-res', { dpi: kind.dpi })
    case 'LowResolution':
      return i18n.t('ve-issue-low-res', { dpi: kind.dpi })
    case 'EmptyPhotoSlot':
      return i18n.t('ve-issue-empty-slot')
    case 'OutsideSafeArea':
      return i18n.t('ve-issue-safe-area')
    case 'ExtendToBleed':
      return i18n.t('ve-issue-bleed')
    case 'InBindingZone':
      return i18n.t('ve-issue-binding')
    case 'TextTooSmall':
      return i18n.t('ve-issue-text-small', { size: fmt(kind.sizePt) })
    case 'EmptyText':
      return i18n.t('ve-issue-empty-text')
    case 'MissingImage':
      return i18n.t('ve-issue-missing-image')
    case 'NotUploaded':
      return i18n.t('ve-issue-not-uploaded')
    case 'EmptyCutPath':
      return i18n.t('ve-issue-empty-cut')
    case 'DisconnectedCutIslands':
      return i18n.t('ve-issue-cut-islands', { count: kind.count })
    case 'SharpCutCorners':
      return i18n.t('ve-issue-cut-sharp', { angle: kind.minAngleDeg })
    default:
      return absurd(kind)
  }
}

/** Live print checks; clicking one shows what it is about. */
export function ChecksPanel(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const issues = createMemo(ctrl.issues)
  const pageLabel = (issue: DesignIssue) => {
    const page = DesignDocument.page(ctrl.doc(), issue.pageId)
    return page ? DesignSvg.pageLabel(ctrl.doc(), page, ctrl.language()) : ''
  }
  const show = (issue: DesignIssue) => {
    ctrl.selectPage(issue.pageId)
    if (issue.elementId !== undefined) ctrl.select([issue.elementId])
    else ctrl.panel.set('Cut')
  }
  return (
    <PanelSection title={ctrl.i18n.t('ve-checks-title')}>
      <Show
        when={issues().length > 0}
        fallback={
          <div class="ve-check ve-check-ok">
            <IconLabel icon="CheckCircle">{ctrl.i18n.t('ve-checks-ok')}</IconLabel>
          </div>
        }
      >
        <div class="ve-stack ve-stack-tight">
          <For each={issues().slice(0, MaxIssues)}>
            {issue => (
              <button class={`ve-check ${tones[issue.severity]}`} onClick={() => show(issue)}>
                <Icon name={issue.severity === 'Error' ? 'XCircle' : 'AlertTriangle'} size={15} />
                <span class="ve-check-text">
                  <span>{issueText(ctrl.i18n, issue.kind)}</span>
                  <span class="ve-check-page">{` · ${pageLabel(issue)}`}</span>
                </span>
              </button>
            )}
          </For>
        </div>
      </Show>
    </PanelSection>
  )
}
