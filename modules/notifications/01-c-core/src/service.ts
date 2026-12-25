import { type AsyncResult, err, Instant, type OrderId, ok } from '@mpb/shared'
import type { NotificationRenderer, NotificationSender } from './channels.ts'
import {
  type DeliveryError,
  type DispatchReport,
  type Notification,
  type NotificationError,
  type NotifyCmd,
  Recipient,
  RecipientAddress,
  RenderedMessage,
} from './model.ts'
import { Delivery, type NotificationRepository } from './ports.ts'
import { RetryPolicy } from './retry-policy.ts'

export type NotificationService = {
  /** Renders the notification and stores it as `Pending`; `false` (storing nothing) when its id already exists. */
  enqueue(cmd: NotifyCmd): AsyncResult<boolean, NotificationError>
  /** Attempts every notification that is due: marks it `Sent`, schedules a retry, or gives up. */
  dispatchDue(): Promise<DispatchReport>
  /** The delivery log of one order, newest first. */
  listForOrder(orderId: OrderId): Promise<Notification[]>
  /** Newest first, 50 by default. */
  listRecent(limit?: number): Promise<Notification[]>
}

/** Tuning of the outbox; shared by the adapters' service constructors. */
export type DeliveryOptions = { policy?: RetryPolicy | undefined; batchSize?: number | undefined }

export type NotificationServiceDeps = DeliveryOptions & {
  repo: NotificationRepository
  renderer: NotificationRenderer
  sender: NotificationSender
}

export function createNotificationService(deps: NotificationServiceDeps): NotificationService {
  const { repo, renderer, sender, policy = RetryPolicy.default, batchSize = 50 } = deps

  /** A sender that throws counts as a transient failure, so one broken message never blocks the rest of the batch. */
  const deliver = async (n: Notification): AsyncResult<void, DeliveryError> => {
    try {
      return await sender.send(Delivery.outbound(n))
    } catch (e) {
      return err({ message: e instanceof Error ? `${e.name}: ${e.message}` : String(e), permanent: false })
    }
  }

  const attempt = async (n: Notification, now: Instant): Promise<Notification> => {
    const result = await deliver(n)
    const next = result.ok ? Delivery.sent(n, now) : Delivery.failed(n, result.error, policy, now)
    logFailure(next, policy)
    await repo.update(next)
    return next
  }

  return {
    async enqueue(cmd) {
      const rendered = await renderer.render(cmd.content, cmd.recipient)
      if (!rendered.ok) return rendered
      const expected = Recipient.channel(cmd.recipient)
      const actual = RenderedMessage.channel(rendered.value)
      if (actual !== expected) return err({ _tag: 'ChannelMismatch', expected, actual })
      return ok(await repo.insertIfAbsent(Delivery.create(cmd, rendered.value, Instant.now())))
    },
    async dispatchDue() {
      const now = Instant.now()
      const report = { sent: 0, retrying: 0, failed: 0 }
      for (const n of await repo.due(now, batchSize)) {
        const { status } = await attempt(n, now)
        report[status === 'Sent' ? 'sent' : status === 'Failed' ? 'failed' : 'retrying']++
      }
      return report
    },
    listForOrder: orderId => repo.search({ orderId }),
    listRecent: (limit = 50) => repo.search({ limit }),
  }
}

function logFailure(n: Notification, policy: RetryPolicy): void {
  if (n.lastError === undefined) return
  const to = `${n.channel} to ${RecipientAddress.raw(n.recipient.address)}`
  const label = `Notification ${n.id} (${to}, attempt ${n.attempts}/${policy.maxAttempts})`
  if (n.nextAttemptAt) console.warn(`${label} failed, retrying at ${n.nextAttemptAt}: ${n.lastError}`)
  else console.error(`${label} failed permanently: ${n.lastError}`)
}
