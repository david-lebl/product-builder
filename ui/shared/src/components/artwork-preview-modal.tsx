import { type ArtworkRevision, ArtworkSubmissionView, type CheckOutcome } from '@mpb/artwork-core'
import type { Language } from '@mpb/shared'
import type { BlobLinks } from '@mpb/ui-files'
import { Badge, type BadgeTone, Icon, Palette, ref, rowBetween, rowSm, rowWrap, smallText, stackXs } from '@mpb/ui-kit'
import { For, type JSX, Show } from 'solid-js'
import { imageSrcFor, previewImage } from './artwork-files.ts'
import { CopyLinkButton, DownloadButton } from './artwork-widgets.tsx'
import { ArtworkStatusBadge } from './domain-badges.tsx'
import { formatDimension, formatFileSize, formatInstant } from './formatting.ts'

export type PreviewModalState = {
  artwork: ArtworkSubmissionView
  selectedRevisionNumber: number
  contextTitle?: string | undefined
}

/** State of the artwork lightbox; `links` resolves the shown files' URLs. */
export class PreviewModalHandle {
  readonly state = ref<PreviewModalState | undefined>(undefined)
  readonly links: BlobLinks

  constructor(links: BlobLinks) {
    this.links = links
  }

  /** Shows `artwork`, at its latest revision unless one is given. */
  open(artwork: ArtworkSubmissionView, revisionNumber?: number, contextTitle?: string): void {
    const selectedRevisionNumber = revisionNumber ?? artwork.latestRevision.revisionNumber
    this.state.set({ artwork, selectedRevisionNumber, contextTitle })
  }

  selectRevision(revisionNumber: number): void {
    this.state.update(s => s && { ...s, selectedRevisionNumber: revisionNumber })
  }

  close(): void {
    this.state.set(undefined)
  }
}

const outcomeTones: Record<CheckOutcome['_tag'], BadgeTone> = { Passed: 'Emerald', Warning: 'Amber', Failed: 'Rose' }

const frameStyle: JSX.CSSProperties = {
  'border-radius': '8px',
  border: `1px solid ${Palette.edge}`,
  'background-color': 'white',
}

/** Lightbox of one artwork: revision switcher, preview, technical specs, preflight checks, download and copy link. */
export function PreviewModal(props: {
  handle: PreviewModalHandle
  lang: Language
  onCopiedLink: (url: string) => unknown
}): JSX.Element {
  return <Show when={props.handle.state()}>{state => <PreviewDialog {...props} state={state()} />}</Show>
}

