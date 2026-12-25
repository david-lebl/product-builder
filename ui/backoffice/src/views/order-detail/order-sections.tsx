import { type OrderActor, OrderView } from '@mpb/ordering-core'
import { type Address, absurd } from '@mpb/shared'
import {
  AlertBanner,
  Badge,
  dividerStyle,
  Palette,
  ref,
  rowBetween,
  rowSm,
  rowWrap,
  run,
  sectionTitle,
  smallText,
  stackSm,
  stackXs,
} from '@mpb/ui-kit'
import {
  formatInstant,
  formatMoney,
  orderStatusLabel,
  orderStatusTone,
  PaymentStatusBadge,
  paymentMethodLabel,
} from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { InfoRow } from '../view-helpers.tsx'
import type { OrderDetailContext } from './order-detail-context.ts'

type SectionProps = { ctx: OrderDetailContext }

export function TotalRow(props: { label: string; amount: string; color?: string }): JSX.Element {
  return (
    <div style={{ ...rowBetween, 'font-size': '13px' }}>
      <span style={{ color: Palette.inkSecondary }}>{props.label}</span>
      <span style={{ 'font-weight': '700', color: props.color ?? Palette.ink }}>{props.amount}</span>
    </div>
  )
}

function SectionTitle(props: { children: JSX.Element }): JSX.Element {
  return <h2 style={{ ...sectionTitle, margin: '0' }}>{props.children}</h2>
}

export function PaymentSection(props: SectionProps): JSX.Element {
  const { state, order, dialogs, lang, tr } = props.ctx
  const { i18n } = state
  const payment = () => order().payment
  return (
    <div style={stackSm}>
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <SectionTitle>{i18n.t('adm-od-payment-card')}</SectionTitle>
        <PaymentStatusBadge status={payment().status} lang={lang()} />
      </div>
      <span style={smallText}>{i18n.t('adm-od-payment-b2b-hint')}</span>
      <InfoRow label={tr('Payment Method', 'Platební metoda')} value={paymentMethodLabel(payment().method, lang())} />
      <Show when={payment().externalReference}>{r => <InfoRow label="Reference" value={r()} />}</Show>
      <Show when={payment().confirmedAt}>
        {at => <InfoRow label={tr('Confirmed At', 'Potvrzeno dne')} value={formatInstant(at())} />}
      </Show>
      <Show when={state.canManage()}>
        <div style={rowWrap}>
          <Show
            when={OrderView.isPaid(order())}
            fallback={
              <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => dialogs.markPaid(order())}>
                {i18n.t('adm-od-confirm-payment')}
              </button>
            }
          >
            <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => dialogs.markUnpaid(order())}>
              {i18n.t('adm-od-mark-unpaid')}
            </button>
          </Show>
        </div>
      </Show>
    </div>
  )
}

const addressLine = (a: Address): string => `${a.street}, ${a.postalCode} ${a.city}, ${a.countryCode}`

export function CustomerSection(props: SectionProps): JSX.Element {
  const { state, order, tr } = props.ctx
  const { i18n } = state
  const customer = () => order().customer
  const company = () => {
    const { companyName, companyRegNo, vatId } = customer()
    return (
      companyName &&
      [companyName, companyRegNo && `IČO ${companyRegNo}`, vatId && `DIČ ${vatId}`].filter(Boolean).join(' · ')
    )
  }
  const delivery = () => {
    const d = order().delivery
    return d._tag === 'ShopPickup'
      ? `Shop Pickup (${d.locationId})`
      : `Courier (${d.serviceId}) → ${d.shippingAddress.street}, ${d.shippingAddress.city}`
  }
  return (
    <div style={stackSm}>
      <SectionTitle>{i18n.t('adm-od-customer-card')}</SectionTitle>
      <InfoRow label={tr('Customer', 'Zákazník')} value={`${customer().fullName} (${customer().segment})`} />
      <Show when={company()}>{text => <InfoRow label={tr('Company', 'Firma')} value={text()} />}</Show>
      <InfoRow label="Email" value={customer().email} />
      <InfoRow label={tr('Billing Address', 'Fakturační adresa')} value={addressLine(order().billingAddress)} />
      <InfoRow label={tr('Delivery', 'Doručení')} value={delivery()} />
      <Show when={order().customerNote}>
        {note => <AlertBanner tone="Brand" title={<span>{i18n.t('adm-od-customer-note')}</span>} lines={[note()]} />}
      </Show>
    </div>
  )
}

