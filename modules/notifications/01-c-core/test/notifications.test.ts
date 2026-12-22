import { type AsyncResult, Durations, EmailAddress, err, Instant, NonEmptyString, OrderId, ok } from '@mpb/shared'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  createNotificationService,
  type DeliveryError,
  type DispatchReport,
  type Notification,
  NotificationContent,
  NotificationDispatcher,
  NotificationId,
  NotificationRenderer,
  NotificationSender,
  type NotificationService,
  type NotifyCmd,
  type OrderRef,
  type OutboundNotification,
  type Recipient,
  RecipientAddress,
  type RenderedMessage,
  RetryPolicy,
} from '../src/index.ts'
import { NotificationQueries, type NotificationRepository } from '../src/ports.ts'

const aliceEmail: Recipient = {
  name: 'Alice',
  language: 'En',
  address: { _tag: 'Email', address: EmailAddress.unsafe('alice@example.com') },
}
const bobSms: Recipient = {
  name: 'Bob',
  language: 'Cs',
  address: { _tag: 'Sms', phone: NonEmptyString.unsafe('+420777123456') },
}
const carolWa: Recipient = {
  name: 'Carol',
  language: 'En',
  address: { _tag: 'WhatsApp', phone: NonEmptyString.unsafe('+420777999888') },
}
const order: OrderRef = { number: 'ORD-2026-0042', page: { _tag: 'Account' } }
const t0 = Instant.unsafe('2026-12-01T10:00:00Z')

const stubRenderer: NotificationRenderer = {
  render: async (content, recipient) => {
    const kind = NotificationContent.kind(content)
    const messages: Record<string, RenderedMessage> = {
      Email: { _tag: 'Email', subject: `[${kind}]`, text: `Text for ${kind}`, html: `<p>${kind}</p>` },
      Sms: { _tag: 'Sms', text: `SMS ${kind}` },
      WhatsApp: { _tag: 'WhatsApp', templateName: `tpl_${kind}`, languageCode: 'en', parameters: [order.number] },
    }
    return ok(messages[recipient.address._tag]!)
  },
}

function fakeRepo(): NotificationRepository {
  const stored = new Map<string, Notification>()
  return {
    insertIfAbsent: async n => !stored.has(n.id) && !!stored.set(n.id, n),
    update: async n => void stored.set(n.id, n),
    due: async (now, limit) => NotificationQueries.due(stored.values(), now, limit),
    search: async filter => NotificationQueries.search(stored.values(), filter),
  }
}

type Send = (n: OutboundNotification) => AsyncResult<void, DeliveryError>
const service = (send: Send | NotificationSender, renderer = stubRenderer): NotificationService =>
  createNotificationService({
    repo: fakeRepo(),
    renderer,
    sender: typeof send === 'function' ? { send } : send,
    policy: { maxAttempts: 3, backoff: [Durations.minutes(1), Durations.minutes(5)] },
  })
const command = (id: string, recipient: Recipient, content: NotificationContent, orderId?: string): NotifyCmd => ({
  id: NotificationId.unsafe(id),
  recipient,
  content,
  orderId: orderId === undefined ? undefined : OrderId.unsafe(orderId),
})
const accepted: NotificationContent = { _tag: 'OrderAccepted', order }
const report = (sent: number, retrying: number, failed: number): DispatchReport => ({ sent, retrying, failed })

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: Instant.toDate(t0) })
  vi.spyOn(console, 'warn').mockImplementation(() => {})
  vi.spyOn(console, 'error').mockImplementation(() => {})
})
afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

describe('outbox & retries', () => {
  it('enqueue is idempotent by NotificationId and records the channel', async () => {
    const sent: OutboundNotification[] = []
    const svc = service(async n => {
      sent.push(n)
      return ok()
    })
    const cmd = command('ord/1/accepted/email', aliceEmail, accepted, 'ord-1')
    expect(await svc.enqueue(cmd)).toEqual(ok(true))
    expect(await svc.enqueue(cmd)).toEqual(ok(false))
    expect(await svc.dispatchDue()).toEqual(report(1, 0, 0))
    expect(sent).toHaveLength(1)
    const log = await svc.listForOrder(OrderId.unsafe('ord-1'))
    expect(log).toHaveLength(1)
    expect(log[0]).toMatchObject({ channel: 'Email', status: 'Sent', attempts: 1, sentAt: t0 })
    expect(await svc.listRecent()).toEqual(log)
    expect(await svc.listRecent(0)).toEqual([])
  })

  it('transient delivery errors retry with backoff until maxAttempts, then fail', async () => {
    let attempts = 0
    const svc = service(async () => {
      attempts++
      return err({ message: 'connection reset', permanent: false })
    })
    const orderId = OrderId.unsafe('ord-2')
    await svc.enqueue(
      command('ord/2/hold/email', aliceEmail, { _tag: 'OrderOnHold', order, reason: 'missing bleed' }, 'ord-2'),
    )
    const nextAttempt = async () => (await svc.listForOrder(orderId))[0]!.nextAttemptAt!

    expect(await svc.dispatchDue()).toEqual(report(0, 1, 0))
    const second = await nextAttempt()
    expect(second).toBe(Instant.plus(t0, Durations.minutes(1)))

    vi.setSystemTime(Instant.plus(second, -1000))
    expect(await svc.dispatchDue()).toEqual(report(0, 0, 0))

    vi.setSystemTime(second)
    expect(await svc.dispatchDue()).toEqual(report(0, 1, 0))
    const third = await nextAttempt()
    expect(third).toBe(Instant.plus(second, Durations.minutes(5)))

    vi.setSystemTime(third)
    expect(await svc.dispatchDue()).toEqual(report(0, 0, 1))
    expect(attempts).toBe(3)
    const [last] = await svc.listForOrder(orderId)
    expect(last).toMatchObject({ status: 'Failed', lastError: 'connection reset' })
    expect(last!.nextAttemptAt).toBeUndefined()
  })

  it('permanent delivery errors fail immediately without retry', async () => {
    const svc = service(async () => err({ message: '550 no such user', permanent: true }))
    await svc.enqueue(command('ord/3/accepted/email', aliceEmail, accepted, 'ord-3'))
    expect(await svc.dispatchDue()).toEqual(report(0, 0, 1))
    const [n] = await svc.listForOrder(OrderId.unsafe('ord-3'))
    expect(n).toMatchObject({ status: 'Failed', attempts: 1 })
    expect(n!.nextAttemptAt).toBeUndefined()
  })

  it('a sender that throws is retried and does not stop the batch', async () => {
    const svc = service(async n => {
      if (n.id === 'a') throw new TypeError('boom')
      return ok()
    })
    await svc.enqueue(command('a', aliceEmail, accepted))
    await svc.enqueue(command('b', aliceEmail, accepted))
    expect(await svc.dispatchDue()).toEqual(report(1, 1, 0))
    expect((await svc.listRecent()).find(n => n.id === 'a')).toMatchObject({
      status: 'Pending',
      lastError: 'TypeError: boom',
    })
  })

  it('the last backoff repeats', () => {
    const delays = [1, 2, 5, 6, 9].map(n => RetryPolicy.delayAfter(RetryPolicy.default, n) / Durations.minutes(1))
    expect(delays).toEqual([1, 5, 240, 240, 240])
    expect(RetryPolicy.delayAfter({ maxAttempts: 2, backoff: [] }, 1)).toBe(0)
  })
})