function PreviewDialog(props: {
  handle: PreviewModalHandle
  state: PreviewModalState
  lang: Language
  onCopiedLink: (url: string) => unknown
}): JSX.Element {
  const isCs = () => props.lang === 'Cs'
  const links = () => props.handle.links
  const close = () => props.handle.close()
  const artwork = () => props.state.artwork
  const revisions = () => ArtworkSubmissionView.allRevisions(artwork())
  const rev = (): ArtworkRevision =>
    revisions().find(r => r.revisionNumber === props.state.selectedRevisionNumber) ?? artwork().latestRevision
  const original = () => rev().file.original
  const specs = () => rev().extractedSpecs
  const originalUrl = () => links().url(original().key)
  /** A PDF without a separate preview opens in the browser's PDF viewer. */
  const pdfUrl = () => {
    const url = original().format === 'pdf' && !rev().file.preview ? originalUrl() : undefined
    return url && imageSrcFor(url)
  }
  const subtitle = () => {
    const context = props.state.contextTitle === undefined ? '' : `${props.state.contextTitle} · `
    const { componentKey } = artwork()
    return `${context}${componentKey} · ${formatFileSize(original().size)} · ${formatInstant(rev().uploadedAt)}`
  }

  return (
    <div class="mp-backdrop" onClick={ev => ev.target === ev.currentTarget && close()}>
      <div class="mp-modal mp-art-preview-modal">
        <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
          <div style={{ ...stackXs, 'min-width': '0' }}>
            <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
              <h2 style={{ margin: '0', 'font-size': '17px', 'font-weight': '800', color: Palette.ink }}>
                {rev().file.fileName}
              </h2>
              <ArtworkStatusBadge status={artwork().status} lang={props.lang} />
              <Badge>{`rev ${rev().revisionNumber}/${artwork().revisionCount}`}</Badge>
            </div>
            <span style={smallText}>{subtitle()}</span>
          </div>
          <button class="mp-icon-btn mp-icon-btn-sm" aria-label="Close" onClick={close}>
            <Icon name="Close" size={16} />
          </button>
        </div>

        <Show when={revisions().length > 1}>
          <div style={rowWrap}>
            <span style={{ ...smallText, 'font-weight': '700' }}>{isCs() ? 'Revize:' : 'Revisions:'}</span>
            <For each={[...revisions()].reverse()}>
              {r => (
                <button
                  class={r.revisionNumber === rev().revisionNumber ? 'mp-pill-active' : 'mp-pill'}
                  style={{ padding: '3px 10px', 'font-size': '12px' }}
                  onClick={() => props.handle.selectRevision(r.revisionNumber)}
                >
                  {`v${r.revisionNumber} · ${r.file.fileName}`}
                </button>
              )}
            </For>
          </div>
        </Show>

        <div class="mp-art-preview-frame">
          <Show
            when={pdfUrl()}
            fallback={
              <img
                src={previewImage(rev(), links())}
                alt={rev().file.fileName}
                style={{ ...frameStyle, 'max-width': '100%', 'max-height': '440px' }}
              />
            }
          >
            {url => <iframe src={url()} style={{ ...frameStyle, width: '100%', height: '440px' }} />}
          </Show>
        </div>

        <div
          style={{
            'flex-direction': 'column',
            gap: '8px',
            padding: '12px',
            'border-radius': '10px',
            'background-color': Palette.surfaceAlt,
            border: `1px solid ${Palette.edge}`,
          }}
        >
          <div style={rowWrap}>
            <Badge>{`${specs().resolutionDpi} DPI`}</Badge>
            <Badge>{formatDimension(specs().trimSize)}</Badge>
            <Badge>{`${isCs() ? 'Spadávka' : 'Bleed'} ${specs().bleed} mm`}</Badge>
            <Badge tone="Brand">{specs().colorSpace}</Badge>
            <Badge>{`${specs().pageCount} ${isCs() ? 'str.' : 'p.'}`}</Badge>
            <Badge>{original().format.toUpperCase()}</Badge>
          </div>
          <Show when={rev().preflight}>
            {report => (
              <div style={stackXs}>
                <For each={report().checks}>
                  {check => (
                    <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
                      <Badge tone={outcomeTones[check.outcome._tag]}>{check.kind}</Badge>
                      <span style={{ 'font-size': '12px', color: Palette.inkSecondary }}>
                        {check.outcome._tag === 'Passed' ? 'OK' : check.outcome.detail}
                      </span>
                    </div>
                  )}
                </For>
              </div>
            )}
          </Show>
          <Show when={originalUrl()}>
            <div
              style={{
                'flex-direction': 'row',
                'align-items': 'center',
                gap: '8px',
                'flex-wrap': 'wrap',
                padding: '6px 0 0 0',
                'border-top': `1px solid ${Palette.edge}`,
              }}
            >
              <span style={{ ...smallText, 'font-weight': '700' }}>{isCs() ? 'URL souboru:' : 'Asset URL:'}</span>
              <code style={{ 'font-size': '11px', color: Palette.inkSecondary, 'font-family': 'monospace' }}>
                {originalUrl()}
              </code>
            </div>
          </Show>
        </div>

        <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
          <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
            <DownloadButton revision={rev()} links={links()} lang={props.lang} compact={false} />
            <CopyLinkButton
              revision={rev()}
              links={links()}
              lang={props.lang}
              onCopied={props.onCopiedLink}
              compact={false}
            />
          </div>
          <button class="mp-btn mp-btn-secondary" onClick={close}>
            {isCs() ? 'Zavřít' : 'Close'}
          </button>
        </div>
      </div>
    </div>
  )
}
