import type { ArtworkOwner } from '@mpb/artwork-core'
import { golden } from '@mpb/golden'
import {
  type Notification,
  type NotificationContent,
  NotificationSender,
  type NotificationService,
  type NotifyCmd,
} from '@mpb/notifications-core'
import { createMemoryNotificationService } from '@mpb/notifications-memory'
import {
  type CheckoutOptionsService,
  CourierServiceOption,
  type OrderPlaced,
  type OrderService,
  type OrderStatus,
  OrderView,
  type PaymentInstructions,
  ShopPickupLocation,
} from '@mpb/ordering-core'
import {
  ArtworkId,
  ComponentKey,
  createEventBus,
  type DomainEvent,
  EmployeeId,
  Instant,
  NonEmptyString,
  OrderId,
  ok,
  Shopper,
} from '@mpb/shared'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { CustomerNotificationHandler, CustomerNotificationPolicy, type DispatchMode } from '../src/index.ts'

const orders = OrderView.array().parse(golden('ordering/OrderView'))
const orderWhere = (f: (o: OrderView) => boolean) => orders.find(f)!
const guestPickup = orderWhere(o => o.delivery._tag === 'ShopPickup' && !!o.accessKey && o.customer.language === 'Cs')
const accountCourier = orderWhere(o => o.delivery._tag === 'Courier' && !o.accessKey && o.customer.language === 'Cs')
const twoParts = orderWhere(o => o.lines[0]!.product.components.length > 1 && o.customer.language === 'En')
const at = Instant.unsafe('2026-12-01T10:00:00Z')
const millis = Instant.toMillis(at)
const text = NonEmptyString.unsafe

const bankTransfer = {
  iban: 'CZ6508000000192000145399',
  bic: 'GIBACZPX',
  accountHolder: 'MP PrintShop s.r.o.',
  variableSymbol: '20250070',
}

/** The parts of the ordering API the handler uses, over `orders`; anything else fails the test. */
const ordering = (...known: OrderView[]) => ({
  orders: {
    getOrder: async id => {
      const order = known.find(o => o.id === id)
      return order ? ok(order) : { ok: false, error: { _tag: 'OrderNotFound', id } }
    },
  } as Partial<OrderService> as OrderService,
  checkout: {
    listAllPickupLocations: async () => ShopPickupLocation.array().parse(golden('ordering/ShopPickupLocation')),
    listAllCourierOptions: async () => CourierServiceOption.array().parse(golden('ordering/CourierServiceOption')),
    generatePaymentInstructions: async (_number, _method, amount, currency) =>
      ({ _tag: 'BankTransferQR', ...bankTransfer, amount, currency, qrPayload: '' }) as PaymentInstructions,
  } as Partial<CheckoutOptionsService> as CheckoutOptionsService,
})

function setup(order: OrderView, dispatch: DispatchMode = 'Inline') {
  const commands: NotifyCmd[] = []
  const outbox = createMemoryNotificationService(
    { render: async c => ok({ _tag: 'Email', subject: c._tag, text: '', html: '' }) },
    { send: async () => ok() },
  )
  const notifications: NotificationService = {
    ...outbox,
    enqueue: cmd => {
      commands.push(cmd)
      return outbox.enqueue(cmd)
    },
  }
  const bus = createEventBus()
  const api = ordering(order)
  const register = () => CustomerNotificationHandler.register(bus, notifications, api.orders, api.checkout, dispatch)
  expect(register().ok).toBe(true)
  const contentOf = async <E extends DomainEvent>(event: E): Promise<NotificationContent | undefined> => {
    commands.length = 0
    await bus.publish(event)
    return commands[0]?.content
  }
  return { bus, commands, register, contentOf, log: (): Promise<Notification[]> => outbox.listForOrder(order.id) }
}

const placed = (o: OrderView) =>
  ({
    _tag: 'OrderPlaced',
    orderId: o.id,
    orderNumber: o.orderNumber,
    grandTotalGross: o.totals.grandTotalGross,
    currency: o.totals.currency,
    occurredAt: at,
  }) satisfies OrderPlaced
const statusChanged = (o: OrderView, from: OrderStatus, to: OrderStatus) => ({
  _tag: 'OrderStatusChanged',
  orderId: o.id,
  orderNumber: o.orderNumber,
  from,
  to,
  actor: { _tag: 'System' },
  occurredAt: at,
})

beforeEach(() => void vi.spyOn(console, 'warn').mockImplementation(() => {}))
afterEach(() => void vi.restoreAllMocks())

