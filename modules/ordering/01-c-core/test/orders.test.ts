import {
  ArtworkId,
  ComponentKey,
  CustomerId,
  createEventBus,
  EmployeeId,
  Instant,
  Money,
  Quantity,
  Result,
  TaxRate,
} from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  createOrderService,
  type DeliverySelection,
  OrderAccessKey,
  type OrderActor,
  type OrderingEvent,
  OrderLineId,
  type OrderStatus,
} from '../src/index.ts'
import { Order } from '../src/ports.ts'
import { address, customer, guest, orderRepository, placeCmd, sampleLine, text } from './fixtures.ts'

const now = Instant.unsafe('2026-03-10T10:00:00Z')
const key = OrderAccessKey.unsafe('test-access-key-0001')
const system: OrderActor = { _tag: 'System' }
const staff = EmployeeId.unsafe('emp-intake-1')
const staffName = text('Operations Lead')
const get = async <A, E>(r: Promise<Result<A, E>>): Promise<A> => Result.orThrow(await r)

const setup = () => {
  const bus = createEventBus()
  const events = bus.subscribe()
  return {
    orders: createOrderService({ orders: orderRepository(), eventBus: bus }),
    drain: () => events.drain() as OrderingEvent[],
  }
}
const eventsOf = <T extends OrderingEvent['_tag']>(events: OrderingEvent[], tag: T) =>
  events.filter((e): e is Extract<OrderingEvent, { _tag: T }> => e._tag === tag)

describe('placing orders', () => {
  const courier: DeliverySelection = {
    _tag: 'Courier',
    serviceId: text('ppl-standard'),
    shippingAddress: address,
    shippingFeeNet: Money.unsafe(100),
    shippingTaxRate: TaxRate.czStandard,
  }

  it('rejects unapproved invoices, computes shipping VAT and confirms approved invoices at once', () => {
    const cmd = placeCmd('ord-unapp', 'ORD-2026-0001', { delivery: courier, paymentMethod: 'InvoiceOnAccount' })
    expect(Order.place(cmd, now, key)).toEqual({
      ok: false,
      error: { _tag: 'InvoiceNotAllowed', customerEmail: customer.email },
    })
    const order = Result.orThrow(Order.place({ ...cmd, invoiceApproved: true }, now, key))
    expect(order.status).toEqual({ _tag: 'Confirmed' })
    expect(order.payment.status).toBe('Authorized')
    // Lines net 1000 (tax 210), shipping net 100 (tax 21)
    expect(order.totals.taxTotal.toString()).toBe('231')
    expect(order.totals.grandTotalGross.toString()).toBe('1331')
  })

  it('rejects mixed currencies and empty orders', () => {
    const lines = [sampleLine('a'), sampleLine('b', { currency: 'EUR' })]
    expect(Order.place(placeCmd('o', 'n', { lines }), now, key)).toMatchObject({
      error: { _tag: 'CurrencyMismatch', expected: 'CZK', actual: 'EUR' },
    })
    expect(Order.place(placeCmd('o', 'n', { lines: [] }), now, key)).toMatchObject({ error: { _tag: 'EmptyCart' } })
  })
})

