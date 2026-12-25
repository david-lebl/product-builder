import type { OrderView } from '@mpb/ordering-core'
import type { ArtworkId } from '@mpb/shared'
import {
  ConfirmDialog,
  ConfirmDialogHandle,
  mutedText,
  Palette,
  type Ref,
  ref,
  rowBetween,
  stackMd,
  TabBar,
} from '@mpb/ui-kit'
import { createMemo, type JSX, Match, Show, Switch } from 'solid-js'
import type { BackofficeState } from '../state/index.ts'
import { OrderArtwork } from './order-detail/order-artwork.tsx'
import type { OrderDetailContext } from './order-detail/order-detail-context.ts'
import { orderDialogs } from './order-detail/order-dialogs.ts'
import { BackToOrders, OrderHeader, StatusBanner, SummaryStrip } from './order-detail/order-header.tsx'
import { OrderLines } from './order-detail/order-lines.tsx'
import {
  CustomerSection,
  NotesSection,
  PaymentSection,
  TimelineSection,
  TotalsSection,
} from './order-detail/order-sections.tsx'
import { inlineCopy } from './view-helpers.tsx'

export type OrderDetailTab = 'Items' | 'Artwork' | 'CustomerPayment' | 'NotesHistory'

const nextGroup: JSX.CSSProperties = { padding: '12px 0 0 0', 'border-top': `1px solid ${Palette.edge}` }

/** Order detail & manual intake workspace of `state.selectedOrder`: header with the next lifecycle step, lines, artwork
 * review, payment, customer, notes and history.
 *   - `embedded` (master/detail pane): one scrollable column behind compact sub-tabs
 *   - full page (`AdminRoute.OrderDetail`): two columns of cards, with a way back to the queue
 */
export function OrderDetailView(props: {
  state: BackofficeState
  embedded?: boolean
  /** The open sub-tab, when it should outlive this view. */
  detailTab?: Ref<OrderDetailTab>
}): JSX.Element {
  const { state } = props
  const tr = inlineCopy(state.i18n)
  // The full page waits for its own order rather than flashing the one opened before.
  const order = createMemo(() => {
    const selected = state.selectedOrder()
    const route = state.route()
    return !props.embedded && route._tag === 'OrderDetail' && route.orderId !== selected?.id ? undefined : selected
  })
  return (
    <Show
      when={order()?.id}
      keyed
      fallback={
        <div class="mp-card">
          <div style={rowBetween}>
            <span style={mutedText}>{tr('Loading order...', 'Načítání objednávky...')}</span>
            <Show when={!props.embedded}>
              <BackToOrders ctx={{ state }} />
            </Show>
          </div>
        </div>
      }
    >
      {id => {
        // A closing detail is asked once more before it is disposed: it keeps the last state of its order.
        const own = createMemo<OrderView>(previous => (order()?.id === id ? order()! : previous), order()!)
        return (
          <OrderDetail
            state={state}
            order={own}
            embedded={props.embedded ?? false}
            tab={props.detailTab ?? ref<OrderDetailTab>('Items')}
          />
        )
      }}
    </Show>
  )
}

function OrderDetail(props: {
  state: BackofficeState
  order: () => OrderView
  embedded: boolean
  tab: Ref<OrderDetailTab>
}): JSX.Element {
  const { state, order, tab } = props
  const tr = inlineCopy(state.i18n)
  const dialog = new ConfirmDialogHandle()
  const ctx: OrderDetailContext = {
    state,
    order,
    artworks: state.selectedOrderArtwork,
    lang: state.i18n.language,
    tr,
    dialog,
    dialogs: orderDialogs(state, dialog, tr),
    fixTarget: ref<ArtworkId | undefined>(undefined),
    expandedRevisions: ref<readonly ArtworkId[]>([]),
  }

  const tabbed = () => (
    <div style={stackMd}>
      <TabBar<OrderDetailTab>
        compact
        items={[
          { value: 'Items', label: tr('Items', 'Položky'), count: order().lines.length },
          { value: 'Artwork', label: tr('Artwork', 'Tisková data'), count: ctx.artworks().length },
          { value: 'CustomerPayment', label: tr('Customer & Pay', 'Zákazník a platba') },
          {
            value: 'NotesHistory',
            label: tr('Notes & History', 'Poznámky a historie'),
            count: order().internalNotes.length + order().statusHistory.length,
          },
        ]}
        active={tab()}
        onSelect={tab.set}
      />
      <Switch>
        <Match when={tab() === 'Items'}>
          <div style={stackMd}>
            <OrderLines ctx={ctx} />
            <div style={nextGroup}>
              <TotalsSection ctx={ctx} />
            </div>
          </div>
        </Match>
        <Match when={tab() === 'Artwork'}>
          <OrderArtwork ctx={ctx} />
        </Match>
        <Match when={tab() === 'CustomerPayment'}>
          <div style={stackMd}>
            <PaymentSection ctx={ctx} />
            <div style={nextGroup}>
              <CustomerSection ctx={ctx} />
            </div>
          </div>
        </Match>
        <Match when={tab() === 'NotesHistory'}>
          <div style={stackMd}>
            <NotesSection ctx={ctx} />
            <div style={nextGroup}>
              <TimelineSection ctx={ctx} />
            </div>
          </div>
        </Match>
      </Switch>
    </div>
  )

  const cards = () => (
    <div class="mp-admin-split">
      <div class="mp-admin-split-right">
        <div class="mp-card">
          <OrderLines ctx={ctx} />
        </div>
        <div class="mp-card">
          <OrderArtwork ctx={ctx} />
        </div>
      </div>
      <div class="mp-admin-split-left">
        <div class="mp-card">
          <PaymentSection ctx={ctx} />
        </div>
        <div class="mp-card">
          <CustomerSection ctx={ctx} />
        </div>
        <div class="mp-card">
          <TotalsSection ctx={ctx} />
        </div>
        <div class="mp-card">
          <NotesSection ctx={ctx} />
        </div>
        <div class="mp-card">
          <TimelineSection ctx={ctx} />
        </div>
      </div>
    </div>
  )

  return (
    <>
      <div style={{ ...stackMd, width: '100%' }}>
        <OrderHeader ctx={ctx} embedded={props.embedded} />
        <StatusBanner ctx={ctx} />
        <SummaryStrip ctx={ctx} />
        <Show when={props.embedded} fallback={cards()}>
          {tabbed()}
        </Show>
      </div>
      <ConfirmDialog handle={dialog} />
    </>
  )
}
