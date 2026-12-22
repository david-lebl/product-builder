import type { BackofficeDashboardSummary } from '@mpb/backoffice-api'
import type { CustomerView } from '@mpb/customers-core'
import type { OrderView } from '@mpb/ordering-core'
import {
  Avatar,
  Badge,
  type BadgeTone,
  Icon,
  type IconName,
  mutedText,
  Palette,
  rowBetween,
  rowSm,
  run,
  sectionTitle,
  smallText,
  stackLg,
  stackSm,
  stackXs,
} from '@mpb/ui-kit'
import { formatInstant, formatMoney, orderStatusLabel, orderStatusTone, PaymentStatusBadge } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { AdminRoute, type BackofficeState } from '../state/index.ts'
import { inlineCopy } from './view-helpers.tsx'

/** Operations dashboard: intake KPI cards, the most recent orders and B2B customers waiting for approval. */
export function DashboardView(props: { state: BackofficeState }): JSX.Element {
  const { state } = props
  const tr = inlineCopy(state.i18n)
  return (
    <Show
      when={state.dashboard()}
      fallback={
        <div class="mp-card">
          <span style={mutedText}>{tr('Loading dashboard...', 'Načítání přehledu...')}</span>
        </div>
      }
    >
      {summary => <Dashboard state={state} summary={summary()} />}
    </Show>
  )
}

function Dashboard(props: { state: BackofficeState; summary: BackofficeDashboardSummary }): JSX.Element {
  const { state } = props
  const { i18n } = state
  const d = () => props.summary
  const open = (route: AdminRoute) => () => state.navigate(route)
  return (
    <div style={{ ...stackLg, width: '100%' }}>
      <div style={{ ...rowBetween, 'flex-wrap': 'wrap' }}>
        <div style={stackXs}>
          <h1 class="mp-page-title">{i18n.t('adm-dash-title')}</h1>
          <p style={{ ...mutedText, margin: '0' }}>{i18n.t('adm-dash-subtitle')}</p>
        </div>
        <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(open(AdminRoute.Orders))}>
          <Icon name="Inbox" size={15} />
          <span>{i18n.t('adm-dash-view-all-orders')}</span>
        </button>
      </div>

      {/* Order pipeline, then business health */}
      <div class="mp-kpi-grid">
        <KpiCard
          label={i18n.t('adm-kpi-awaiting-intake')}
          value={d().ordersAwaitingIntake}
          icon="Inbox"
          tone="Amber"
          onClick={open(AdminRoute.Orders)}
        />
        <KpiCard
          label={i18n.t('adm-kpi-awaiting-payment')}
          value={d().ordersAwaitingPayment}
          icon="CreditCard"
          tone="Amber"
          onClick={open(AdminRoute.Orders)}
        />
        <KpiCard
          label={i18n.t('adm-kpi-accepted')}
          value={d().ordersAccepted}
          icon="CheckCircle"
          tone="Emerald"
          onClick={open(AdminRoute.Orders)}
        />
        <KpiCard
          label={i18n.t('adm-kpi-in-production')}
          value={d().ordersInProduction}
          icon="Printer"
          tone="Brand"
          onClick={open(AdminRoute.Orders)}
        />
        <KpiCard
          label={i18n.t('adm-kpi-ready-dispatch')}
          value={d().ordersReadyForDispatch}
          icon="Truck"
          tone="Brand"
          onClick={open(AdminRoute.Orders)}
        />
        <KpiCard
          label={i18n.t('adm-kpi-on-hold')}
          value={d().ordersOnHold}
          icon="Pause"
          tone={d().ordersOnHold > 0 ? 'Rose' : 'Neutral'}
          onClick={open(AdminRoute.Orders)}
        />
      </div>
      <div class="mp-kpi-grid">
        <KpiCard
          label={i18n.t('adm-kpi-pending-b2b')}
          value={d().pendingB2BCustomers}
          icon="Building"
          tone={d().pendingB2BCustomers > 0 ? 'Amber' : 'Emerald'}
          onClick={open(AdminRoute.Customers)}
        />
        <KpiCard
          label={i18n.t('adm-kpi-active-promos')}
          value={d().activePromoCodes}
          icon="Percent"
          tone="Brand"
          onClick={open(AdminRoute.Pricing)}
        />
        <KpiCard
          label={i18n.t('adm-kpi-catalog')}
          value={`${d().catalogCategoryCount} / ${d().catalogMaterialCount}`}
          icon="Layers"
          tone="Neutral"
          onClick={open(AdminRoute.Catalog)}
        />
      </div>

      <div class="mp-admin-split">
        <div class="mp-admin-split-right">
          <div class="mp-card">
            <div style={rowBetween}>
              <h2 style={{ ...sectionTitle, margin: '0' }}>{i18n.t('adm-dash-urgent-orders')}</h2>
              <Badge tone="Brand">{d().totalOrders}</Badge>
            </div>
            <Show
              when={d().recentOrders.length > 0}
              fallback={<p style={{ ...mutedText, margin: '0' }}>{i18n.t('adm-dash-no-orders')}</p>}
            >
              <div style={stackSm}>
                <For each={d().recentOrders}>{order => <RecentOrder state={state} order={order} />}</For>
              </div>
            </Show>
          </div>
        </div>

        <div class="mp-admin-split-left">
          <div class="mp-card">
            <div style={rowBetween}>
              <h2 style={{ ...sectionTitle, margin: '0' }}>{i18n.t('adm-dash-pending-customers')}</h2>
              <Badge tone={d().pendingB2BCustomers > 0 ? 'Amber' : 'Emerald'}>{d().pendingB2BCustomers}</Badge>
            </div>
            <Show
              when={d().pendingCustomers.length > 0}
              fallback={<p style={{ ...mutedText, margin: '0' }}>{i18n.t('adm-dash-no-pending-customers')}</p>}
            >
              <div style={stackSm}>
                <For each={d().pendingCustomers}>
                  {customer => <PendingCustomer state={state} customer={customer} />}
                </For>
              </div>
            </Show>
          </div>
        </div>
      </div>
    </div>
  )
}

