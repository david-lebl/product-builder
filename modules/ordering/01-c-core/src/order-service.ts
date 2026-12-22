import {
  type AsyncResult,
  deepEqual,
  type EmployeeId,
  type EventBus,
  err,
  Instant,
  type NonEmptyString,
  type OrderId,
  ok,
  type Result,
} from '@mpb/shared'
import type { OrderingEvent } from './events.ts'
import { OrderAccessKey } from './ids.ts'
import type { OrderActor, OrderError, OrderStatus, OrderView } from './orders.ts'
import { Order, type OrderRepository } from './ports.ts'
import type { OrderService } from './services.ts'

const System: OrderActor = { _tag: 'System' }
const employee = (employeeId: EmployeeId, name: NonEmptyString | undefined): OrderActor => ({
  _tag: 'Employee',
  employeeId,
  name,
})

export function createOrderService(deps: {
  readonly orders: OrderRepository
  readonly eventBus: EventBus
}): OrderService {
  const { orders, eventBus } = deps
  const publish = (event: OrderingEvent) => eventBus.publish(event)

  /** Loads the order, applies `f`, saves the result and announces what changed. Every mutation of a placed order goes
   * through here, so each status or payment change is published exactly once, whichever entry point caused it.
   */
  const change = async (
    orderId: OrderId,
    f: (order: Order, now: Instant) => Result<Order, OrderError>,
  ): AsyncResult<OrderView, OrderError> => {
    const now = Instant.now()
    const before = await orders.findById(orderId)
    if (!before) return err({ _tag: 'OrderNotFound', orderId })
    const after = f(before, now)
    if (!after.ok) return after
    await orders.save(after.value)
    await publishChanges(before, after.value, now)
    return ok(Order.toView(after.value))
  }

  const publishChanges = async (before: Order, after: Order, now: Instant) => {
    const common = { orderId: after.id, orderNumber: after.orderNumber, occurredAt: now }
    const statusChanged = !deepEqual(before.status, after.status)
    if (statusChanged) {
      const recorded = after.statusHistory.at(-1)
      await publish({
        _tag: 'OrderStatusChanged',
        ...common,
        from: before.status,
        to: after.status,
        actor: recorded?.actor ?? System,
        note: recorded?.note,
      })
    }
    if (before.payment.status !== after.payment.status)
      await publish({
        _tag: 'OrderPaymentStatusChanged',
        ...common,
        method: after.payment.method,
        from: before.payment.status,
        to: after.payment.status,
      })
    if (statusChanged && after.status._tag === 'Confirmed')
      await publish({ _tag: 'OrderConfirmed', ...common, lines: after.lines })
  }

  const transition = (orderId: OrderId, next: OrderStatus, actor: OrderActor, note?: string) =>
    change(orderId, (o, now) => Order.transitionTo(o, next, actor, note, now))

  const service: OrderService = {
    async placeOrder(cmd) {
      const now = Instant.now()
      const placed = Order.place(cmd, now, OrderAccessKey.generate())
      if (!placed.ok) return placed
      const order = placed.value
      await orders.save(order)
      const common = { orderId: order.id, orderNumber: order.orderNumber, occurredAt: now }
      await publish({
        _tag: 'OrderPlaced',
        ...common,
        customerId: order.customer.customerId,
        grandTotalGross: order.totals.grandTotalGross,
        currency: order.totals.currency,
      })
      if (order.status._tag === 'Confirmed') await publish({ _tag: 'OrderConfirmed', ...common, lines: order.lines })
      return ok(Order.toView(order))
    },

    confirmPayment: (orderId, reference) => change(orderId, (o, now) => Order.confirmPayment(o, reference, now)),
    markInProduction: orderId => transition(orderId, { _tag: 'InProduction' }, System),
    markReadyForDispatch: orderId => transition(orderId, { _tag: 'ReadyForDispatch' }, System),
    markDispatched: orderId => transition(orderId, { _tag: 'Dispatched' }, System),
    complete: orderId => transition(orderId, { _tag: 'Completed' }, System),
    cancel: (orderId, reason) => transition(orderId, { _tag: 'Cancelled', reason }, System, reason),

    async getOrder(orderId) {
      const order = await orders.findById(orderId)
      return order ? ok(Order.toView(order)) : err({ _tag: 'OrderNotFound', orderId })
    },

    async getOrderByAccessKey(key) {
      const order = await orders.findByAccessKey(key)
      return order ? ok(Order.toView(order)) : err({ _tag: 'OrderLinkNotFound' })
    },

    async linkGuestOrderToCustomer(key, customerId, actor) {
      const before = await orders.findByAccessKey(key)
      if (!before) return err({ _tag: 'OrderLinkNotFound' })
      const after = Order.linkToCustomer(before, customerId, actor, Instant.now())
      if (!after.ok) return after
      await orders.save(after.value)
      return ok(Order.toView(after.value))
    },

    listOrdersByCustomer: customerId => service.listOrders({ customerId }),
    listOrders: async (filter = {}) => (await orders.search({ statuses: [], ...filter })).map(Order.toView),

    acceptOrder: (orderId, by, byName, note) =>
      change(orderId, (o, now) => Order.accept(o, employee(by, byName), note, now)),
    putOnHold: (orderId, by, byName, reason) =>
      change(orderId, (o, now) => Order.putOnHold(o, reason, employee(by, byName), now)),
    resumeFromHold: (orderId, by, byName, note) =>
      change(orderId, (o, now) => Order.resumeFromHold(o, employee(by, byName), note, now)),

    advanceStage(orderId, target, by, byName, note) {
      switch (target._tag) {
        case 'OnHold':
          return service.putOnHold(orderId, by, byName, target.reason)
        case 'Cancelled':
          return service.cancelByStaff(orderId, by, byName, target.reason)
        default:
          return transition(orderId, target, employee(by, byName), note)
      }
    },

    confirmPaymentByStaff: (orderId, by, byName, reference) =>
      change(orderId, (o, now) => Order.confirmPayment(o, reference, now, employee(by, byName))),
    markPaymentStatus: (orderId, status, by, byName, reference) =>
      change(orderId, (o, now) => Order.setPaymentStatus(o, status, reference, now, employee(by, byName))),
    editOrderLine: (cmd, by, byName) =>
      change(cmd.orderId, (o, now) => Order.editLine(o, cmd, employee(by, byName), now)),
    cancelByStaff: (orderId, by, byName, reason) =>
      transition(orderId, { _tag: 'Cancelled', reason }, employee(by, byName), reason),
    addInternalNote: (orderId, by, byName, text) =>
      change(orderId, (o, now) => ok(Order.addNote(o, by, byName, text, now))),
    attachArtwork: (orderId, lineIndex, componentKey, artworkId) =>
      change(orderId, o => Order.attachArtwork(o, lineIndex, componentKey, artworkId)),
    updateLineProductionNote: (orderId, lineId, note, actor) =>
      change(orderId, (o, now) => Order.updateLineProductionNote(o, lineId, note, actor, now)),
  }
  return service
}
