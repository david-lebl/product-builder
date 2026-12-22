import {
  createNotificationService,
  type DeliveryOptions,
  type Notification,
  type NotificationRenderer,
  type NotificationSender,
  type NotificationService,
} from '@mpb/notifications-core'
import { NotificationQueries, type NotificationRepository } from '@mpb/notifications-core/ports'

/** In-memory outbox: the reference adapter of the PostgreSQL contract test and the outbox of in-memory runtimes. */
export function createMemoryNotificationRepository(): NotificationRepository {
  const byId = new Map<string, Notification>()
  return {
    async insertIfAbsent(n) {
      if (byId.has(n.id)) return false
      byId.set(n.id, n)
      return true
    },
    async update(n) {
      byId.set(n.id, n)
    },
    due: async (now, limit) => NotificationQueries.due(byId.values(), now, limit),
    search: async filter => NotificationQueries.search(byId.values(), filter),
  }
}

/** `NotificationService` over an in-memory outbox (the composition root subscribes it to events). */
export const createMemoryNotificationService = (
  renderer: NotificationRenderer,
  sender: NotificationSender,
  options: DeliveryOptions = {},
): NotificationService =>
  createNotificationService({ repo: createMemoryNotificationRepository(), renderer, sender, ...options })