describe('order service', () => {
  it('enforces the state machine, emits events and lists orders by customer', async () => {
    const { orders, drain } = setup()
    const { id, status } = await get(
      orders.placeOrder(placeCmd('ord-card', 'ORD-2026-0002', { paymentMethod: 'Card' })),
    )
    expect(status).toEqual({ _tag: 'AwaitingPayment' })
    expect((await orders.listOrdersByCustomer(customer.customerId!)).map(o => o.id)).toEqual([id])
    // No production before payment
    expect(await orders.markInProduction(id)).toEqual({
      ok: false,
      error: {
        _tag: 'InvalidStatusTransition',
        orderId: id,
        from: { _tag: 'AwaitingPayment' },
        to: { _tag: 'InProduction' },
      },
    })
    expect((await get(orders.confirmPayment(id, 'STRIPE-999'))).status).toEqual({ _tag: 'Confirmed' })
    expect((await get(orders.markInProduction(id))).status).toEqual({ _tag: 'InProduction' })
    // No cancellation once in production
    expect((await orders.cancel(id, text('Changed mind'))).ok).toBe(false)
    expect((await get(orders.markReadyForDispatch(id))).status).toEqual({ _tag: 'ReadyForDispatch' })
    expect((await get(orders.markDispatched(id))).status).toEqual({ _tag: 'Dispatched' })
    expect((await get(orders.complete(id))).status).toEqual({ _tag: 'Completed' })

    const events = drain()
    // Payment confirmation: payment change, status change, then the production hand-off.
    expect(events.slice(0, 4).map(e => e._tag)).toEqual([
      'OrderPlaced',
      'OrderStatusChanged',
      'OrderPaymentStatusChanged',
      'OrderConfirmed',
    ])
    expect(eventsOf(events, 'OrderPaymentStatusChanged').map(e => [e.from, e.to])).toEqual([['Pending', 'Confirmed']])
    expect(eventsOf(events, 'OrderConfirmed').map(e => e.orderId)).toEqual([id])
    // Every transition is announced once, `System` ones included; refused ones are not.
    expect(eventsOf(events, 'OrderStatusChanged').map(e => [e.from._tag, e.to._tag, e.actor])).toEqual([
      ['AwaitingPayment', 'Confirmed', system],
      ['Confirmed', 'InProduction', system],
      ['InProduction', 'ReadyForDispatch', system],
      ['ReadyForDispatch', 'Dispatched', system],
      ['Dispatched', 'Completed', system],
    ])
  })

  it("guest orders get a link key that opens them; customers' orders get none", async () => {
    const { orders } = setup()
    const opened = await get(orders.placeOrder(placeCmd('ord-guest', 'ORD-2026-0010', { customer: guest })))
    const own = await get(orders.placeOrder(placeCmd('ord-cust', 'ORD-2026-0011')))
    const other = await get(orders.placeOrder(placeCmd('ord-guest-2', 'ORD-2026-0010', { customer: guest })))
    const link = opened.accessKey!
    expect((await get(orders.getOrderByAccessKey(link))).id).toBe('ord-guest')
    expect(own.accessKey).toBeUndefined()
    expect(await orders.getOrderByAccessKey(OrderAccessKey.unsafe('no-such-order-link-key'))).toEqual({
      ok: false,
      error: { _tag: 'OrderLinkNotFound' },
    })
    // Keys are random and URL-safe: every guest order has its own.
    expect(other.accessKey).toBeDefined()
    expect(other.accessKey).not.toBe(link)
    expect(OrderAccessKey.of(link).ok).toBe(true)
    expect(OrderAccessKey.of('too-short').ok).toBe(false)
    expect(OrderAccessKey.of('has spaces in it okay?').ok).toBe(false)
  })

  it('linkGuestOrderToCustomer attaches a guest order to an account and revokes its access key', async () => {
    const { orders } = setup()
    const placed = await get(orders.placeOrder(placeCmd('ord-guest-link', 'ORD-2026-0012', { customer: guest })))
    const target = CustomerId.unsafe('cust-target-1')
    const actor: OrderActor = { _tag: 'Customer', customerId: target, name: text('Target Customer') }
    const linked = await get(orders.linkGuestOrderToCustomer(placed.accessKey!, target, actor))
    // Frozen checkout contact details are preserved.
    expect(linked.customer).toEqual({ ...placed.customer, customerId: target })
    expect(linked.accessKey).toBeUndefined()
    expect(linked.statusHistory.at(-1)).toMatchObject({ actor, note: 'Order linked to customer account' })
    expect((await orders.listOrdersByCustomer(target)).map(o => o.id)).toEqual([placed.id])
    const gone = { ok: false, error: { _tag: 'OrderLinkNotFound' } }
    expect(await orders.getOrderByAccessKey(placed.accessKey!)).toEqual(gone)
    expect(await orders.linkGuestOrderToCustomer(placed.accessKey!, target, actor)).toEqual(gone)
  })

  it('staff intake: accept, hold / resume, payment, manual stages, notes and filters', async () => {
    const { orders } = setup()
    const { id, status } = await get(orders.placeOrder(placeCmd('ord-intake-1', 'ORD-2026-0101')))
    expect(status).toEqual({ _tag: 'AwaitingPayment' })
    const accepted = await get(orders.acceptOrder(id, staff, staffName, 'Checked artwork and stock'))
    expect(accepted.status).toEqual({ _tag: 'Accepted' })
    const paid = await get(orders.confirmPaymentByStaff(id, staff, staffName, 'WIRE-771'))
    expect(paid.status).toEqual({ _tag: 'Accepted' })
    expect(paid.payment.status).toBe('Confirmed')
    const held = await get(orders.putOnHold(id, staff, staffName, text('Waiting for bleed fix')))
    expect(held.status).toEqual({ _tag: 'OnHold', reason: 'Waiting for bleed fix' })
    expect('previousStatusBeforeHold' in held).toBe(false)
    const resumed = await get(orders.resumeFromHold(id, staff, staffName, 'Corrected PDF received'))
    expect(resumed.status).toEqual({ _tag: 'Accepted' })
    const noted = await get(orders.addInternalNote(id, staff, staffName, text('Customer picks up after 16:00')))
    expect(noted.internalNotes).toHaveLength(1)
    const advance = (tag: 'InProduction' | 'ReadyForDispatch' | 'Completed', note?: string) =>
      get(orders.advanceStage(id, { _tag: tag }, staff, staffName, note))
    expect((await advance('InProduction', 'Press #2')).status).toEqual({ _tag: 'InProduction' })
    expect((await advance('ReadyForDispatch')).status).toEqual({ _tag: 'ReadyForDispatch' })
    const completed = await advance('Completed', 'Handed over at reception')
    expect(completed.status).toEqual({ _tag: 'Completed' })
    expect(completed.statusHistory).toHaveLength(8)
    for (const filter of [
      { statuses: ['Completed' as const] },
      { query: '0101' },
      { paymentStatus: 'Confirmed' as const },
    ])
      expect((await orders.listOrders(filter)).map(o => o.id)).toEqual([id])
    expect(await orders.resumeFromHold(id, staff, staffName)).toEqual({
      ok: false,
      error: { _tag: 'OrderNotOnHold', orderId: id, currentStatus: { _tag: 'Completed' } },
    })
  })

  it('staff edit a line: price follows the quantity, totals and history are updated', async () => {
    const { orders } = setup()
    const { id } = await get(orders.placeOrder(placeCmd('ord-edit', 'ORD-1')))
    const lineId = OrderLineId.unsafe('l1')
    const edited = await get(
      orders.editOrderLine(
        {
          orderId: id,
          lineId,
          runQuantity: Quantity.unsafe(250),
          copies: Quantity.unsafe(3),
          speed: 'Express',
          specNote: { _tag: 'Some', value: ' Pantone 286C ' },
        },
        staff,
      ),
    )
    expect(edited.lines[0]!.price.netAmount.toString()).toBe('500')
    expect(edited.lines[0]!.specNote).toBe('Pantone 286C')
    expect([edited.totals.linesNetTotal, edited.totals.grandTotalGross].map(String)).toEqual(['1500', '1815'])
    expect(edited.statusHistory.at(-1)?.note).toBe(
      'Edited line Business Cards: qty 500→250, copies 1→3, speed Standard→Express, specification note updated',
    )
    const cleared = await get(orders.editOrderLine({ orderId: id, lineId, specNote: { _tag: 'None' } }, staff))
    expect(cleared.lines[0]!.specNote).toBeUndefined()
    const same = await get(orders.editOrderLine({ orderId: id, lineId }, staff))
    expect(same.statusHistory.at(-1)?.note).toBe('Edited line Business Cards: no changes')
    await get(orders.cancelByStaff(id, staff, undefined, text('Duplicate')))
    expect(await orders.editOrderLine({ orderId: id, lineId }, staff)).toMatchObject({
      error: { _tag: 'OrderNotEditable', status: { _tag: 'Cancelled', reason: 'Duplicate' } },
    })
  })

  it('markPaymentStatus records the change and confirms a waiting order', async () => {
    const { orders, drain } = setup()
    const { id } = await get(orders.placeOrder(placeCmd('ord-pay', 'ORD-1')))
    const paid = await get(orders.markPaymentStatus(id, 'Confirmed', staff, staffName, 'TX-1'))
    expect(paid.status).toEqual({ _tag: 'Confirmed' })
    expect(paid.payment).toMatchObject({ status: 'Confirmed', externalReference: 'TX-1' })
    expect(paid.payment.confirmedAt).toBeDefined()
    expect(paid.statusHistory.at(-1)?.note).toBe('Payment marked as Paid (TX-1)')
    const unpaid = await get(orders.markPaymentStatus(id, 'Pending', staff, staffName, ' '))
    expect(unpaid.status).toEqual({ _tag: 'Confirmed' })
    expect(unpaid.payment).toMatchObject({ status: 'Pending', externalReference: 'TX-1' })
    expect(unpaid.payment.confirmedAt).toBeUndefined()
    expect(eventsOf(drain(), 'OrderConfirmed')).toHaveLength(1)
    await get(orders.cancel(id, text('No payment')))
    expect(await orders.markPaymentStatus(id, 'Confirmed', staff)).toMatchObject({
      error: { _tag: 'OrderAlreadyCancelled' },
    })
    expect((await get(orders.markPaymentStatus(id, 'Refunded', staff))).payment.status).toBe('Refunded')
  })

  it('artwork and production notes of a line', async () => {
    const { orders } = setup()
    const { id } = await get(orders.placeOrder(placeCmd('ord-art', 'ORD-1')))
    const lineId = OrderLineId.unsafe('l1')
    const art = ArtworkId.unsafe('art-new')
    const attached = await get(orders.attachArtwork(id, 0, ComponentKey.Main, art))
    expect(attached.lines[0]!.artworkIds).toEqual({ main: art })
    expect(await orders.attachArtwork(id, 1, ComponentKey.Main, art)).toMatchObject({
      error: { _tag: 'OrderLineNotFound', lineId: 'index-1' },
    })
    const noted = await get(orders.updateLineProductionNote(id, lineId, ' Logo first ', system))
    expect(noted.lines[0]!.productionNote).toBe('Logo first')
    expect(noted.statusHistory.at(-1)?.note).toBe('Production instructions updated for line Business Cards')
    const unchanged = await get(orders.updateLineProductionNote(id, lineId, 'Logo first', system))
    expect(unchanged.statusHistory).toHaveLength(noted.statusHistory.length)
    const removed = await get(orders.updateLineProductionNote(id, lineId, undefined, system))
    expect(removed.statusHistory.at(-1)?.note).toBe('Production instructions removed for line Business Cards')
    await get(orders.acceptOrder(id, staff))
    const locked: OrderStatus = { _tag: 'Accepted' }
    expect(await orders.updateLineProductionNote(id, lineId, 'Late', system)).toEqual({
      ok: false,
      error: { _tag: 'ProductionNoteLocked', orderId: id, status: locked },
    })
  })
})
