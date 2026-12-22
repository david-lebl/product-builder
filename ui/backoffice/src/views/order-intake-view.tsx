import { OrderPriority, type OrderStatus, type OrderStatusKind, OrderView } from '@mpb/ordering-core'
import { type Language, LocalizedString, NonEmptyString, type OrderId } from '@mpb/shared'
import {
  Badge,
  type Column,
  DataTable,
  type FilterGroup,
  makeTableState,
  Palette,
  ref,
  rowXs,
  run,
  smallText,
} from '@mpb/ui-kit'
import {
  formatInstant,
  formatMoney,
  Languages,
  orderStatusLabel,
  orderStatusTone,
  PaymentStatusBadge,
  PriorityBadge,
  paymentMethodLabel,
  priorityLabel,
} from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import { AdminRoute, type BackofficeState } from '../state/index.ts'
import { type OrderDetailTab, OrderDetailView } from './order-detail-view.tsx'
import { inlineCopy } from './view-helpers.tsx'

const queueStatuses: readonly OrderStatusKind[] = [
  'AwaitingPayment',
  'Confirmed',
  'Accepted',
  'InProduction',
  'ReadyForDispatch',
  'Dispatched',
  'OnHold',
  'Completed',
  'Cancelled',
]

/** The label does not depend on the reason, so any will do. */
const statusKindLabel = (kind: OrderStatusKind, lang: Language): string =>
  orderStatusLabel({ _tag: kind, reason: NonEmptyString.unsafe('-') } as OrderStatus, lang)

/** Number of lines on which the customer left production instructions (prepress must read them). */
const linesWithInstructions = (order: OrderView): number =>
  order.lines.filter(line => line.productionNote !== undefined).length

const customerName = (order: OrderView): string => order.customer.companyName ?? order.customer.fullName

const twoLines: JSX.CSSProperties = { 'flex-direction': 'column', gap: '2px' }
const strong: JSX.CSSProperties = { 'font-weight': '800', color: Palette.ink }

/** Order intake queue as a master/detail `DataTable`: search (order number, customer, e-mail, instructions), filters by
 * intake status, payment, priority and customer instructions; priority and calculated production deadline. A row opens
 * `OrderDetailView` in the resizable pane, "Full View" opens it on its own page.
 */
