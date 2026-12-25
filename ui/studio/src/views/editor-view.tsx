import { type DesignPage, DesignPreflight, DesignPresets, DesignSvg, PagePolicy } from '@mpb/design-core'
import { LocalizedString } from '@mpb/shared'
import { Icon, IconLabel, run } from '@mpb/ui-kit'
import { createMemo, For, type JSX, Match, Show, Switch } from 'solid-js'
import type { EditorController } from '../editor-controller.ts'
import { EditorHost } from '../editor-models.ts'
import { CanvasView } from './canvas-view.tsx'
import { ChecksPanel } from './checks-panel.tsx'
import { activeClass, fmt, IconToggle, PageArt, ToolButton } from './editor-widgets.tsx'
import { InspectorView } from './inspector-view.tsx'
import { SidePanel, ToolRail } from './side-panels.tsx'

/** The editing workspace: top bar, tool rail + panel, canvas, inspector and page strip. */
export function EditorView(props: { ctrl: EditorController }): JSX.Element {
  return (
    <div class="ve-workspace">
      <TopBar ctrl={props.ctrl} />
      <div class="ve-body">
        <ToolRail ctrl={props.ctrl} />
        <SidePanel ctrl={props.ctrl} />
        <div class="ve-stage">
          <CanvasView ctrl={props.ctrl} />
          <PageStrip ctrl={props.ctrl} />
        </div>
        <InspectorView ctrl={props.ctrl} />
      </div>
      <Show when={props.ctrl.reviewOpen()}>
        <ReviewDialog ctrl={props.ctrl} />
      </Show>
    </div>
  )
}

/** A page cropped to its trim box, as it will look when printed. */
const trimmedPage = (ctrl: EditorController, page: DesignPage, prefix: string): string => {
  const urls = ctrl.assetUrls()
  return DesignSvg.renderPage(ctrl.doc(), page, {
    assetUrl: id => urls[id],
    idPrefix: `${prefix}-${page.id}`,
    clipToTrim: true,
  })
}

// ── Top bar ──────────────────────────────────────────────────────────────────

/** CSS pixels per millimetre: the zoom shown as 100 %. */
const PxPerMm = 3.7795

function TopBar(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const { i18n, host } = ctrl
  const format = () => {
    const { product, format } = ctrl.doc()
    const kind = LocalizedString.text(DesignPresets.kindLabel(product.kind), ctrl.language())
    return `${kind} · ${fmt(format.trimWidthMm)} × ${fmt(format.trimHeightMm)} mm`
  }
  return (
    <header class="ve-topbar">
      <button
        class="mp-btn mp-btn-ghost mp-btn-sm ve-back"
        onClick={() => run(() => (host.onClose ? ctrl.close() : ctrl.goHome()))}
      >
        <Icon name="ArrowLeft" size={16} />
        <span class="ve-hide-sm">{i18n.t(host.onClose ? 've-back-to-shop' : 've-my-designs')}</span>
      </button>
      <Show when={ctrl.session()}>
        {session => (
          <input
            class="ve-name-input"
            aria-label="Design name"
            value={session().name}
            onChange={e => {
              ctrl.rename(e.currentTarget.value)
              e.currentTarget.value = session().name
            }}
          />
        )}
      </Show>
      <SaveIndicator ctrl={ctrl} />
      <UploadIndicator ctrl={ctrl} />
      <span class="ve-format-chip ve-hide-md">{format()}</span>
      <div class="ve-topbar-spacer" />
      <div class="ve-row ve-row-tight">
        <ToolButton icon="ArrowLeft" label="Undo (Ctrl+Z)" onClick={() => ctrl.undo()} disabled={!ctrl.canUndo()} />
        <ToolButton
          icon="ArrowRight"
          label="Redo (Ctrl+Shift+Z)"
          onClick={() => ctrl.redo()}
          disabled={!ctrl.canRedo()}
        />
      </div>
      <div class="ve-zoom ve-hide-sm">
        <ToolButton icon="Minus" label="Zoom out" onClick={() => ctrl.zoomBy(1 / 1.2)} />
        <button
          class={ctrl.zoomMode() === 'Fit' ? 've-zoom-value ve-zoom-fit' : 've-zoom-value'}
          onClick={() => ctrl.applyFit()}
        >
          {`${Math.round((ctrl.zoom() / PxPerMm) * 100)} %`}
        </button>
        <ToolButton icon="Plus" label="Zoom in" onClick={() => ctrl.zoomBy(1.2)} />
      </div>
      <IconToggle
        icon="Ruler"
        label="Guides"
        active={ctrl.showGuides()}
        onClick={() => ctrl.showGuides.update(on => !on)}
      />
      <button class="mp-btn mp-btn-primary ve-done" onClick={() => run(() => ctrl.openReview())}>
        <IconLabel icon="Check">{i18n.t(host.onComplete ? EditorHost.completeLabelKey(host) : 've-preview')}</IconLabel>
      </button>
    </header>
  )
}

