import type { ArtworkSubmissionView } from '@mpb/artwork-core'
import {
  type DesignSnapshot,
  type ProductionOutput,
  type ProductionOutputStatus,
  ProductionProfileId,
  ProductionProfiles,
} from '@mpb/design-core'
import { Badge, type BadgeTone, Icon, Palette, ref, rowBetween, rowXs, run, smallText, stackXs } from '@mpb/ui-kit'
import { formatInstant } from '@mpb/ui-shared'
import { createMemo, For, type JSX, Show } from 'solid-js'
import type { OrderDetailContext } from './order-detail-context.ts'

const statusLook: Record<ProductionOutputStatus['_tag'], { key: string; tone: BadgeTone }> = {
  Ready: { key: 'adm-od-pdf-status-ready', tone: 'Emerald' },
  Generating: { key: 'adm-od-pdf-status-generating', tone: 'Amber' },
  Queued: { key: 'adm-od-pdf-status-queued', tone: 'Neutral' },
  Failed: { key: 'adm-od-pdf-status-failed', tone: 'Rose' },
}

/** Backoffice-only manufacturing PDFs of a Design Studio artwork: pick a target RIP / press profile, generate, and
 * download the staff-authenticated output files.
 */
export function ManufacturingPdfPanel(props: { ctx: OrderDetailContext; artwork: ArtworkSubmissionView }): JSX.Element {
  const { state } = props.ctx
  const snapshot = createMemo(() => {
    const { source, id } = props.artwork
    const snapshotId = source._tag === 'DesignStudio' ? source.snapshotId : undefined
    const all = state.selectedOrderSnapshots()
    return all.find(s => s.id === snapshotId) ?? all.find(s => s.artworkId === id)
  })
  return <Show when={snapshot()}>{found => <Panel ctx={props.ctx} snapshot={found()} />}</Show>
}

function Panel(props: { ctx: OrderDetailContext; snapshot: DesignSnapshot }): JSX.Element {
  const { state, order, tr } = props.ctx
  const { i18n } = state
  const choice = ref<ProductionProfileId | undefined>(undefined)
  const profiles = () => {
    const loaded = state.productionProfiles()
    return loaded.length > 0 ? loaded : ProductionProfiles.all
  }
  const chosen = () => choice() ?? ProductionProfiles.recommendFor(props.snapshot.document).id
  const outputs = () => state.selectedOrderProductionOutputs().filter(o => o.snapshotId === props.snapshot.id)
  const hasPending = () => outputs().some(o => o.status._tag === 'Queued' || o.status._tag === 'Generating')
  const generating = () => state.generatingProductionFor() === props.snapshot.id
  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '8px',
        padding: '10px',
        'border-radius': '10px',
        'background-color': Palette.surface,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div style={rowXs}>
          <Icon name="FileText" size={14} />
          <span style={{ 'font-weight': '700', 'font-size': '13px', color: Palette.ink }}>
            {i18n.t('adm-od-pdf-title')}
          </span>
          <Badge>{`${props.snapshot.name} · r${props.snapshot.sourceRevision}`}</Badge>
        </div>
        <Show when={hasPending()}>
          <button
            class="mp-btn mp-btn-secondary mp-btn-sm"
            onClick={() => run(() => state.refreshOrderDetail(order().id))}
          >
            {i18n.t('adm-od-pdf-refresh')}
          </button>
        </Show>
      </div>
      <div style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '8px', 'flex-wrap': 'wrap' }}>
        <select
          class="mp-select"
          aria-label={tr('Target RIP / Press Format', 'Cílový RIP / formát tisku')}
          value={chosen()}
          onChange={ev => choice.set(ProductionProfileId.unsafe(ev.currentTarget.value))}
        >
          <For each={profiles()}>
            {profile => (
              <option value={profile.id} selected={profile.id === chosen()}>
                {profile.name}
              </option>
            )}
          </For>
        </select>
        <button
          class="mp-btn mp-btn-primary mp-btn-sm"
          disabled={generating()}
          onClick={() => run(() => state.generateProductionPdf(order().id, props.snapshot.id, chosen()))}
        >
          {i18n.t(generating() ? 'adm-od-pdf-generating' : 'adm-od-pdf-generate')}
        </button>
      </div>
      <Show
        when={outputs().length > 0}
        fallback={<p style={{ ...smallText, margin: '0' }}>{i18n.t('adm-od-pdf-empty')}</p>}
      >
        <div style={stackXs}>
          <For each={outputs()}>{output => <Output ctx={props.ctx} output={output} />}</For>
        </div>
      </Show>
    </div>
  )
}

function Output(props: { ctx: OrderDetailContext; output: ProductionOutput }): JSX.Element {
  const { state } = props.ctx
  const { i18n } = state
  const { status, files } = props.output
  const look = statusLook[status._tag]
  const downloadKey = (file: ProductionOutput['files'][number]) => {
    if (file.role === 'Cut') return 'adm-od-pdf-download-cut'
    return file.role === 'Print' && files.length > 1 ? 'adm-od-pdf-download-print' : 'adm-od-pdf-download-combined'
  }
  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '6px',
        padding: '8px',
        'border-radius': '8px',
        'background-color': Palette.surfaceAlt,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
          <span style={{ 'font-weight': '600', 'font-size': '12px', color: Palette.ink }}>
            {props.output.profileName}
          </span>
          <Badge tone="Brand">{props.output.ripProvider}</Badge>
          <Badge tone={look.tone}>{i18n.t(look.key)}</Badge>
          <span style={smallText}>{formatInstant(props.output.createdAt)}</span>
        </div>
        <Show when={files.length > 0}>
          <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
            <For each={files}>
              {file => (
                <button
                  class="mp-btn mp-btn-secondary mp-btn-sm"
                  onClick={() => run(() => state.downloadProductionPdf(props.output.id, file.role))}
                >
                  <Icon name="Download" size={13} />
                  <span>{i18n.t(downloadKey(file))}</span>
                </button>
              )}
            </For>
          </div>
        </Show>
      </div>
      <Show when={status._tag === 'Failed' && status.reason}>
        {reason => <span style={{ 'font-size': '12px', color: Palette.roseInk }}>{reason()}</span>}
      </Show>
    </div>
  )
}