describe('multi-channel routing', () => {
  it('rejects unsupported channels and channel mismatches', async () => {
    const emailOnly = NotificationRenderer.byChannel({ Email: stubRenderer })
    expect(await service(NotificationSender.logging, emailOnly).enqueue(command('sms/1', bobSms, accepted))).toEqual(
      err({ _tag: 'UnsupportedChannel', channel: 'Sms' }),
    )
    const buggy: NotificationRenderer = { render: async () => ok({ _tag: 'Sms', text: 'wrong channel' }) }
    expect(await service(NotificationSender.logging, buggy).enqueue(command('email/1', aliceEmail, accepted))).toEqual(
      err({ _tag: 'ChannelMismatch', expected: 'Email', actual: 'Sms' }),
    )
  })

  it('NotificationSender.byChannel routes Email, Sms and WhatsApp to their respective adapters', async () => {
    const log: Record<'email' | 'sms', string[]> = { email: [], sms: [] }
    const recorder = (to: string[]): NotificationSender => ({
      send: async n => {
        to.push(n.id)
        return ok()
      },
    })
    const svc = service(NotificationSender.byChannel({ Email: recorder(log.email), Sms: recorder(log.sms) }))
    await svc.enqueue(command('e1', aliceEmail, accepted))
    await svc.enqueue(command('s1', bobSms, { _tag: 'ReadyForPickup', order }))
    await svc.enqueue(command('w1', carolWa, { _tag: 'OrderDispatched', order }))
    // WhatsApp has no sender configured: a permanent failure.
    expect(await svc.dispatchDue()).toEqual(report(2, 0, 1))
    expect(log).toEqual({ email: ['e1'], sms: ['s1'] })
  })

  it('RecipientAddress.parse validates per channel', () => {
    expect(RecipientAddress.parse('Email', 'a@b.cz').ok).toBe(true)
    expect(RecipientAddress.parse('Email', 'not-an-email').ok).toBe(false)
    expect(RecipientAddress.parse('Sms', '+420777123456').ok).toBe(true)
    expect(RecipientAddress.parse('Sms', '   ').ok).toBe(false)
    expect(RecipientAddress.parse('WhatsApp', '+420777123456').ok).toBe(true)
  })

  it('the logging sender prints the message of every channel', async () => {
    const svc = service(NotificationSender.logging)
    for (const [id, to] of [
      ['e', aliceEmail],
      ['s', bobSms],
      ['w', carolWa],
    ] as const)
      await svc.enqueue(command(id, to, accepted))
    await svc.dispatchDue()
    expect(vi.mocked(console.warn).mock.calls.flat()).toEqual([
      '[DEV EMAIL] to=alice@example.com id=e subject="[OrderAccepted]"\nText for OrderAccepted',
      '[DEV SMS] to=+420777123456 id=s SMS OrderAccepted',
      '[DEV WHATSAPP] to=+420777999888 id=w template=tpl_OrderAccepted lang=en params=[ORD-2026-0042]',
    ])
  })
})

describe('NotificationDispatcher', () => {
  it('keeps dispatching after a failed round and stops when aborted', async () => {
    const stop = new AbortController()
    let rounds = 0
    const svc: NotificationService = {
      ...service(NotificationSender.logging),
      dispatchDue: async () => {
        rounds++
        if (rounds === 1) throw new Error('database down')
        if (rounds === 3) stop.abort()
        return report(0, 1, 0)
      },
    }
    await NotificationDispatcher.loop(svc, 1, stop.signal)
    expect(rounds).toBe(3)
    expect(console.error).toHaveBeenCalledOnce()
    expect(console.warn).toHaveBeenCalledWith('Customer notifications: sent=0 retrying=1 failed=0')
  })

  it('aborting ends the wait between rounds at once', async () => {
    const stop = new AbortController()
    const loop = NotificationDispatcher.loop(service(NotificationSender.logging), Durations.hours(1), stop.signal)
    setTimeout(() => stop.abort(), 5)
    await loop
    expect(stop.signal.aborted).toBe(true)
  })
})
