import { OrderView } from '@mpb/ordering-core'
import {
  ActionMenu,
  ActionMenuHandle,
  type ActionMenuItem,
  AlertBanner,
  Badge,
  Icon,
  Palette,
  rowBetween,
  rowSm,
  run,
  smallText,
} from '@mpb/ui-kit'
import {
  formatInstant,
  formatMoney,
  orderStatusLabel,
  orderStatusTone,
  PaymentStatusBadge,
  PriorityBadge,
} from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import { AdminRoute } from '../../state/index.ts'
import { canAccept, canCancel, canPutOnHold, type OrderDetailContext } from './order-detail-context.ts'
import { nextStage } from './order-dialogs.ts'

/** Order number, the one "next stage" button, every other action in a menu, and the status badges below. */
export function OrderHeader(props: { ctx: OrderDetailContext; embedded: boolean }): JSX.Element {
  const { state, order, lang, tr } = props.ctx
  const menu = new ActionMenuHandle()
  return (
    <div class="mp-detail-head">
      <div class="mp-detail-head-row">
        <div style={{ ...rowSm, 'min-width': '0', 'flex-grow': '1' }}>
          <Show when={!props.embedded}>
            <BackToOrders ctx={props.ctx} />
          </Show>
          <h1
            style={{
              margin: '0',
              'font-size': props.embedded ? '19px' : '24px',
              'font-weight': '800',
              color: Palette.ink,
            }}
          >
            {order().orderNumber}
          </h1>
        </div>
        <Show
          when={state.canIntake() || state.canManage()}
          fallback={<Badge>{tr('Read-only Intake (Prepress)', 'Pouze čtení (Prepress)')}</Badge>}
        >
          <div class="mp-action-bar">
            <ProceedButton ctx={props.ctx} />
            <ActionMenu
              handle={menu}
              key={`ord-${order().id}`}
              label={<span>{tr('Actions', 'Akce')}</span>}
              items={secondaryActions(props.ctx)}
            />
          </div>
        </Show>
      </div>
      <div class="mp-detail-tags-row">
        <Badge tone={orderStatusTone(order().status)}>{orderStatusLabel(order().status, lang())}</Badge>
        <PaymentStatusBadge status={order().payment.status} lang={lang()} />
        <PriorityBadge priority={OrderView.priority(order())} lang={lang()} />
        <span style={smallText}>{`· ${order().customer.companyName ?? order().customer.fullName}`}</span>
      </div>
    </div>
  )
}

export function BackToOrders(props: { ctx: Pick<OrderDetailContext, 'state'> }): JSX.Element {
  return (
    <button
      class="mp-btn mp-btn-secondary mp-btn-sm"
      style={{ 'flex-shrink': '0' }}
      onClick={() => run(() => props.ctx.state.navigate(AdminRoute.Orders))}
    >
      <Icon name="ArrowLeft" size={15} />
      <span>{props.ctx.state.i18n.t('adm-od-back')}</span>
    </button>
  )
}

/** The order's next step (accept, resume, or advance one stage), named on the button. */
function ProceedButton(props: { ctx: OrderDetailContext }): JSX.Element {
  const { state, order, dialogs, tr } = props.ctx
  const next = (): { label: string; onClick: () => void } | undefined => {
    if (!state.canIntake()) return undefined
    if (canAccept(order()))
      return { label: tr('Next stage: Accept →', 'Další krok: Přijmout →'), onClick: () => dialogs.accept(order()) }
    if (order().status._tag === 'OnHold')
      return { label: tr('Resume Order →', 'Obnovit objednávku →'), onClick: () => dialogs.resume(order()) }
    const stage = nextStage(order().status, tr)
    return stage && { label: stage.buttonLabel, onClick: () => dialogs.advance(order(), stage.target, stage.title) }
  }
  return (
    <Show when={next()}>
      {step => (
        <button
          class="mp-btn mp-btn-primary mp-btn-sm"
          style={{ 'white-space': 'nowrap' }}
          onClick={() => step().onClick()}
        >
          {step().label}
        </button>
      )}
    </Show>
  )
}

/** Payment toggle, hold and cancellation, as far as the staff member and the order's status allow. */
function secondaryActions({ state, order, dialogs }: OrderDetailContext): ActionMenuItem[] {
  const { i18n } = state
  const o = order()
  const items: ActionMenuItem[] = []
  if (state.canManage())
    items.push(
      OrderView.isPaid(o)
        ? { label: i18n.t('adm-od-mark-unpaid'), tone: 'Amber', onClick: () => dialogs.markUnpaid(o) }
        : { label: i18n.t('adm-od-confirm-payment'), tone: 'Primary', onClick: () => dialogs.markPaid(o) },
    )
  const lifecycle: ActionMenuItem[] = []
  if (state.canIntake() && canPutOnHold(o))
    lifecycle.push({ label: i18n.t('adm-od-put-hold'), tone: 'Amber', onClick: () => dialogs.hold(o) })
  if (state.canIntake() && canCancel(o))
    lifecycle.push({ label: i18n.t('adm-od-cancel'), tone: 'Danger', onClick: () => dialogs.cancel(o) })
  return [...items, ...lifecycle.map((item, i) => ({ ...item, dividerBefore: i === 0 && items.length > 0 }))]
}

/** Why the order is on hold or cancelled. */
export function StatusBanner(props: { ctx: OrderDetailContext }): JSX.Element {
  const { order, lang } = props.ctx
  const reason = () => {
    const { status } = order()
    return 'reason' in status ? status.reason : undefined
  }
  return (
    <Show when={reason()}>
      {text => (
        <AlertBanner
          tone={order().status._tag === 'OnHold' ? 'Amber' : 'Rose'}
          title={<span>{orderStatusLabel(order().status, lang())}</span>}
          lines={[text()]}
        />
      )}
    </Show>
  )
}

/** Deadline and grand total at a glance. */
export function SummaryStrip(props: { ctx: OrderDetailContext }): JSX.Element {
  const { state, order, lang } = props.ctx
  const { i18n } = state
  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '6px',
        padding: '12px 14px',
        'border-radius': '12px',
        'background-color': Palette.surfaceAlt,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
          <span style={{ 'font-weight': '700', 'font-size': '13px', color: Palette.inkSecondary }}>
            {i18n.t('adm-od-priority-deadline')}
          </span>
          <span style={{ 'font-weight': '800', 'font-size': '13px', color: Palette.brand }}>
            {`⏱ ${formatInstant(OrderView.calculatedDeadline(order()))}`}
          </span>
        </div>
        <span style={{ 'font-size': '18px', 'font-weight': '800', color: Palette.ink }}>
          {formatMoney(order().totals.grandTotalGross, order().totals.currency, lang())}
        </span>
      </div>
      <Show when={OrderView.hasMixedSpeeds(order())}>
        <span style={{ 'font-size': '12px', 'font-weight': '600', color: Palette.amberInk }}>
          {i18n.t('adm-od-mixed-speeds')}
        </span>
      </Show>
    </div>
  )
}
