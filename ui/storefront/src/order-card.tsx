import type { ArtworkSubmissionView } from '@mpb/artwork-core'
import { type ComponentSnapshot, OrderLine, OrderStatus, OrderView, type PaymentInstructions } from '@mpb/ordering-core'
import { type Language, LocalizedString } from '@mpb/shared'
import type { OrderAccess } from '@mpb/storefront-api'
import {
  AlertBanner,
  Badge,
  Icon,
  mutedText,
  Palette,
  QrCodeVisual,
  rowBetween,
  rowXs,
  run,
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
  demoPrintReadyFile,
  formatDimension,
  formatFileSize,
  formatInstant,
  formatMoney,
  LineSpecFormat,
  OrderProgressStepper,
  orderStatusLabel,
  orderStatusTone,
  PaymentStatusBadge,
  ProductionNoteEditor,
  paymentMethodLabel,
  speedLabel,
} from '@mpb/ui-shared'
import { For, type JSX, Match, Show, Switch } from 'solid-js'
import { caseOf } from './case-of.ts'
import { ProfileField } from './fields.tsx'
import { OrderArtworkSlot } from './order-artwork.ts'
import type { StorefrontState } from './storefront-state.ts'

/** `access` is how the caller reaches the order: their own, or a guest order's link. */
type OrderProps = { state: StorefrontState; order: OrderView; access: OrderAccess; lang: Language }

const panel: JSX.CSSProperties = {
  'border-radius': '10px',
  'background-color': Palette.surface,
  border: `1px solid ${Palette.edge}`,
}

/** A placed order as the customer sees it (account history, guest order link): progress, payment, lines, production notes
 * and per-component artwork (upload / replace while allowed).
 */
export function OrderCard(props: OrderProps & { artworks: readonly ArtworkSubmissionView[] }): JSX.Element {
  const isCs = () => props.lang === 'Cs'
  const { state } = props
  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '12px',
        padding: '16px',
        'border-radius': '12px',
        border: `1px solid ${Palette.edge}`,
        'background-color': Palette.surfaceAlt,
      }}
    >
      <OrderHeader {...props} />
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <span style={smallText}>{formatInstant(props.order.placedAt)}</span>
        <span style={{ ...smallText, 'font-weight': '600' }}>
          {`${isCs() ? 'Odhadovaný termín' : 'Estimated target'}: ${formatInstant(OrderView.calculatedDeadline(props.order))}`}
        </span>
      </div>
      <div style={{ ...panel, padding: '8px 12px' }}>
        <OrderProgressStepper status={props.order.status} lang={props.lang} />
      </div>
      <div
        style={{
          'flex-direction': 'column',
          gap: '10px',
          padding: '10px 0 0 0',
          'border-top': `1px solid ${Palette.edge}`,
        }}
      >
        <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
          <span style={{ ...smallText, 'font-weight': '800' }}>{state.i18n.t('account-artwork-title')}</span>
          <Show when={!OrderStatus.allowsCustomerArtworkUpload(props.order.status)}>
            <Badge tone="Neutral">
              {`🔒 ${isCs() ? 'Objednávka přijata — nahrávání uzamčeno' : 'Order accepted — uploads locked'}`}
            </Badge>
          </Show>
        </div>
        <div style={stackSm}>
          <For each={props.order.lines}>
            {(line, index) => (
              <OrderLineCard
                {...props}
                line={line}
                lineIndex={index()}
                artworks={props.artworks.filter(
                  ({ owner }) =>
                    owner._tag === 'OrderLineRef' && owner.orderId === props.order.id && owner.lineIndex === index(),
                )}
              />
            )}
          </For>
        </div>
      </div>
    </div>
  )
}

