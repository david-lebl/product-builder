import type { OrderView } from '@mpb/ordering-core'
import { Badge, EmptyState, Icon, labelStyle, Palette, rowWrap, rowXs, run, smallText, stackSm } from '@mpb/ui-kit'
import { formatMoney, orderStatusLabel, orderStatusTone, PaymentStatusBadge } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import { AdminRoute, type BackofficeState } from '../../state/index.ts'
import { textsOf } from '../manager-parts.tsx'
import { formatDate, type OrderStats } from './customer-format.ts'

/** The customer's orders, newest first; a row opens the order. */
export function CustomerOrdersTab(props: {
  state: BackofficeState
  orders: readonly OrderView[]
  stats: OrderStats
}): JSX.Element {
  const t = textsOf(props.state.i18n)
  return (
    <Show
      when={props.orders.length > 0}
      fallback={
        <EmptyState
          icon="Inbox"
          title={t.pick('No orders yet', 'Zatím žádné objednávky')}
          description={t.pick(
            'Orders placed by this customer will appear here.',
            'Objednávky zákazníka se zde zobrazí po jejich odeslání.',
          )}
        />
      }
    >
      <div style={stackSm}>
        <div style={rowWrap}>
          <span style={labelStyle}>
            {t.pick(
              `${props.stats.count} orders · ${props.stats.openCount} in progress`,
              `${props.stats.count} objednávek · ${props.stats.openCount} rozpracovaných`,
            )}
          </span>
        </div>
        <For each={props.orders}>
          {order => (
            <button
              class="mp-cust-order-row"
              onClick={() => run(() => props.state.navigate(AdminRoute.OrderDetail(order.id)))}
            >
              <div
                style={{
                  'flex-direction': 'column',
                  gap: '4px',
                  'min-width': '0',
                  'flex-grow': '1',
                  'align-items': 'flex-start',
                }}
              >
                <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
                  <span style={{ 'font-weight': '700', color: Palette.ink }}>{order.orderNumber}</span>
                  <span style={smallText}>{formatDate(order.placedAt)}</span>
                </div>
                <div style={{ ...rowXs, 'flex-wrap': 'wrap' }}>
                  <Badge tone={orderStatusTone(order.status)}>{orderStatusLabel(order.status, t.lang())}</Badge>
                  <PaymentStatusBadge status={order.payment.status} lang={t.lang()} />
                </div>
              </div>
              <span class="mp-num" style={{ 'font-weight': '700', color: Palette.ink }}>
                {formatMoney(order.totals.grandTotalGross, order.totals.currency, t.lang())}
              </span>
              <Icon name="ChevronRight" size={16} />
            </button>
          )}
        </For>
      </div>
    </Show>
  )
}