export function TotalsSection(props: SectionProps): JSX.Element {
  const { state, order, lang } = props.ctx
  const { i18n } = state
  const totals = () => order().totals
  const money = (amount: OrderView['totals']['taxTotal']) => formatMoney(amount, totals().currency, lang())
  return (
    <div style={stackSm}>
      <SectionTitle>{i18n.t('adm-od-totals-card')}</SectionTitle>
      <TotalRow label={i18n.t('adm-od-subtotal')} amount={money(totals().linesNetTotal)} />
      <Show when={totals().promoDiscountNet.gt(0)}>
        <TotalRow
          label={order().appliedPromo?.code ?? 'Promo'}
          amount={`−${money(totals().promoDiscountNet)}`}
          color={Palette.emeraldInk}
        />
      </Show>
      <TotalRow label={i18n.t('adm-od-shipping')} amount={money(totals().shippingNet)} />
      <TotalRow label={i18n.t('adm-od-vat')} amount={money(totals().taxTotal)} />
      <hr style={dividerStyle} />
      <div style={rowBetween}>
        <span style={{ 'font-weight': '800', 'font-size': '15px', color: Palette.ink }}>
          {i18n.t('adm-od-grand-total')}
        </span>
        <span style={{ 'font-weight': '800', 'font-size': '18px', color: Palette.brand }}>
          {money(totals().grandTotalGross)}
        </span>
      </div>
    </div>
  )
}

export function NotesSection(props: SectionProps): JSX.Element {
  const { state, order, tr } = props.ctx
  const { i18n } = state
  const text = ref('')
  const add = async () => {
    if (await state.addOrderNote(order().id, text.peek())) text.set('')
  }
  return (
    <div style={stackSm}>
      <div style={rowBetween}>
        <SectionTitle>{i18n.t('adm-od-notes-card')}</SectionTitle>
        <Badge>{order().internalNotes.length}</Badge>
      </div>
      <Show
        when={order().internalNotes.length > 0}
        fallback={<p style={{ ...smallText, margin: '0' }}>{i18n.t('adm-od-notes-empty')}</p>}
      >
        <div style={stackSm}>
          <For each={order().internalNotes}>
            {note => (
              <div
                style={{
                  'flex-direction': 'column',
                  gap: '3px',
                  padding: '10px 12px',
                  'border-radius': '10px',
                  'background-color': Palette.surfaceAlt,
                  border: `1px solid ${Palette.edge}`,
                }}
              >
                <div style={rowBetween}>
                  <span style={{ 'font-weight': '700', 'font-size': '12px', color: Palette.ink }}>
                    {note.authorName ?? note.authorId}
                  </span>
                  <span style={smallText}>{formatInstant(note.createdAt)}</span>
                </div>
                <span style={{ 'font-size': '13px', color: Palette.inkSecondary }}>{note.text}</span>
              </div>
            )}
          </For>
        </div>
      </Show>
      <div style={rowSm}>
        <input
          class="mp-input"
          placeholder={tr('Write an internal staff note...', 'Interní poznámka pro tým...')}
          value={text()}
          onInput={ev => text.set(ev.currentTarget.value)}
        />
        <button class="mp-btn mp-btn-secondary mp-btn-sm" style={{ 'flex-shrink': '0' }} onClick={() => run(add)}>
          {i18n.t('adm-od-notes-add')}
        </button>
      </div>
    </div>
  )
}

function actorText(actor: OrderActor): string {
  switch (actor._tag) {
    case 'System':
      return 'System'
    case 'Customer':
      return `Customer: ${actor.name}`
    case 'Employee':
      return `Staff: ${actor.name ?? actor.employeeId}`
    default:
      return absurd(actor)
  }
}

export function TimelineSection(props: SectionProps): JSX.Element {
  const { state, order, lang } = props.ctx
  return (
    <div style={stackSm}>
      <SectionTitle>{state.i18n.t('adm-od-timeline-card')}</SectionTitle>
      <div class="mp-timeline">
        <For each={order().statusHistory}>
          {event => (
            <div style={stackXs}>
              <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
                <Show when={event.from}>
                  {from => <span style={smallText}>{`${orderStatusLabel(from(), lang())} → `}</span>}
                </Show>
                <Badge tone={orderStatusTone(event.to)}>{orderStatusLabel(event.to, lang())}</Badge>
              </div>
              <div style={smallText}>{`${actorText(event.actor)} · ${formatInstant(event.occurredAt)}`}</div>
              <Show when={event.note}>
                {note => <div style={{ 'font-size': '12px', color: Palette.inkSecondary }}>{`“${note()}”`}</div>}
              </Show>
            </div>
          )}
        </For>
      </div>
    </div>
  )
}