function RecentOrder(props: { state: BackofficeState; order: OrderView }): JSX.Element {
  const { state, order } = props
  const { i18n } = state
  const tr = inlineCopy(i18n)
  const customer = order.customer.companyName ?? order.customer.fullName
  const needsAccept = order.status._tag === 'Placed' || order.status._tag === 'Confirmed'
  const lines = () => {
    const n = order.lines.length
    return tr(n === 1 ? '1 line' : `${n} lines`, `${n} pol.`)
  }
  return (
    <div class="mp-list-row">
      <div
        style={{
          'flex-direction': 'row',
          'align-items': 'center',
          gap: '12px',
          'min-width': '0',
          'flex-grow': '1',
          'flex-basis': '280px',
        }}
      >
        <Avatar name={customer} />
        <div style={{ ...stackXs, 'min-width': '0' }}>
          <div style={{ ...rowSm, 'flex-wrap': 'wrap' }}>
            <span style={{ 'font-weight': '800', 'font-size': '14px', color: Palette.ink }}>{order.orderNumber}</span>
            <Badge tone={orderStatusTone(order.status)}>{orderStatusLabel(order.status, i18n.language())}</Badge>
            <PaymentStatusBadge status={order.payment.status} lang={i18n.language()} />
          </div>
          <div style={smallText}>{`${customer} · ${lines()} · ${formatInstant(order.placedAt)}`}</div>
        </div>
      </div>
      <div style={{ ...rowSm, 'flex-shrink': '0', margin: '0 0 0 auto' }}>
        <span style={{ 'font-weight': '700', 'font-size': '14px', color: Palette.ink, 'white-space': 'nowrap' }}>
          {formatMoney(order.totals.grandTotalGross, order.totals.currency, i18n.language())}
        </span>
        <Show when={state.canIntake() && needsAccept}>
          <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(() => state.acceptOrder(order.id))}>
            <Icon name="Check" size={15} />
            <span>{i18n.t('adm-od-accept')}</span>
          </button>
        </Show>
        <button
          class="mp-btn mp-btn-secondary mp-btn-sm"
          onClick={() => run(() => state.navigate(AdminRoute.OrderDetail(order.id)))}
        >
          <span>{i18n.t('adm-orders-open')}</span>
          <Icon name="ChevronRight" size={15} />
        </button>
      </div>
    </div>
  )
}

function PendingCustomer(props: { state: BackofficeState; customer: CustomerView }): JSX.Element {
  const { state, customer } = props
  const { i18n } = state
  const { company, contact } = customer
  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '8px',
        padding: '12px 14px',
        'border-radius': '12px',
        'background-color': Palette.amberSoft,
        border: `1px solid ${Palette.amberBorder}`,
      }}
    >
      <div style={rowBetween}>
        <span style={{ 'font-weight': '700', 'font-size': '14px', color: Palette.ink }}>
          {company?.legalName ?? `${contact.firstName} ${contact.lastName}`}
        </span>
        <Badge tone="Amber">{customer.segment}</Badge>
      </div>
      <div style={smallText}>{`${contact.email}${company ? ` · IČO ${company.registrationNumber}` : ''}`}</div>
      <div style={rowSm}>
        <Show when={state.canManage()}>
          <button class="mp-btn mp-btn-primary mp-btn-sm" onClick={() => run(() => state.approveCustomer(customer.id))}>
            <Icon name="Check" size={15} />
            <span>{i18n.t('adm-cust-approve')}</span>
          </button>
        </Show>
        <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => run(() => state.openCustomer(customer.id))}>
          <span>{i18n.t('adm-orders-open')}</span>
          <Icon name="ChevronRight" size={15} />
        </button>
      </div>
    </div>
  )
}

const kpiColors: Record<BadgeTone, { accent: string; soft: string }> = {
  Brand: { accent: Palette.brand, soft: Palette.brandSoft },
  Emerald: { accent: Palette.emerald, soft: Palette.emeraldSoft },
  Amber: { accent: Palette.amber, soft: Palette.amberSoft },
  Rose: { accent: Palette.rose, soft: Palette.roseSoft },
  Neutral: { accent: Palette.inkSecondary, soft: Palette.surfaceAlt },
}

function KpiCard(props: {
  label: string
  value: string | number
  icon: IconName
  tone: BadgeTone
  onClick: () => unknown
}): JSX.Element {
  return (
    <button class="mp-kpi-card" onClick={() => run(props.onClick)}>
      <div
        style={{
          'flex-direction': 'row',
          'align-items': 'flex-start',
          'justify-content': 'space-between',
          gap: '10px',
        }}
      >
        <span style={{ ...smallText, 'font-weight': '600', color: Palette.inkSecondary, 'line-height': '1.35' }}>
          {props.label}
        </span>
        <div
          class="mp-kpi-icon"
          style={{ 'background-color': kpiColors[props.tone].soft, color: kpiColors[props.tone].accent }}
        >
          <Icon name={props.icon} size={17} />
        </div>
      </div>
      <span class="mp-kpi-value" style={{ color: props.tone === 'Rose' ? Palette.rose : Palette.ink }}>
        {props.value}
      </span>
    </button>
  )
}
