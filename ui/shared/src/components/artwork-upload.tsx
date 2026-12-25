import { absurd, type Case, type ComponentKey, type Dimension2D, type Language } from '@mpb/shared'
import { BrowserPickedFile, TransferProgress, type UploadIssue } from '@mpb/ui-files'
import { type AppI18n, Palette, run, smallText, stackXs } from '@mpb/ui-kit'
import { createRenderEffect, type JSX, Match, onCleanup, Show, Switch } from 'solid-js'
import type { UploadState, UploadZone } from '../files/file-uploads.ts'
import { demoDraftRgbFile, demoPrintReadyFile, FileDropRegistry, imageSrcFor } from './artwork-files.ts'
import { formatFileSize } from './formatting.ts'

/** Why an upload failed, translated. */
export function issueMessage(issue: UploadIssue, i18n: AppI18n<Language>): string {
  switch (issue._tag) {
    case 'Empty':
      return i18n.t('upload-error-empty')
    case 'UnsupportedFormat':
      return i18n.t('upload-error-format', {
        allowed: issue.allowed
          .map(f => f.toUpperCase())
          .sort()
          .join(', '),
      })
    case 'TooLarge':
      return i18n.t('upload-error-size', { max: formatFileSize(issue.max) })
    case 'Unsafe':
      return i18n.t('upload-error-unsafe')
    case 'Expired':
      return i18n.t('upload-error-expired')
    case 'Unreadable':
      return i18n.t('upload-error-unreadable')
    case 'TransferUnsupported':
      return i18n.t('upload-error-transfer')
    case 'UploadGone':
      return i18n.t('upload-error-gone')
    case 'Interrupted':
      return i18n.t('upload-error-interrupted')
    case 'WrongPurpose':
      return i18n.t('upload-error-purpose')
    case 'TooManyUploads':
      return i18n.t('upload-error-too-many', { max: issue.max })
    case 'TooManyRevisions':
      return i18n.t('upload-error-revisions', { max: issue.max })
    case 'Locked':
      return i18n.t('upload-error-locked')
    case 'SignInRequired':
      return i18n.t('upload-error-sign-in')
    case 'NotAllowed':
      return i18n.t('upload-error-not-allowed')
    case 'Refused':
      return i18n.t('upload-error-refused')
    case 'Failed':
      return i18n.t('upload-error-generic')
    default:
      return absurd(issue)
  }
}

/** Progress of a zone's upload: a determinate bar (`42 % · 21.0 MB / 50.0 MB`) with Cancel while bytes are sent, an
 * indeterminate "Checking file…" while the server verifies and attaches it, the reason when it failed.
 */
export function UploadStatus(props: { zone: UploadZone; i18n: AppI18n<Language> }): JSX.Element {
  const in_ = <Tag extends UploadState['_tag']>(tag: Tag) => {
    const state = props.zone.state()
    return state._tag === tag ? (state as Case<UploadState, Tag>) : undefined
  }
  const preview = () => {
    const file = props.zone.file()
    return file && BrowserPickedFile.isImage(file) && file.localPreviewUrl
      ? imageSrcFor(file.localPreviewUrl)
      : undefined
  }
  const name = () => props.zone.file()?.fileName ?? ''

  const status = (note: () => string, track: JSX.Element, action?: JSX.Element) => (
    <div class="mp-upload-status" role="status" aria-live="polite">
      <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '10px' }}>
        <Show when={preview()}>{url => <img src={url()} alt={name()} class="mp-upload-preview" />}</Show>
        <div style={{ 'flex-direction': 'column', gap: '4px', 'flex-grow': '1', 'min-width': '0' }}>
          <div
            style={{
              'flex-direction': 'row',
              'align-items': 'center',
              'justify-content': 'space-between',
              gap: '8px',
              'flex-wrap': 'wrap',
            }}
          >
            <span style={{ 'font-size': '12px', 'font-weight': '700', color: Palette.ink }}>{name()}</span>
            <span style={smallText}>{note()}</span>
          </div>
          {track}
        </div>
        {action}
      </div>
    </div>
  )

  return (
    <Switch>
      <Match when={in_('Uploading')}>
        {state => {
          const percent = () => TransferProgress.percent(state().progress)
          return status(
            () =>
              props.i18n.t('upload-progress', {
                percent: percent(),
                sent: formatFileSize(state().progress.sent),
                total: formatFileSize(state().progress.total),
              }),
            <div
              class="mp-upload-track"
              role="progressbar"
              aria-valuemin={0}
              aria-valuemax={100}
              aria-valuenow={percent()}
            >
              <div class="mp-upload-fill" style={{ width: `${percent()}%` }} />
            </div>,
            <button class="mp-btn mp-btn-ghost mp-btn-sm mp-upload-cancel" onClick={() => props.zone.cancel()}>
              {props.i18n.t('upload-cancel')}
            </button>,
          )
        }}
      </Match>
      <Match when={in_('Verifying')}>
        {status(
          () => props.i18n.t('upload-verifying'),
          <div class="mp-upload-track" role="progressbar" aria-busy="true">
            <div class="mp-upload-fill mp-upload-fill-indeterminate" />
          </div>,
        )}
      </Match>
      <Match when={in_('Failed')}>
        {state => (
          <div
            class="mp-artwork-upload-error"
            role="alert"
            style={{
              'flex-direction': 'row',
              'align-items': 'center',
              'justify-content': 'space-between',
              gap: '8px',
              padding: '6px 10px',
              'border-radius': '8px',
              'background-color': Palette.roseSoft,
              color: Palette.roseInk,
              border: `1px solid ${Palette.roseBorder}`,
              'font-size': '12px',
            }}
          >
            <span>{issueMessage(state().issue, props.i18n)}</span>
            <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => props.zone.cancel()}>
              {props.i18n.t('upload-dismiss')}
            </button>
          </div>
        )}
      </Match>
    </Switch>
  )
}