export function OrderIntakeView(props: { state: BackofficeState }): JSX.Element {
  const { state } = props
  const { i18n } = state
  const tr = inlineCopy(i18n)
  const lang = i18n.language
  const tableState = state.remember('orders.table', () =>
    makeTableState<OrderId>({ defaultSort: { columnId: 'number', ascending: false }, pageSize: 10 }),
  )
  const detailTab = state.remember('orders.detail-tab', () => ref<OrderDetailTab>('Items'))

  const columns = (): Column<OrderView>[] => [
    {
      id: 'number',
      header: tr('Order #', 'Číslo obj.'),
      sortKey: o => o.orderNumber,
      cell: o => (
        <div style={twoLines}>
          <span style={strong}>{o.orderNumber}</span>
          <span style={smallText}>{formatInstant(o.placedAt)}</span>
        </div>
      ),
    },
    {
      id: 'customer',
      header: tr('Customer', 'Zákazník'),
      sortKey: customerName,
      cell: o => (
        <div style={twoLines}>
          <span style={{ 'font-weight': '600', color: Palette.ink }}>{customerName(o)}</span>
          <span style={smallText}>{o.customer.email}</span>
        </div>
      ),
    },
    {
      id: 'deadline',
      header: tr('Priority & Deadline', 'Priorita a termín'),
      numericSortKey: o => Date.parse(OrderView.calculatedDeadline(o)),
      cell: o => (
        <div style={{ 'flex-direction': 'column', gap: '3px' }}>
          <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
            <PriorityBadge priority={OrderView.priority(o)} lang={lang()} />
            <Show when={OrderView.hasMixedSpeeds(o)}>
              <Badge tone="Amber">{tr('Mixed', 'Smíšené')}</Badge>
            </Show>
          </div>
          <span style={{ ...smallText, 'font-weight': '600' }}>{formatInstant(OrderView.calculatedDeadline(o))}</span>
        </div>
      ),
    },
    {
      id: 'status',
      header: tr('Intake Status', 'Stav příjmu'),
      sortKey: o => orderStatusLabel(o.status, lang()),
      cell: o => <Badge tone={orderStatusTone(o.status)}>{orderStatusLabel(o.status, lang())}</Badge>,
    },
    {
      id: 'payment',
      header: tr('Payment', 'Platba'),
      sortKey: o => o.payment.status,
      cell: o => (
        <div style={twoLines}>
          <PaymentStatusBadge status={o.payment.status} lang={lang()} />
          <span style={smallText}>{paymentMethodLabel(o.payment.method, lang())}</span>
        </div>
      ),
    },
    {
      id: 'items',
      header: tr('Items', 'Položky'),
      numericSortKey: o => o.lines.length,
      cell: o => {
        const withNotes = linesWithInstructions(o)
        return (
          <div style={{ 'flex-direction': 'column', gap: '3px' }}>
            <span style={{ 'font-size': '12px', color: Palette.inkSecondary }}>
              {o.lines.map(l => `${LocalizedString.text(l.product.categoryName, lang())} ×${l.runQuantity}`).join(', ')}
            </span>
            <Show when={withNotes > 0}>
              <div class="mp-intake-instructions" style={{ 'align-self': 'flex-start' }}>
                <Badge tone="Amber">
                  {tr(`Customer instructions · ${withNotes}`, `Pokyny zákazníka · ${withNotes}`)}
                </Badge>
              </div>
            </Show>
          </div>
        )
      },
    },
    {
      id: 'total',
      header: tr('Total', 'Celkem'),
      numericSortKey: o => o.totals.grandTotalGross,
      alignRight: true,
      cell: o => <span style={strong}>{formatMoney(o.totals.grandTotalGross, o.totals.currency, lang())}</span>,
    },
  ]

  const filterGroups = (): FilterGroup<OrderView>[] => [
    {
      id: 'status',
      label: tr('Intake Status', 'Stav příjmu'),
      options: queueStatuses.map(kind => ({
        id: kind,
        label: statusKindLabel(kind, lang()),
        predicate: o => o.status._tag === kind,
      })),
    },
    {
      id: 'payment',
      label: tr('Payment Status', 'Stav platby'),
      options: [
        { id: 'Paid', label: tr('Paid', 'Zaplaceno'), predicate: o => o.payment.status === 'Confirmed' },
        {
          id: 'Unpaid',
          label: tr('Unpaid', 'Nezaplaceno'),
          predicate: o => o.payment.status === 'Pending' || o.payment.status === 'Authorized',
        },
        { id: 'Failed', label: tr('Failed', 'Selhalo'), predicate: o => o.payment.status === 'Failed' },
      ],
    },
    {
      id: 'priority',
      label: tr('Priority', 'Priorita'),
      options: OrderPriority.options.map(priority => ({
        id: priority,
        label: priorityLabel(priority, lang()),
        predicate: o => OrderView.priority(o) === priority,
      })),
    },
    {
      id: 'instructions',
      label: tr('Customer instructions', 'Pokyny zákazníka'),
      options: [
        { id: 'With', label: tr('With instructions', 'S pokyny'), predicate: o => linesWithInstructions(o) > 0 },
        {
          id: 'Without',
          label: tr('Without instructions', 'Bez pokynů'),
          predicate: o => linesWithInstructions(o) === 0,
        },
      ],
    },
  ]

  return (
    <DataTable<OrderView, OrderId>
      tableId="orders.intake"
      title={<span>{i18n.t('adm-orders-title')}</span>}
      subtitle={<span>{i18n.t('adm-orders-subtitle')}</span>}
      rows={state.orders()}
      rowKey={o => o.id}
      columns={columns()}
      state={tableState}
      searchPlaceholder={tr(
        'Search order #, customer, company, email, or instructions...',
        'Hledat číslo objednávky, zákazníka, firmu, e-mail nebo pokyny...',
      )}
      matchesSearch={(o, query) =>
        [
          o.orderNumber,
          o.customer.fullName,
          o.customer.email,
          o.customer.companyName,
          ...o.lines.map(l => l.productionNote),
        ].some(text => text?.toLowerCase().includes(query))
      }
      filterGroups={filterGroups()}
      onRowSelect={o => {
        state.selectedOrder.set(o)
        return state.refreshOrderDetail(o.id)
      }}
      renderDetail={() => <OrderDetailView state={state} embedded detailTab={detailTab} />}
      detailTitle={o => `${tr('Order', 'Objednávka')} · ${o.orderNumber}`}
      onOpenFullScreen={o => state.navigate(AdminRoute.OrderDetail(o.id))}
      headerExtra={
        <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => run(() => state.refreshOrders())}>
          {i18n.t('adm-refresh')}
        </button>
      }
      emptyMessage={tr('No orders match the current filters.', 'Aktuálním filtrům neodpovídají žádné objednávky.')}
      locale={Languages.toLocale(lang())}
    />
  )
}
