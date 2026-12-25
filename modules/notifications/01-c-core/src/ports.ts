import { Instant } from '@mpb/shared'
import type { OutboundNotification } from './channels.ts'
import {
  type DeliveryError,
  type Notification,
  NotificationContent,
  NotificationFilter,
  type NotifyCmd,
  Recipient,
  type RenderedMessage,
} from './model.ts'
import { RetryPolicy } from './retry-policy.ts'

/** Outbox persistence. */
export type NotificationRepository = {
  /** Stores `n` unless a notification with its id exists; `true` when stored. */
  insertIfAbsent(n: Notification): Promise<boolean>
  /** Saves the delivery state of a stored notification (nothing else changes after it is enqueued). */
  update(n: Notification): Promise<void>
  /** `Pending` notifications whose next attempt is at or before `now`, longest due first. */
  due(now: Instant, limit: number): Promise<Notification[]>
  /** Newest first. */
  search(filter: NotificationFilter): Promise<Notification[]>
}

/** Pure delivery state transitions. */
export const Delivery = {
  create: (cmd: NotifyCmd, message: RenderedMessage, now: Instant): Notification => ({
    id: cmd.id,
    kind: NotificationContent.kind(cmd.content),
    channel: Recipient.channel(cmd.recipient),
    recipient: cmd.recipient,
    orderId: cmd.orderId,
    message,
    status: 'Pending',
    attempts: 0,
    createdAt: now,
    nextAttemptAt: now,
  }),
  sent: (n: Notification, now: Instant): Notification => ({
    ...n,
    status: 'Sent',
    attempts: n.attempts + 1,
    lastError: undefined,
    nextAttemptAt: undefined,
    sentAt: now,
  }),
  failed: (n: Notification, error: DeliveryError, policy: RetryPolicy, now: Instant): Notification => {
    const attempts = n.attempts + 1
    const lastError = error.message
    return error.permanent || attempts >= policy.maxAttempts
      ? { ...n, status: 'Failed', attempts, lastError, nextAttemptAt: undefined }
      : { ...n, attempts, lastError, nextAttemptAt: Instant.plus(now, RetryPolicy.delayAfter(policy, attempts)) }
  },
  outbound: ({ id, kind, recipient, message }: Notification): OutboundNotification => ({
    id,
    kind,
    recipient,
    message,
  }),
}

const compare = (a: string, b: string): number => (a < b ? -1 : a > b ? 1 : 0)

/** Reference semantics of the [[NotificationRepository]] queries, shared by the in-memory adapter and the contract test. */
export const NotificationQueries = {
  due: (all: Iterable<Notification>, now: Instant, limit: number): Notification[] =>
    [...all]
      .filter(n => n.status === 'Pending' && n.nextAttemptAt !== undefined && n.nextAttemptAt <= now)
      .sort(
        (a, b) =>
          compare(a.nextAttemptAt!, b.nextAttemptAt!) || compare(a.createdAt, b.createdAt) || compare(a.id, b.id),
      )
      .slice(0, limit),
  search: (all: Iterable<Notification>, filter: NotificationFilter): Notification[] =>
    [...all]
      .filter(
        n =>
          (filter.orderId === undefined || n.orderId === filter.orderId) &&
          (filter.channel === undefined || n.channel === filter.channel),
      )
      .sort((a, b) => compare(b.createdAt, a.createdAt) || compare(b.id, a.id))
      .slice(0, filter.limit ?? NotificationFilter.defaultLimit),
}
