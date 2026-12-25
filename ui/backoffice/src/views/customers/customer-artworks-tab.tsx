import type { CustomerArtworkEntry } from '@mpb/backoffice-api'
import { LocalizedString } from '@mpb/shared'
import { Badge, mutedText, Palette, rowBetween, rowMd, rowXs, run, smallText, stackSm, stackXs } from '@mpb/ui-kit'
import {
  ArtworkStatusBadge,
  ArtworkThumbnail,
  CopyLinkButton,
  DownloadButton,
  formatFileSize,
  formatInstant,
} from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { AdminRoute, type BackofficeState } from '../../state/index.ts'
import { textsOf } from '../manager-parts.tsx'

/** Print files of all the customer's orders, with preview, download and a link to the order. */
export function CustomerArtworksTab(props: {
  state: BackofficeState
  artworks: readonly CustomerArtworkEntry[]
}): JSX.Element {
  return (
    <Show
      when={props.artworks.length > 0}
      fallback={<p style={{ ...mutedText, margin: '0' }}>{props.state.i18n.t('adm-cust-artworks-empty')}</p>}
    >
      <div style={stackSm}>
        <For each={props.artworks}>{entry => <ArtworkCard state={props.state} entry={entry} />}</For>
      </div>
    </Show>
  )
}

function ArtworkCard(props: { state: BackofficeState; entry: CustomerArtworkEntry }): JSX.Element {
  const { entry, state } = props
  const t = textsOf(state.i18n)
  const { artwork } = entry
  const revision = artwork.latestRevision
  const { extractedSpecs: specs, file } = revision
  const product = () => LocalizedString.text(entry.productName, t.lang())
  const preview = () => state.artworkPreview.open(artwork, undefined, `${entry.orderNumber} · ${product()}`)
  return (
    <div class="mp-cust-card">
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div style={{ ...rowMd, 'min-width': '0', 'flex-grow': '1' }}>
          <ArtworkThumbnail revision={revision} links={state.blobLinks} sizePx={52} onClick={preview} />
          <div style={{ ...stackXs, 'min-width': '0' }}>
            <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
              <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.ink }}>{file.fileName}</span>
              <ArtworkStatusBadge status={artwork.status} lang={t.lang()} />
              <Badge>{`v${artwork.revisionCount}`}</Badge>
            </div>
            <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
              <button
                class="mp-btn mp-btn-ghost mp-btn-sm"
                style={{ padding: '1px 6px', color: Palette.brand, 'font-weight': '700' }}
                onClick={() => run(() => state.navigate(AdminRoute.OrderDetail(entry.orderId)))}
              >
                {entry.orderNumber}
              </button>
              <span style={{ ...smallText, 'font-weight': '600', color: Palette.inkSecondary }}>
                {`· #${entry.lineIndex + 1} ${product()} (${artwork.componentKey})`}
              </span>
            </div>
            <span style={smallText}>
              {[
                formatFileSize(file.original.size),
                `${specs.resolutionDpi} DPI`,
                specs.colorSpace,
                `${t.pick('Created', 'Vytvořeno')}: ${formatInstant(artwork.createdAt)}`,
              ].join(' · ')}
            </span>
          </div>
        </div>
        <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
          <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={preview}>
            {state.i18n.t('adm-od-artwork-preview')}
          </button>
          <DownloadButton revision={revision} links={state.blobLinks} lang={t.lang()} />
          <CopyLinkButton
            revision={revision}
            links={state.blobLinks}
            lang={t.lang()}
            onCopied={() => state.notifyLinkCopied()}
          />
        </div>
      </div>
    </div>
  )
}