function OrderHeader(props: OrderProps): JSX.Element {
  const group: JSX.CSSProperties = { 'flex-direction': 'row', 'align-items': 'center', 'flex-wrap': 'wrap' }
  return (
    <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
      <div style={{ ...group, gap: '8px' }}>
        <span style={{ 'font-weight': '800', 'font-size': '15px', color: Palette.ink }}>{props.order.orderNumber}</span>
        <Badge tone={orderStatusTone(props.order.status)}>{orderStatusLabel(props.order.status, props.lang)}</Badge>
        <PaymentStatusBadge status={props.order.payment.status} lang={props.lang} />
        <Badge tone="Neutral">{paymentMethodLabel(props.order.payment.method, props.lang)}</Badge>
      </div>
      <div style={{ ...group, gap: '10px' }}>
        <Show when={!OrderView.isPaid(props.order) && !OrderStatus.isTerminal(props.order.status)}>
          <button
            class="mp-btn mp-btn-secondary mp-btn-sm"
            onClick={() => run(() => props.state.openPaymentInstructions(props.order, props.access))}
          >
            {props.state.i18n.t('account-view-payment')}
          </button>
        </Show>
        <span style={{ 'font-weight': '800', 'font-size': '17px', color: Palette.ink }}>
          {formatMoney(props.order.totals.grandTotalGross, props.order.totals.currency, props.lang)}
        </span>
      </div>
    </div>
  )
}

type LineProps = OrderProps & { line: OrderLine; lineIndex: number; artworks: readonly ArtworkSubmissionView[] }

function OrderLineCard(props: LineProps): JSX.Element {
  const { state } = props
  const components = () => {
    const all = props.line.product.components
    const printable = all.filter(c => c.printingMethodId !== undefined)
    return printable.length > 0 ? printable : all.slice(0, 1)
  }
  return (
    <div style={{ ...panel, 'flex-direction': 'column', gap: '8px', padding: '12px' }}>
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div style={stackXs}>
          <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.ink }}>
            {`${props.line.copies}× ${LocalizedString.text(props.line.product.categoryName, props.lang)} (${props.line.runQuantity} pcs, ${speedLabel(props.line.speed, props.lang)})`}
          </span>
          <span style={smallText}>
            {props.line.product.components
              .map(c => `${LocalizedString.text(c.materialName, props.lang)} · ${formatDimension(c.finishedSize)}`)
              .join(' / ')}
          </span>
          <span class="mp-order-line-spec" style={smallText}>
            {LineSpecFormat.lineSummary(props.line.product, props.lang)}
          </span>
        </div>
        <span style={{ 'font-weight': '700', 'font-size': '14px' }}>
          {formatMoney(OrderLine.lineGrossTotal(props.line), props.line.price.currency, props.lang)}
        </span>
      </div>
      {/* The customer's production instructions, editable until the order is accepted. */}
      <ProductionNoteEditor
        handle={state.noteEditor}
        noteKey={`order-${props.order.id}-${props.line.lineId}`}
        current={props.line.productionNote}
        editable={OrderStatus.allowsCustomerArtworkUpload(props.order.status)}
        i18n={state.i18n}
        onSave={note => state.updateOrderLineProductionNote(props.access, props.line.lineId, note)}
      />
      <div style={stackSm}>
        <For each={components()}>
          {component => (
            <Show
              when={props.artworks.findLast(a => a.componentKey === component.key)}
              fallback={<MissingArtwork {...props} component={component} />}
            >
              {artwork => <AttachedArtwork {...props} component={component} artwork={artwork()} />}
            </Show>
          )}
        </For>
      </div>
    </div>
  )
}

type ComponentProps = LineProps & { component: ComponentSnapshot }

function MissingArtwork(props: ComponentProps): JSX.Element {
  const { state } = props
  const key = () => props.component.key
  return (
    <Show
      when={OrderStatus.allowsCustomerArtworkUpload(props.order.status)}
      fallback={
        <div
          style={{
            'flex-direction': 'row',
            'align-items': 'center',
            gap: '8px',
            padding: '8px 10px',
            'border-radius': '8px',
            'background-color': Palette.surfaceAlt,
            border: `1px solid ${Palette.edge}`,
            'font-size': '12px',
            color: Palette.inkMuted,
          }}
        >
          <span>{state.i18n.t('account-artwork-no-files')}</span>
        </div>
      }
    >
      <DropZone
        zoneId={`acct-upload-${props.order.id}-${props.lineIndex}-${key()}`}
        expectedTrim={props.component.finishedSize}
        componentKey={key()}
        lang={props.lang}
        i18n={state.i18n}
        upload={state.orderUploads.zone(
          OrderArtworkSlot.Line(props.access, props.lineIndex, key(), props.component.finishedSize, undefined),
        )}
        title={
          props.lang === 'Cs'
            ? `Nahrát tisková data pro ${key()} — přetáhněte nebo klikněte`
            : `Upload print artwork for ${key()} — drag & drop or browse`
        }
        compact
        showDemoQuickAttach
      />
    </Show>
  )
}

