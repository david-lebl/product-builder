import { type ArtworkRevision, ArtworkSubmissionView, type CheckOutcome } from '@mpb/artwork-core'
import {
  AlertBanner,
  Badge,
  type BadgeTone,
  Icon,
  mutedText,
  Palette,
  rowBetween,
  rowSm,
  rowXs,
  run,
  sectionTitle,
  smallText,
  stackSm,
  stackXs,
} from '@mpb/ui-kit'
import {
  ArtworkStatusBadge,
  ArtworkThumbnail,
  CopyLinkButton,
  DownloadButton,
  DropZone,
  formatDimension,
  formatFileSize,
  formatInstant,
} from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { StaffArtworkSlot } from '../../state/index.ts'
import { ForKeyed } from '../view-helpers.tsx'
import { ManufacturingPdfPanel } from './manufacturing-pdf-panel.tsx'
import { type MissingArtwork, missingArtwork, type OrderDetailContext, productName } from './order-detail-context.ts'

const panel = (background: string, border: string = Palette.edge): JSX.CSSProperties => ({
  padding: '10px',
  'border-radius': '10px',
  'background-color': background,
  border: `1px solid ${border}`,
})
const outcomeTones: Record<CheckOutcome['_tag'], BadgeTone> = { Passed: 'Emerald', Warning: 'Amber', Failed: 'Rose' }

/** Artwork files of the order with their preflight results, staff review and prepress fixes, plus an upload slot for
 * every printed component that has no artwork yet.
 */
export function OrderArtwork(props: { ctx: OrderDetailContext }): JSX.Element {
  const { state, order, artworks, tr } = props.ctx
  const missing = () => missingArtwork(order(), artworks())
  return (
    <div style={stackSm}>
      <div style={rowBetween}>
        <h2 style={{ ...sectionTitle, margin: '0' }}>{state.i18n.t('adm-od-artwork-card')}</h2>
        <div style={rowXs}>
          <Badge>{artworks().length}</Badge>
          <Show when={missing().length > 0}>
            <Badge tone="Rose">{tr(`Missing: ${missing().length}`, `Chybí: ${missing().length}`)}</Badge>
          </Show>
        </div>
      </div>

      <Show
        when={artworks().length > 0}
        fallback={<p style={{ ...mutedText, margin: '0' }}>{state.i18n.t('adm-od-artwork-empty')}</p>}
      >
        <div style={stackSm}>
          <ForKeyed each={artworks()} by={artwork => artwork.id}>
            {artwork => <Artwork ctx={props.ctx} artwork={artwork()} />}
          </ForKeyed>
        </div>
      </Show>

      {/* Staff can attach artwork directly to any line */}
      <Show when={missing().length > 0 && state.canIntake()}>
        <div style={{ ...stackSm, padding: '10px 0 0 0', 'border-top': `1px solid ${Palette.edge}` }}>
          <ForKeyed each={missing()} by={m => `${m.lineIndex}-${m.component.key}`}>
            {slot => <MissingSlot ctx={props.ctx} slot={slot()} />}
          </ForKeyed>
        </div>
      </Show>
    </div>
  )
}

function MissingSlot(props: { ctx: OrderDetailContext; slot: MissingArtwork }): JSX.Element {
  const { state, order, lang, tr } = props.ctx
  const component = () => props.slot.component
  const lineName = () => `#${props.slot.lineIndex + 1} ${productName(props.slot.line, lang())}`
  return (
    <div style={{ ...stackXs, ...panel(Palette.surfaceAlt), padding: '12px' }}>
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.ink }}>
          {`${lineName()} · ${component().key}`}
        </span>
        <Badge tone="Rose">{state.i18n.t('adm-od-artwork-missing-badge')}</Badge>
      </div>
      <DropZone
        zoneId={`staff-missing-${order().id}-${props.slot.lineIndex}-${component().key}`}
        expectedTrim={component().finishedSize}
        componentKey={component().key}
        lang={lang()}
        i18n={state.i18n}
        upload={state.staffUploads.zone(
          StaffArtworkSlot.Line(order().id, props.slot.lineIndex, component().key, component().finishedSize),
        )}
        title={tr(
          `Upload artwork for ${lineName()} (${component().key})`,
          `Nahrát data pro ${lineName()} (${component().key})`,
        )}
        compact
        showDemoQuickAttach
      />
    </div>
  )
}