describe('CustomerNotificationHandler', () => {
  it('confirms a placed guest order with its private link, pickup point and bank details', async () => {
    const { bus, commands, log } = setup(guestPickup)
    await bus.publish(placed(guestPickup))
    const { fullName: name, language, email: address } = guestPickup.customer
    expect(commands).toHaveLength(1)
    expect(commands[0]).toMatchObject({
      id: `order/${guestPickup.id}/placed/${millis}/email`,
      recipient: { name, language, address: { _tag: 'Email', address } },
      orderId: guestPickup.id,
      content: {
        _tag: 'OrderReceived',
        order: { number: guestPickup.orderNumber, page: { _tag: 'Guest', accessKey: guestPickup.accessKey } },
        lines: [
          {
            description: guestPickup.lines[0]!.product.categoryName.Cs,
            quantity: guestPickup.lines[0]!.runQuantity,
            copies: guestPickup.lines[0]!.copies,
          },
        ],
        delivery: {
          _tag: 'Pickup',
          place: {
            name: 'Praha — Václavské náměstí 1',
            address: 'Václavské náměstí 1, 110 00 Praha 1',
            openingHours: 'Po–Pá 08:00–18:00',
          },
        },
        payment: { _tag: 'BankTransfer', ...bankTransfer },
      },
    })
    expect(await log()).toMatchObject([{ status: 'Sent', channel: 'Email' }])
  })

  it('names the courier and links an account order to My account', async () => {
    const content = await setup(accountCourier).contentOf(placed(accountCourier))
    expect(content).toMatchObject({
      order: { page: { _tag: 'Account' } },
      delivery: { _tag: 'Courier', service: 'Expresní doručení' },
      payment: { _tag: 'OnAccount' },
    })
  })

  it('falls back to the ids of a pickup point or courier that no longer exists', async () => {
    const pickup = { ...guestPickup, delivery: { _tag: 'ShopPickup' as const, locationId: text('gone') } }
    expect(await setup(pickup).contentOf(placed(pickup))).toMatchObject({
      delivery: { place: { name: 'gone', address: '' } },
    })
    const { delivery } = accountCourier
    if (delivery._tag !== 'Courier') throw new Error('expected a courier order')
    const courier = { ...accountCourier, delivery: { ...delivery, serviceId: text('gone') } }
    expect(await setup(courier).contentOf(placed(courier))).toMatchObject({ delivery: { service: 'gone' } })
  })

  it('handles the same event once and leaves sending to the background dispatcher when asked', async () => {
    const { bus, commands, log } = setup(guestPickup, 'Background')
    await bus.publish(placed(guestPickup))
    await bus.publish(placed(guestPickup))
    expect(commands).toHaveLength(2)
    expect(await log()).toMatchObject([{ status: 'Pending' }])
  })

  it('tells the customer about confirmed payments only', async () => {
    const { commands, contentOf } = setup(guestPickup)
    const payment = (to: string) => ({
      _tag: 'OrderPaymentStatusChanged',
      orderId: guestPickup.id,
      from: 'Pending',
      to,
      occurredAt: at,
    })
    expect(await contentOf(payment('Authorized'))).toBeUndefined()
    expect(await contentOf(payment('Confirmed'))).toMatchObject({
      _tag: 'PaymentReceived',
      amount: guestPickup.totals.grandTotalGross,
      currency: 'CZK',
    })
    expect(commands[0]!.id).toBe(`order/${guestPickup.id}/payment/Pending-Confirmed/${millis}/email`)
  })

  it('notifies about the status changes customers care about', async () => {
    const hold: OrderStatus = { _tag: 'OnHold', reason: text('Waiting for stock') }
    const cancelled: OrderStatus = { _tag: 'Cancelled', reason: text('Duplicate order') }
    const { commands, contentOf } = setup(guestPickup)
    const change = (from: OrderStatus, to: OrderStatus) => contentOf(statusChanged(guestPickup, from, to))
    const s = (tag: Exclude<OrderStatus['_tag'], 'OnHold' | 'Cancelled'>): OrderStatus => ({ _tag: tag })

    expect(await change(s('Confirmed'), s('Accepted'))).toMatchObject({ _tag: 'OrderAccepted' })
    expect(commands[0]!.id).toBe(`order/${guestPickup.id}/status/Confirmed-Accepted/${millis}/email`)
    expect(await change(s('Accepted'), hold)).toMatchObject({ _tag: 'OrderOnHold', reason: 'Waiting for stock' })
    expect(await change(hold, s('Accepted'))).toMatchObject({ _tag: 'OrderResumed' })
    expect(await change(hold, cancelled)).toMatchObject({ _tag: 'OrderCancelled', reason: 'Duplicate order' })
    expect(await change(s('InProduction'), s('ReadyForDispatch'))).toMatchObject({
      _tag: 'ReadyForPickup',
      place: { name: 'Praha — Václavské náměstí 1' },
    })
    const dispatched = await change(s('ReadyForDispatch'), s('Dispatched'))
    expect(dispatched).toMatchObject({ _tag: 'OrderDispatched' })
    expect(dispatched).not.toHaveProperty('service', expect.anything())
    for (const [from, to] of [
      ['Placed', 'AwaitingPayment'],
      ['AwaitingPayment', 'Confirmed'],
      ['Accepted', 'InProduction'],
      ['Dispatched', 'Completed'],
    ] as const)
      expect(await change(s(from), s(to))).toBeUndefined()
  })

  it('courier orders are announced when dispatched, not when ready', async () => {
    const { contentOf } = setup(accountCourier)
    const change = (from: OrderStatus, to: OrderStatus) => contentOf(statusChanged(accountCourier, from, to))
    expect(await change({ _tag: 'InProduction' }, { _tag: 'ReadyForDispatch' })).toBeUndefined()
    expect(await change({ _tag: 'ReadyForDispatch' }, { _tag: 'Dispatched' })).toMatchObject({
      service: 'Expresní doručení',
    })
  })

  it('names the product, and its component when it has several, in artwork notifications', async () => {
    const review = (order: OrderView, componentKey: ComponentKey, lineIndex = 0) => ({
      artworkId: ArtworkId.unsafe('art-1'),
      owner: { _tag: 'OrderLineRef', orderId: order.id, lineIndex } satisfies ArtworkOwner,
      componentKey,
      occurredAt: at,
    })
    const product = twoParts.lines[0]!.product.categoryName.En
    const booklet = setup(twoParts)
    expect(
      await booklet.contentOf({
        _tag: 'ArtworkChangesRequested',
        ...review(twoParts, ComponentKey.Cover),
        notes: text('Outline fonts'),
      }),
    ).toMatchObject({ _tag: 'ArtworkChangesRequested', item: `${product} – cover`, notes: 'Outline fonts' })
    expect(booklet.commands[0]!.id).toBe(`order/${twoParts.id}/artwork/art-1/changes/${millis}/email`)

    const single = setup(guestPickup)
    const rejected = {
      _tag: 'ArtworkRejected',
      rejectedBy: EmployeeId.unsafe('emp-1'),
      reason: text('Wrong file'),
    }
    expect(await single.contentOf({ ...rejected, ...review(guestPickup, ComponentKey.Main) })).toMatchObject({
      _tag: 'ArtworkRejected',
      item: guestPickup.lines[0]!.product.categoryName.Cs,
      reason: 'Wrong file',
    })
    expect(single.commands[0]!.id).toBe(`order/${guestPickup.id}/artwork/art-1/rejected/${millis}/email`)

    expect(await single.contentOf({ ...rejected, ...review(guestPickup, ComponentKey.Main, 99) })).toBeUndefined()
    expect(console.warn).toHaveBeenCalledWith(expect.stringContaining('has no line 99'))
    const draft: ArtworkOwner = { _tag: 'Draft', shopper: Shopper.parse(golden<unknown[]>('shared/Shopper')[0]) }
    const drafted = { ...rejected, ...review(guestPickup, ComponentKey.Main), owner: draft }
    expect(await single.contentOf(drafted)).toBeUndefined()
  })

  it('skips unknown orders and survives a renderer failure', async () => {
    const { bus, commands } = setup(guestPickup)
    await bus.publish({ ...placed(guestPickup), orderId: OrderId.unsafe('nope') } as OrderPlaced)
    expect(commands).toEqual([])
    expect(console.warn).toHaveBeenCalledWith(expect.stringContaining('order nope unavailable'))

    const api = ordering(guestPickup)
    const failing = createMemoryNotificationService(
      { render: async () => ({ ok: false, error: { _tag: 'UnsupportedChannel', channel: 'Email' } }) },
      NotificationSender.logging,
    )
    const other = createEventBus()
    CustomerNotificationHandler.register(other, failing, api.orders, api.checkout, 'Inline')
    await other.publish(placed(guestPickup))
    expect(console.warn).toHaveBeenCalledWith(expect.stringContaining('failed to enqueue'))
  })

  it('registers once per bus', () => {
    expect(setup(guestPickup).register()).toEqual({
      ok: false,
      error: { _tag: 'HandlerAlreadyRegistered', name: 'customer-notifications' },
    })
  })
})

describe('CustomerNotificationPolicy.componentName', () => {
  it('translates known components and falls back to the key', () => {
    expect(CustomerNotificationPolicy.componentName(ComponentKey.BoxLid, 'Cs')).toBe('víko krabičky')
    expect(CustomerNotificationPolicy.componentName(ComponentKey.Body, 'En')).toBe('inner pages')
    expect(CustomerNotificationPolicy.componentName(ComponentKey.unsafe('sleeve'), 'Cs')).toBe('sleeve')
  })
})