function AttachedArtwork(props: ComponentProps & { artwork: ArtworkSubmissionView }): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  const key = () => props.component.key
  const trim = () => props.component.finishedSize
  const status = () => props.artwork.status
  const revision = () => props.artwork.latestRevision
  const needsReupload = () => status()._tag === 'ChangesRequested' || status()._tag === 'PreflightFailed'
  const replaceZone = () =>
    state.orderUploads.zone(OrderArtworkSlot.Revision(props.access, props.artwork.id, trim(), undefined))
  const preview = () =>
    state.artworkPreview.open(
      props.artwork,
      undefined,
      `${props.order.orderNumber} · ${LocalizedString.text(props.line.product.categoryName, props.lang)}`,
    )
  return (
    <div
      style={{
        ...stackSm,
        padding: '10px',
        'border-radius': '10px',
        'background-color': Palette.surfaceAlt,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div
          style={{
            'flex-direction': 'row',
            'align-items': 'center',
            gap: '10px',
            'min-width': '0',
            'flex-grow': '1',
          }}
        >
          <ArtworkThumbnail revision={revision()} links={state.blobLinks} sizePx={48} onClick={preview} />
          <div style={{ ...stackXs, 'min-width': '0' }}>
            <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
              <span style={{ 'font-size': '13px', 'font-weight': '700', color: Palette.ink }}>
                {`${revision().file.fileName} (v${props.artwork.revisionCount})`}
              </span>
              <ArtworkStatusBadge status={status()} lang={props.lang} />
            </div>
            <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
              <span style={smallText}>{formatFileSize(revision().file.original.size)}</span>
              <Badge tone="Neutral">{`${revision().extractedSpecs.resolutionDpi} DPI`}</Badge>
              <Badge tone="Brand">{revision().extractedSpecs.colorSpace}</Badge>
              <span style={smallText}>{formatInstant(revision().uploadedAt)}</span>
            </div>
          </div>
        </div>
        <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
          <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={preview}>
            {t('cfg-artwork-preview')}
          </button>
          <DownloadButton revision={revision()} links={state.blobLinks} lang={props.lang} />
          <CopyLinkButton
            revision={revision()}
            links={state.blobLinks}
            lang={props.lang}
            onCopied={state.notifyLinkCopied}
          />
          {/* Demo shortcut: re-uploads a corrected press-ready sample file as the next revision. */}
          <Show when={needsReupload()}>
            <button
              class="mp-btn mp-btn-primary mp-btn-sm"
              onClick={() => run(() => replaceZone().pick(demoPrintReadyFile(key(), trim())))}
            >
              {t('account-artwork-reupload')}
            </button>
          </Show>
        </div>
      </div>
      <Show when={caseOf(status(), 'ChangesRequested')?.notes ?? caseOf(status(), 'Rejected')?.reason}>
        {message => (
          <div
            style={{
              padding: '6px 10px',
              'border-radius': '8px',
              'background-color': Palette.amberSoft,
              color: Palette.amberInk,
              border: `1px solid ${Palette.amberBorder}`,
              'font-size': '12px',
            }}
          >
            {`⚠ ${message()}`}
          </div>
        )}
      </Show>
      <Show when={needsReupload() || OrderStatus.allowsCustomerArtworkUpload(props.order.status)}>
        <DropZone
          zoneId={`acct-replace-${props.order.id}-${props.lineIndex}-${key()}`}
          expectedTrim={trim()}
          componentKey={key()}
          lang={props.lang}
          i18n={state.i18n}
          upload={replaceZone()}
          title={
            props.lang === 'Cs'
              ? `Nahradit tisková data (${key()}) — přetáhněte soubor`
              : `Replace artwork (${key()}) — drag & drop or browse`
          }
          compact
          showDemoQuickAttach
        />
      </Show>
    </div>
  )
}

/** Payment instructions of an unpaid order (bank transfer QR, scheduled invoice, pending card), while they are open. */
export function PaymentModal(props: { state: StorefrontState; lang: Language }): JSX.Element {
  return (
    <Show when={props.state.paymentModal()}>
      {modal => (
        <PaymentDialog
          state={props.state}
          lang={props.lang}
          order={modal().order}
          instructions={modal().instructions}
        />
      )}
    </Show>
  )
}

function PaymentDialog(props: {
  state: StorefrontState
  order: OrderView
  instructions: PaymentInstructions
  lang: Language
}): JSX.Element {
  const { state } = props
  const t = (key: string) => state.i18n.t(key)
  const isCs = () => props.lang === 'Cs'
  return (
    <div class="mp-modal-backdrop">
      <div class="mp-modal">
        <div style={rowBetween}>
          <div style={stackXs}>
            <h3 style={{ margin: '0', 'font-size': '18px', 'font-weight': '800', color: Palette.ink }}>
              {t('account-payment-modal-title')}
            </h3>
            <span style={mutedText}>
              {`${props.order.orderNumber} · ${formatMoney(props.order.totals.grandTotalGross, props.order.totals.currency, props.lang)}`}
            </span>
          </div>
          <button class="mp-icon-btn mp-icon-btn-sm" aria-label="Close" onClick={state.closePaymentInstructions}>
            <Icon name="Close" size={16} />
          </button>
        </div>
        <Switch>
          <Match when={caseOf(props.instructions, 'BankTransferQR')}>
            {transfer => (
              <div style={stackMd}>
                <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '16px', 'align-items': 'center' }}>
                  <QrCodeVisual payload={transfer().qrPayload} size={148} />
                  <div style={{ ...stackXs, 'flex-grow': '1' }}>
                    <ProfileField title="IBAN">{transfer().iban}</ProfileField>
                    <Show when={transfer().bic}>{bic => <ProfileField title="BIC / SWIFT">{bic()}</ProfileField>}</Show>
                    <ProfileField title={isCs() ? 'Majitel účtu' : 'Account Holder'}>
                      {transfer().accountHolder}
                    </ProfileField>
                    <ProfileField title={isCs() ? 'Variabilní symbol' : 'Variable Symbol'}>
                      {transfer().variableSymbol}
                    </ProfileField>
                    <ProfileField title={isCs() ? 'Částka' : 'Amount Due'}>
                      {formatMoney(transfer().amount, transfer().currency, props.lang)}
                    </ProfileField>
                  </div>
                </div>
                <div
                  style={{
                    padding: '8px 10px',
                    'border-radius': '8px',
                    'background-color': Palette.surfaceAlt,
                    'font-size': '11px',
                    color: Palette.inkSecondary,
                  }}
                >
                  {transfer().qrPayload}
                </div>
              </div>
            )}
          </Match>
          <Match when={caseOf(props.instructions, 'InvoiceScheduled')}>
            {invoice => (
              <AlertBanner
                tone="Emerald"
                title={<span>{t('confirm-invoice-title')}</span>}
                lines={[
                  isCs()
                    ? `Faktura č. ${invoice().invoiceReference} se splatností ${invoice().dueDays} dní.`
                    : `Invoice ${invoice().invoiceReference} scheduled with ${invoice().dueDays}-day net terms.`,
                ]}
              />
            )}
          </Match>
          <Match when={caseOf(props.instructions, 'CardPending')}>
            {card => (
              <AlertBanner tone="Brand" title={<span>{t('confirm-card-title')}</span>} lines={[card().message]} />
            )}
          </Match>
        </Switch>
        <div style={{ 'flex-direction': 'row', 'justify-content': 'flex-end' }}>
          <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={state.closePaymentInstructions}>
            {t('account-close')}
          </button>
        </div>
      </div>
    </div>
  )
}
