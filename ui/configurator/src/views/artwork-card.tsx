import type { ArtworkRevision, ArtworkSubmissionView } from '@mpb/artwork-core'
import { ProductCategory, ProductDimensions } from '@mpb/catalog-core'
import { type Case, type ComponentKey, type Language, LocalizedString } from '@mpb/shared'
import {
  Badge,
  Icon,
  Palette,
  rowBetween,
  rowXs,
  run,
  sectionTitle,
  smallText,
  stackMd,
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
} from '@mpb/ui-shared'
import { createMemo, For, type JSX, Show } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'
import type { ConfiguratorHost } from '../configurator-host.ts'
import type { DesignOnlineRequest } from '../design-artwork.ts'

type StorefrontHost = Case<ConfiguratorHost, 'Storefront'>

/** Step 5: print artwork of each printable component, and instructions for production. */
export function ArtworkCard(props: {
  ctrl: ConfiguratorController
  category: ProductCategory
  host: StorefrontHost
  lang: Language
}): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const attached = () => Object.keys(props.ctrl.draft().artworks).length
  // Keys, not components: an edit must not remount a drop zone in the middle of an upload.
  const printable = createMemo(() =>
    props.ctrl
      .draft()
      .components.map(c => c.key)
      .filter(key => ProductCategory.templateFor(props.category, key)?.printable !== false),
  )
  return (
    <Show when={printable().length > 0}>
      <div class="mp-card">
        <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
          <div style={stackXs}>
            <h2 style={{ ...sectionTitle, margin: '0' }}>{t('cfg-section-artwork')}</h2>
            <p style={{ ...smallText, margin: '0' }}>{t('cfg-artwork-subtitle')}</p>
          </div>
          <Show when={attached() > 0} fallback={<Badge>{props.lang === 'Cs' ? 'Volitelné' : 'Optional'}</Badge>}>
            <Badge tone="Emerald">{t('cfg-artwork-attached-badge', { count: attached() })}</Badge>
          </Show>
        </div>
        <div style={stackMd}>
          <For each={printable()}>
            {key => <ComponentArtwork {...props} componentKey={key} labelled={printable().length > 1} />}
          </For>
        </div>
        <ProductionNoteField ctrl={props.ctrl} />
      </div>
    </Show>
  )
}

function ComponentArtwork(props: {
  ctrl: ConfiguratorController
  category: ProductCategory
  host: StorefrontHost
  lang: Language
  componentKey: ComponentKey
  /** Name the component (there are several). */
  labelled: boolean
}): JSX.Element {
  const draft = () => props.ctrl.draft()
  const label = () => {
    const template = ProductCategory.templateFor(props.category, props.componentKey)
    return template ? LocalizedString.text(template.label, props.lang) : props.componentKey
  }
  const trim = () => ProductDimensions.finishedBoundingBox(draft().specs.dimensions)
  const artwork = () => draft().artworks[props.componentKey]
  const isCs = () => props.lang === 'Cs'
  return (
    <div
      style={{
        ...stackSm,
        padding: '12px',
        'border-radius': '12px',
        'background-color': Palette.surfaceAlt,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <Show when={props.labelled}>
        <div style={rowBetween}>
          <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.ink }}>{label()}</span>
          <Badge>{formatDimension(trim())}</Badge>
        </div>
      </Show>
      <Show when={props.host.onDesignOnline}>
        {open => <DesignOnlineAction {...props} label={label()} onOpen={open()} />}
      </Show>
      <Show when={artwork()}>
        {attached => (
          <AttachedArtwork
            {...props}
            artwork={attached()}
            title={`${LocalizedString.text(props.category.name, props.lang)} · ${label()}`}
          />
        )}
      </Show>
      <DropZone
        zoneId={`cfg-art-${draft().categoryId}-${props.componentKey}`}
        expectedTrim={trim()}
        componentKey={props.componentKey}
        lang={props.lang}
        upload={props.host.artworkUpload(props.componentKey)}
        i18n={props.ctrl.i18n}
        title={artwork() && (isCs() ? 'Přetáhněte jiný soubor pro nahrazení' : 'Drop another file to replace')}
        compact={artwork() !== undefined}
      />
    </div>
  )
}

const preflightIssues = (rev: ArtworkRevision) =>
  (rev.preflight?.checks ?? []).flatMap(({ kind, outcome }) =>
    outcome._tag === 'Passed' ? [] : [{ failed: outcome._tag === 'Failed', text: `⚠ ${kind}: ${outcome.detail}` }],
  )