function Artwork(props: { ctx: OrderDetailContext; artwork: ArtworkSubmissionView }): JSX.Element {
  const { state, order, lang, tr, fixTarget, expandedRevisions } = props.ctx
  const { i18n } = state
  const artwork = () => props.artwork
  const rev = () => artwork().latestRevision
  const lineContext = () => {
    const { owner } = artwork()
    const line = owner._tag === 'OrderLineRef' ? order().lines[owner.lineIndex] : undefined
    return owner._tag === 'OrderLineRef' && line
      ? `#${owner.lineIndex + 1} ${productName(line, lang())}`
      : order().orderNumber
  }
  const preview = (revisionNumber?: number) =>
    state.artworkPreview.open(artwork(), revisionNumber, `${order().orderNumber} · ${lineContext()}`)
  const fixing = () => state.canIntake() && fixTarget() === artwork().id
  const showRevisions = () => expandedRevisions().includes(artwork().id)
  const statusNote = (): { tone: BadgeTone; title: string; text: string } | undefined => {
    const { status } = artwork()
    if (status._tag === 'ChangesRequested')
      return { tone: 'Amber', title: tr('Re-upload Feedback', 'Požadavek na opravu'), text: status.notes }
    if (status._tag === 'Rejected')
      return { tone: 'Rose', title: tr('Rejection Reason', 'Důvod zamítnutí'), text: status.reason }
    return undefined
  }
  return (
    <div
      style={{
        ...panel(Palette.surfaceAlt),
        'flex-direction': 'column',
        gap: '10px',
        padding: '14px',
        'border-radius': '12px',
      }}
    >
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div
          style={{
            'flex-direction': 'row',
            'align-items': 'center',
            gap: '12px',
            'min-width': '0',
            'flex-grow': '1',
          }}
        >
          <ArtworkThumbnail revision={rev()} links={state.blobLinks} sizePx={56} onClick={() => preview()} />
          <div style={{ ...stackXs, 'min-width': '0' }}>
            <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
              <span style={{ 'font-weight': '700', 'font-size': '14px', color: Palette.ink }}>
                {`${rev().file.fileName} (v${rev().revisionNumber})`}
              </span>
              <ArtworkStatusBadge status={artwork().status} lang={lang()} />
              <Show when={artwork().source._tag === 'DesignStudio'}>
                <Badge tone="Brand">{i18n.t('adm-od-design-badge')}</Badge>
              </Show>
            </div>
            <span style={smallText}>
              {`${lineContext()} · ${artwork().componentKey} · ${formatFileSize(rev().file.original.size)} · ${formatInstant(rev().uploadedAt)}`}
            </span>
            <Specs revision={rev()} bleedLabel={tr('bleed', 'spad.')} />
          </div>
        </div>
        <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
          <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => preview()}>
            {i18n.t('adm-od-artwork-preview')}
          </button>
          <DownloadButton revision={rev()} links={state.blobLinks} lang={lang()} />
          <CopyLinkButton
            revision={rev()}
            links={state.blobLinks}
            lang={lang()}
            onCopied={() => state.notifyLinkCopied()}
          />
        </div>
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

      <Show when={statusNote()}>
        {note => <AlertBanner tone={note().tone} title={<span>{note().title}</span>} lines={[note().text]} />}
      </Show>

      <Show when={artwork().source._tag === 'DesignStudio'}>
        <ManufacturingPdfPanel ctx={props.ctx} artwork={artwork()} />
      </Show>

      <ReviewActions ctx={props.ctx} artwork={artwork()} fixing={fixing()} showRevisions={showRevisions()} />

      <Show when={fixing()}>
        <div style={panel(Palette.surface, Palette.brandBorder)}>
          <DropZone
            zoneId={`staff-fix-${order().id}-${artwork().id}`}
            expectedTrim={rev().extractedSpecs.trimSize}
            componentKey={artwork().componentKey}
            lang={lang()}
            i18n={i18n}
            upload={state.staffUploads.zone(
              StaffArtworkSlot.Revision(order().id, artwork().id, rev().extractedSpecs.trimSize),
            )}
            title={tr(
              'Drop prepress-fixed artwork file (uploads as new revision)',
              'Přetáhněte opravený tiskový soubor (nová revize)',
            )}
            compact
            showDemoQuickAttach
          />
        </div>
      </Show>

      <Show when={showRevisions()}>
        <div style={{ ...panel(Palette.surface), 'flex-direction': 'column', gap: '6px' }}>
          <For each={[...ArtworkSubmissionView.allRevisions(artwork())].reverse()}>
            {r => (
              <div
                style={{
                  ...rowBetween,
                  'flex-wrap': 'wrap',
                  padding: '6px 8px',
                  'border-radius': '8px',
                  'background-color': Palette.surfaceAlt,
                }}
              >
                <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
                  <Badge
                    tone={r.revisionNumber === rev().revisionNumber ? 'Brand' : 'Neutral'}
                  >{`v${r.revisionNumber}`}</Badge>
                  <span style={{ 'font-size': '12px', 'font-weight': '600', color: Palette.ink }}>
                    {r.file.fileName}
                  </span>
                  <span style={smallText}>
                    {`${formatFileSize(r.file.original.size)} · ${formatInstant(r.uploadedAt)}`}
                  </span>
                </div>
                <div style={rowXs}>
                  <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => preview(r.revisionNumber)}>
                    {i18n.t('adm-od-artwork-preview')}
                  </button>
                  <DownloadButton revision={r} links={state.blobLinks} lang={lang()} />
                </div>
              </div>
            )}
          </For>
        </div>
      </Show>
    </div>
  )
}