function SaveIndicator(props: { ctrl: EditorController }): JSX.Element {
  const status = () => props.ctrl.saveStatus()._tag
  const t = (key: string) => props.ctrl.i18n.t(key)
  return (
    <Switch>
      <Match when={status() === 'Dirty'}>
        <span class="ve-status ve-status-dirty ve-hide-sm">{t('ve-status-unsaved')}</span>
      </Match>
      <Match when={status() === 'Saving'}>
        <span class="ve-status ve-status-saving ve-hide-sm">{t('ve-status-saving')}</span>
      </Match>
      <Match when={status() === 'Saved'}>
        <span class="ve-status ve-status-saved ve-hide-sm">
          <IconLabel icon="Check" size={13}>
            {t('ve-status-saved')}
          </IconLabel>
        </span>
      </Match>
      <Match when={status() === 'Failed'}>
        <span class="ve-status ve-status-failed">{t('ve-status-failed')}</span>
      </Match>
    </Switch>
  )
}

function UploadIndicator(props: { ctrl: EditorController }): JSX.Element {
  const { i18n } = props.ctrl
  const uploading = () => {
    const status = props.ctrl.uploadStatus()
    return status._tag === 'Uploading' ? status : undefined
  }
  const failed = () => {
    const status = props.ctrl.uploadStatus()
    return status._tag === 'Failed' ? status : undefined
  }
  return (
    <Switch>
      <Match when={uploading()}>
        {status => (
          <span class="ve-status ve-status-saving ve-hide-sm">
            {i18n.t('ve-photos-uploading', { done: status().done, total: status().total })}
          </span>
        )}
      </Match>
      <Match when={props.ctrl.uploadStatus()._tag === 'Synced'}>
        <span class="ve-status ve-status-saved ve-hide-sm">
          <IconLabel icon="Check" size={13}>
            {i18n.t('ve-photos-synced')}
          </IconLabel>
        </span>
      </Match>
      <Match when={failed()}>
        {status => (
          <button class="ve-status ve-status-failed" onClick={() => run(() => props.ctrl.retryFailedAssetUploads())}>
            {i18n.t('ve-photos-failed', { count: status().failedCount })}
          </button>
        )}
      </Match>
    </Switch>
  )
}

// ── Page strip ───────────────────────────────────────────────────────────────

const ThumbHeight = 66

function PageStrip(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const policy = () => ctrl.doc().pagePolicy
  const canAdd = () => PagePolicy.canAdd(policy(), ctrl.doc().pages.length)
  const canRemove = () => PagePolicy.canRemove(policy(), ctrl.doc().pages.length)
  return (
    <div class="ve-pagestrip">
      <div class="ve-thumbs">
        <For each={ctrl.doc().pages}>{page => <Thumb ctrl={ctrl} page={page} />}</For>
      </div>
      <Show when={!PagePolicy.isFixed(policy())}>
        <div class="ve-page-actions">
          <ToolButton icon="Plus" label="Add page" onClick={() => ctrl.addPage()} disabled={!canAdd()} />
          <Show when={policy().step === 1}>
            <ToolButton icon="Copy" label="Duplicate page" onClick={() => ctrl.duplicatePage()} disabled={!canAdd()} />
            <ToolButton icon="ChevronLeft" label="Move page left" onClick={() => ctrl.movePage(-1)} />
            <ToolButton icon="ChevronRight" label="Move page right" onClick={() => ctrl.movePage(1)} />
          </Show>
          <ToolButton icon="Trash" label="Delete page" onClick={() => ctrl.removePage()} disabled={!canRemove()} />
        </div>
      </Show>
    </div>
  )
}