/** The attached artwork: its file, measured specs, actions and preflight issues. */
function AttachedArtwork(props: {
  ctrl: ConfiguratorController
  host: StorefrontHost
  lang: Language
  componentKey: ComponentKey
  artwork: ArtworkSubmissionView
  title: string
}): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const revision = () => props.artwork.latestRevision
  const specs = () => revision().extractedSpecs
  const preview = () => props.host.onPreviewArtwork?.(props.artwork, props.title)
  const remove = async () => {
    await props.ctrl.removeDraftArtwork(props.componentKey)
    await props.host.onArtworkRemoved?.()
  }
  return (
    <>
      <div
        style={{
          'flex-direction': 'row',
          'align-items': 'center',
          'justify-content': 'space-between',
          gap: '12px',
          'flex-wrap': 'wrap',
          padding: '10px 12px',
          'border-radius': '10px',
          'background-color': Palette.surface,
          border: `1px solid ${Palette.edge}`,
        }}
      >
        <div
          style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '12px', 'min-width': '0', 'flex-grow': '1' }}
        >
          <ArtworkThumbnail revision={revision()} links={props.host.blobLinks} sizePx={56} onClick={preview} />
          <div style={{ ...stackXs, 'min-width': '0' }}>
            <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
              <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.ink }}>
                {revision().file.fileName}
              </span>
              <ArtworkStatusBadge status={props.artwork.status} lang={props.lang} />
            </div>
            <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
              <span style={smallText}>{formatFileSize(revision().file.original.size)}</span>
              <Badge>{`${specs().resolutionDpi} DPI`}</Badge>
              <Badge tone="Brand">{specs().colorSpace}</Badge>
              <Badge>{`${specs().bleed} mm ${props.lang === 'Cs' ? 'spad.' : 'bleed'}`}</Badge>
            </div>
          </div>
        </div>
        <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
          <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => run(preview)}>
            {t('cfg-artwork-preview')}
          </button>
          <DownloadButton revision={revision()} links={props.host.blobLinks} lang={props.lang} />
          <CopyLinkButton
            revision={revision()}
            links={props.host.blobLinks}
            lang={props.lang}
            onCopied={url => props.host.onLinkCopied?.(url)}
          />
          <button class="mp-btn mp-btn-danger mp-btn-sm" onClick={() => run(remove)}>
            {t('cfg-artwork-remove')}
          </button>
        </div>
      </div>
      <Show when={preflightIssues(revision()).length > 0}>
        <div style={stackXs}>
          <For each={preflightIssues(revision())}>
            {issue => (
              <div
                style={{
                  padding: '6px 10px',
                  'border-radius': '8px',
                  'background-color': issue.failed ? Palette.roseSoft : Palette.amberSoft,
                  color: issue.failed ? Palette.roseInk : Palette.amberInk,
                  border: `1px solid ${issue.failed ? Palette.roseBorder : Palette.amberBorder}`,
                  'font-size': '12px',
                }}
              >
                {issue.text}
              </div>
            )}
          </For>
        </div>
      </Show>
    </>
  )
}

/** "Design it online", or "Edit design" for an attached Visual Editor design. */
function DesignOnlineAction(props: {
  ctrl: ConfiguratorController
  category: ProductCategory
  componentKey: ComponentKey
  label: string
  onOpen: (request: DesignOnlineRequest) => unknown
}): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const existing = () => props.ctrl.draft().designs[props.componentKey]
  const request = (): DesignOnlineRequest => {
    const { specs, components } = props.ctrl.draft.peek()
    return {
      categoryId: props.category.id,
      categoryName: LocalizedString.text(props.category.name, 'En'),
      componentKey: props.componentKey,
      componentLabel: props.label,
      trimSize: ProductDimensions.finishedBoundingBox(specs.dimensions),
      pageCount: specs.binding?.totalPages,
      designId: existing(),
      finishIds: (components.find(c => c.key === props.componentKey)?.finishes ?? []).map(f => f.finishId),
    }
  }
  return (
    <div
      class="mp-design-online"
      style={{
        'flex-direction': 'row',
        'align-items': 'center',
        'justify-content': 'space-between',
        gap: '12px',
        'flex-wrap': 'wrap',
        padding: '12px 14px',
        'border-radius': '12px',
        'background-color': Palette.brandSoft,
        border: `1px solid ${Palette.brandBorder}`,
      }}
    >
      <div
        style={{ 'flex-direction': 'row', 'align-items': 'center', gap: '10px', 'min-width': '0', 'flex-shrink': '1' }}
      >
        <span style={{ color: Palette.brand, 'flex-direction': 'row', 'align-items': 'center' }}>
          <Icon name="Palette" size={22} />
        </span>
        <div style={{ ...stackXs, 'min-width': '0' }}>
          <span style={{ 'font-size': '14px', 'font-weight': '700', color: Palette.ink }}>
            {t(existing() ? 'cfg-design-edit-title' : 'cfg-design-online-title')}
          </span>
          <span style={smallText}>{t('cfg-design-online-hint')}</span>
        </div>
      </div>
      <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(() => props.onOpen(request()))}>
        <Icon name={existing() ? 'Pencil' : 'Wand'} size={15} />
        <span>{t(existing() ? 'cfg-design-edit' : 'cfg-design-online')}</span>
      </button>
    </div>
  )
}

/** Optional free-text production instructions for this line. */
function ProductionNoteField(props: { ctrl: ConfiguratorController }): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  return (
    <div class="mp-field mp-production-note">
      <label style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.ink }}>
        {t('cfg-production-note-label')}
      </label>
      <textarea
        class="mp-input"
        style={{ 'min-height': '68px' }}
        placeholder={t('cfg-production-note-placeholder')}
        value={props.ctrl.productionNote()}
        onInput={ev => props.ctrl.productionNote.set(ev.currentTarget.value)}
      />
      <span style={smallText}>{t('cfg-production-note-hint')}</span>
    </div>
  )
}