function Specs(props: { revision: ArtworkRevision; bleedLabel: string }): JSX.Element {
  const specs = () => props.revision.extractedSpecs
  return (
    <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
      <Badge>{`${specs().resolutionDpi} DPI`}</Badge>
      <Badge>{formatDimension(specs().trimSize)}</Badge>
      <Badge tone="Brand">{specs().colorSpace}</Badge>
      <Badge>{`${specs().bleed} mm ${props.bleedLabel}`}</Badge>
      <Badge>{`${specs().pageCount}p`}</Badge>
    </div>
  )
}

/** Staff review, prepress utilities and the revision history toggle of one artwork. */
function ReviewActions(props: {
  ctx: OrderDetailContext
  artwork: ArtworkSubmissionView
  fixing: boolean
  showRevisions: boolean
}): JSX.Element {
  const { state, order, dialogs, fixTarget, expandedRevisions } = props.ctx
  const { i18n } = state
  const id = () => props.artwork.id
  const hasIssues = () => props.artwork.latestRevision.preflight?.checks.some(c => c.outcome._tag !== 'Passed') ?? false
  const toggleRevisions = () =>
    expandedRevisions.update(open => (open.includes(id()) ? open.filter(x => x !== id()) : [...open, id()]))
  return (
    <div class="mp-action-bar">
      <Show when={!hasIssues()}>
        <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => dialogs.approveArtwork(order(), props.artwork)}>
          {i18n.t('adm-od-artwork-approve')}
        </button>
      </Show>
      <button
        class="mp-btn mp-btn-secondary mp-btn-sm"
        style={
          hasIssues()
            ? {
                'background-color': Palette.amberSoft,
                color: Palette.amberInk,
                border: `1px solid ${Palette.amberBorder}`,
              }
            : {}
        }
        onClick={() => dialogs.overrideArtwork(order(), props.artwork)}
      >
        {i18n.t('adm-od-artwork-override')}
      </button>
      <button
        class="mp-btn mp-btn-secondary mp-btn-sm"
        onClick={() => dialogs.requestArtworkChanges(order(), props.artwork)}
      >
        {i18n.t('adm-od-artwork-request-changes')}
      </button>
      <button class="mp-btn mp-btn-danger mp-btn-sm" onClick={() => dialogs.rejectArtwork(order(), props.artwork)}>
        {i18n.t('adm-od-artwork-reject')}
      </button>
      <Show when={state.canIntake()}>
        <button
          class="mp-btn mp-btn-ghost mp-btn-sm"
          onClick={() => run(() => state.rerunArtworkPreflight(order().id, id()))}
        >
          {i18n.t('adm-od-artwork-rerun-preflight')}
        </button>
        <button
          class={props.fixing ? 'mp-btn mp-btn-primary mp-btn-sm' : 'mp-btn mp-btn-ghost mp-btn-sm'}
          onClick={() => fixTarget.set(props.fixing ? undefined : id())}
        >
          {i18n.t('adm-od-artwork-upload-fix')}
        </button>
      </Show>
      <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={toggleRevisions}>
        <Icon name={props.showRevisions ? 'ChevronDown' : 'ChevronRight'} size={15} />
        <span>
          {i18n.t('adm-od-artwork-revisions', { count: ArtworkSubmissionView.allRevisions(props.artwork).length })}
        </span>
      </button>
    </div>
  )
}