function Thumb(props: { ctrl: EditorController; page: DesignPage }): JSX.Element {
  const label = () => DesignSvg.pageLabel(props.ctrl.doc(), props.page, props.ctrl.language())
  const width = () => {
    const { trimWidthMm, trimHeightMm } = props.ctrl.doc().format
    return `${(ThumbHeight * trimWidthMm) / trimHeightMm}px`
  }
  const art = createMemo(() => trimmedPage(props.ctrl, props.page, 'th'))
  return (
    <button
      class={activeClass('ve-thumb', props.page.id === props.ctrl.pageId())}
      aria-label={label()}
      onClick={() => props.ctrl.selectPage(props.page.id)}
    >
      <div class="ve-art ve-thumb-art" style={{ width: width() }} innerHTML={art()} />
      <span class="ve-thumb-label">{label()}</span>
    </button>
  )
}

// ── Review ("proof") dialog ──────────────────────────────────────────────────

function ReviewDialog(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const { i18n, host } = ctrl
  const issues = createMemo(ctrl.issues)
  const hasErrors = () => DesignPreflight.errors(issues()).length > 0
  const isClean = () => !hasErrors() && DesignPreflight.warnings(issues()).length === 0
  const close = () => ctrl.reviewOpen.set(false)
  return (
    <div class="mp-modal-backdrop ve-review-backdrop">
      <div class="mp-modal ve-review" role="dialog" aria-modal="true">
        <div class="ve-review-head">
          <h2 class="ve-review-title">{i18n.t('ve-review-title')}</h2>
          <button class="mp-icon-btn mp-icon-btn-sm" aria-label="Close" onClick={close}>
            <Icon name="Close" size={16} />
          </button>
        </div>
        <p class="ve-hint">{i18n.t('ve-review-subtitle')}</p>
        <div class="ve-review-pages">
          <For each={ctrl.doc().pages}>
            {page => (
              <div class="ve-review-page">
                <PageArt svg={trimmedPage(ctrl, page, 'rv')} class="ve-review-art" />
                <span class="ve-thumb-label">{DesignSvg.pageLabel(ctrl.doc(), page, ctrl.language())}</span>
              </div>
            )}
          </For>
        </div>
        <Show when={isClean()} fallback={<ChecksPanel ctrl={ctrl} />}>
          <div class="ve-check ve-check-ok">
            <IconLabel icon="CheckCircle">{i18n.t('ve-checks-ok')}</IconLabel>
          </div>
        </Show>
        <p class="ve-hint">{i18n.t('ve-review-colour-note')}</p>
        <div class="ve-review-actions">
          <button class="mp-btn mp-btn-secondary" data-ve-download-preview="1">
            <IconLabel icon="Download" size={15}>
              {i18n.t('ve-review-download')}
            </IconLabel>
          </button>
          <div class="ve-topbar-spacer" />
          <button class="mp-btn mp-btn-secondary" onClick={close}>
            {i18n.t('ve-review-back')}
          </button>
          <Show when={host.onComplete}>
            <button class="mp-btn mp-btn-primary" onClick={() => run(() => ctrl.complete())}>
              <IconLabel icon="Check">
                {i18n.t(hasErrors() ? 've-review-confirm-anyway' : EditorHost.completeLabelKey(host))}
              </IconLabel>
            </button>
          </Show>
        </div>
      </div>
    </div>
  )
}