/** Interactive drag & drop + click-to-browse upload zone with its upload's progress and optional demo files. While
 * mounted and enabled it receives the files of `zoneId` from [[FileDropRegistry]].
 */
export function DropZone(props: {
  zoneId: string
  expectedTrim: Dimension2D
  componentKey: ComponentKey
  lang: Language
  upload: UploadZone
  i18n: AppI18n<Language>
  title?: string | undefined
  compact?: boolean
  /** Offer the sample files (default). */
  showDemoQuickAttach?: boolean
  disabled?: boolean
}): JSX.Element {
  createRenderEffect(() => {
    if (props.disabled) return
    const zoneId = props.zoneId
    const handler = (file: BrowserPickedFile) => props.upload.pick(file)
    FileDropRegistry.register(zoneId, handler)
    onCleanup(() => {
      // Another view may already show the same zone.
      if (FileDropRegistry.lookup(zoneId) === handler) FileDropRegistry.unregister(zoneId)
    })
  })

  const isCs = () => props.lang === 'Cs'
  const title = () =>
    props.title ??
    (isCs()
      ? 'Přetáhněte tisková data sem nebo klikněte pro výběr'
      : 'Drag & drop print artwork here, or click to browse')
  const pill: JSX.CSSProperties = { padding: '3px 9px', 'font-size': '11px' }

  return (
    <div style={{ ...stackXs, width: '100%' }}>
      <div
        class={props.compact ? 'mp-dropzone mp-dropzone-compact' : 'mp-dropzone'}
        data-mp-dropzone={props.zoneId}
        data-mp-dropzone-disabled={props.disabled ? 'true' : 'false'}
      >
        <div
          style={{
            'flex-direction': 'row',
            'align-items': 'center',
            gap: '10px',
            'justify-content': 'center',
            'flex-wrap': 'wrap',
          }}
        >
          <span
            style={{
              display: 'inline-flex',
              'align-items': 'center',
              'justify-content': 'center',
              width: props.compact ? '28px' : '36px',
              height: props.compact ? '28px' : '36px',
              'border-radius': '999px',
              'background-color': Palette.brandSoft,
              color: Palette.brand,
              'font-weight': '800',
              'font-size': props.compact ? '14px' : '16px',
            }}
          >
            ⬆
          </span>
          <div style={{ 'flex-direction': 'column', gap: '2px', 'text-align': 'left' }}>
            <span style={{ 'font-size': props.compact ? '12px' : '13px', 'font-weight': '700', color: Palette.ink }}>
              {title()}
            </span>
            <span style={{ 'font-size': '11px', color: Palette.inkMuted }}>
              {isCs()
                ? 'PDF, PNG, JPG, SVG, TIFF · min. 300 DPI, spadávka 3 mm, CMYK'
                : 'PDF, PNG, JPG, SVG, TIFF · 300 DPI, 3 mm bleed, CMYK recommended'}
            </span>
          </div>
        </div>
      </div>
      <UploadStatus zone={props.upload} i18n={props.i18n} />
      <Show when={props.showDemoQuickAttach !== false && !props.disabled}>
        <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '6px', 'align-items': 'center' }}>
          <span style={{ 'font-size': '11px', color: Palette.inkMuted }}>
            {isCs() ? 'Ukázkový soubor:' : 'Quick demo file:'}
          </span>
          <button
            class="mp-pill"
            style={pill}
            onClick={() => run(() => props.upload.pick(demoPrintReadyFile(props.componentKey, props.expectedTrim)))}
          >
            {isCs() ? '✓ Tiskové PDF (CMYK 300 DPI)' : '✓ Press-Ready PDF (CMYK 300 DPI)'}
          </button>
          <button
            class="mp-pill"
            style={pill}
            onClick={() => run(() => props.upload.pick(demoDraftRgbFile(props.componentKey, props.expectedTrim)))}
          >
            {isCs() ? '⚠ Náhled RGB (150 DPI)' : '⚠ RGB Draft (150 DPI)'}
          </button>
        </div>
      </Show>
    </div>
  )
}
