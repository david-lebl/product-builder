import {
  type Notification,
  type NotificationContent,
  type NotificationFilter,
  NotificationId,
  type Recipient,
  type RenderedMessage,
  RetryPolicy,
} from '@mpb/notifications-core'
import { Delivery, NotificationQueries, type NotificationRepository } from '@mpb/notifications-core/ports'
import { createMemoryNotificationRepository } from '@mpb/notifications-memory'
import { testDatabase } from '@mpb/platform-db/testing'
import { Durations, EmailAddress, Instant, NonEmptyString, OrderId } from '@mpb/shared'
import { afterEach, describe, expect, it } from 'vitest'
import { createPostgresNotificationRepository, notificationsMigrations } from '../src/index.ts'

const t0 = Instant.unsafe('2026-12-01T10:00:00Z')
const at = (seconds: number) => Instant.plus(t0, Durations.seconds(seconds))
const order1 = OrderId.unsafe('ord-1')
const order2 = OrderId.unsafe('ord-2')

type Sample = { recipient: Recipient; content: NotificationContent; message: RenderedMessage }
const email: Sample = {
  recipient: {
    name: 'Jana Nováková',
    language: 'Cs',
    address: { _tag: 'Email', address: EmailAddress.unsafe('jana@example.cz') },
  },
  content: {
    _tag: 'OrderOnHold',
    order: { number: 'ORD-1', page: { _tag: 'Account' } },
    reason: 'Barva <Pantone>',
  },
  message: {
    _tag: 'Email',
    subject: 'Objednávka ORD-1 pozastavena',
    text: 'Důvod: Barva <Pantone>',
    html: '<p>Důvod: Barva &lt;Pantone&gt;</p>',
  },
}
const sms: Sample = {
  recipient: {
    name: 'John Doe',
    language: 'En',
    address: { _tag: 'Sms', phone: NonEmptyString.unsafe('+420777123456') },
  },
  content: {
    _tag: 'ReadyForPickup',
    order: { number: 'ORD-2', page: { _tag: 'Guest', accessKey: 'guest-order-link-key-2' } },
  },
  message: { _tag: 'Sms', text: 'Order ORD-2 is ready for pickup.' },
}
const whatsApp: Sample = {
  recipient: {
    name: 'Petr Svoboda',
    language: 'Cs',
    address: { _tag: 'WhatsApp', phone: NonEmptyString.unsafe('+420601999888') },
  },
  content: { _tag: 'OrderDispatched', order: { number: 'ORD-3', page: { _tag: 'Account' } }, service: 'PPL' },
  message: {
    _tag: 'WhatsApp',
    templateName: 'order_dispatched',
    languageCode: 'cs',
    parameters: ['ORD-3', 'PPL'],
  },
}
const note = (id: string, s: Sample, createdAt: Instant, orderId?: OrderId): Notification =>
  Delivery.create(
    { id: NotificationId.unsafe(id), recipient: s.recipient, content: s.content, orderId },
    s.message,
    createdAt,
  )
const failed = (n: Notification, message: string, now: Instant, permanent = false) =>
  Delivery.failed(n, { message, permanent }, RetryPolicy.default, now)
const ids = (ns: Notification[]) => ns.map(n => n.id)

let close: (() => Promise<void>) | undefined
afterEach(async () => {
  await close?.()
  close = undefined
})

const adapters: Record<string, () => Promise<NotificationRepository>> = {
  'in-memory': async () => createMemoryNotificationRepository(),
  postgres: async () => {
    const test = await testDatabase([notificationsMigrations])
    close = test.close
    return createPostgresNotificationRepository(test.db)
  },
}

describe.each(Object.entries(adapters))('NotificationRepository contract: %s', (_, fresh) => {
  it('insertIfAbsent is idempotent per id and round-trips Email, Sms and WhatsApp payloads', async () => {
    const e = note('n-email', email, t0, order1)
    const s = note('n-sms', sms, at(1), order1)
    const w = note('n-wa', whatsApp, at(2))
    const repo = await fresh()
    expect(await repo.insertIfAbsent(e)).toBe(true)
    expect(await repo.insertIfAbsent({ ...e, attempts: 3 })).toBe(false)
    expect(await repo.insertIfAbsent(s)).toBe(true)
    expect(await repo.insertIfAbsent(w)).toBe(true)
    expect(await repo.search({})).toEqual([w, s, e])
  })

  it('delivery state transitions round-trip (Pending -> retry -> Sent / Failed)', async () => {
    const a = note('a', email, t0, order1)
    const b = note('b', sms, at(1), order2)
    const c = note('c', whatsApp, at(2))
    const aRetry = failed(a, '421 busy', at(10))
    const aSent = Delivery.sent(aRetry, at(70))
    const bRetry = failed(b, 'SMS gateway timeout', at(10))
    const cFailed = failed(c, 'Template rejected', at(10), true)
    const repo = await fresh()
    for (const n of [a, b, c]) await repo.insertIfAbsent(n)
    await repo.update(aRetry)
    expect(await repo.search({ orderId: order1 })).toEqual([aRetry])
    for (const n of [aSent, bRetry, cFailed]) await repo.update(n)
    expect(await repo.search({})).toEqual([cFailed, bRetry, aSent])
  })

  it('due and search (orderId, channel, limit) agree with NotificationQueries', async () => {
    const all = [
      note('p-old', email, t0, order1),
      note('p-new', sms, at(30), order2),
      failed(note('p-retry', whatsApp, at(5), order1), 'transient', at(10)),
      Delivery.sent(note('s', email, at(20), order1), at(21)),
      failed(note('f', sms, at(25)), 'invalid number', at(26), true),
    ]
    const repo = await fresh()
    for (const n of all) {
      await repo.insertIfAbsent({ ...n, status: 'Pending', nextAttemptAt: n.createdAt, sentAt: undefined })
      await repo.update(n)
    }
    for (const now of [at(-1), t0, at(30), at(3600)])
      expect(ids(await repo.due(now, 10))).toEqual(ids(NotificationQueries.due(all, now, 10)))
    expect(ids(await repo.due(at(30), 10))).toEqual(['p-old', 'p-new'])
    expect(ids(await repo.due(at(3600), 1))).toEqual(['p-old'])
    const filters: NotificationFilter[] = [
      {},
      { orderId: order1 },
      { channel: 'Email' },
      { channel: 'Sms' },
      { channel: 'WhatsApp' },
      { orderId: order1, channel: 'Email' },
      { orderId: order1, channel: 'WhatsApp' },
      { limit: 2 },
    ]
    for (const f of filters) expect(ids(await repo.search(f))).toEqual(ids(NotificationQueries.search(all, f)))
  })
})
