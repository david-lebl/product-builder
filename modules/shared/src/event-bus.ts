import { err, ok, type Result } from './result.ts'
import type { Instant } from './time.ts'

/** Cross-context domain event published over the in-process [[EventBus]]; `_tag` names the event. */
export type DomainEvent = { readonly _tag: string; readonly occurredAt: Instant }

/** A named consumer of the events whose tags it lists. */
export type EventHandler<E extends DomainEvent = DomainEvent> = {
  readonly name: string
  readonly tags: readonly E['_tag'][] | 'all'
  handle(event: E): Promise<void>
}

export const eventHandler = <E extends DomainEvent>(
  name: string,
  tags: readonly E['_tag'][],
  handle: (event: E) => Promise<void>,
): EventHandler<E> => ({ name, tags, handle })

export type HandlerAlreadyRegistered = { readonly _tag: 'HandlerAlreadyRegistered'; readonly name: string }

/** In-process bus: `publish` awaits every applicable handler in registration order. A handler that throws is logged
 * and skipped, so a broken consumer never fails the business operation that published the event. Handlers should be
 * quick (enqueue work) rather than call slow external systems.
 */
export type EventBus = {
  publish(event: DomainEvent): Promise<void>
  /** Handler names are unique (they identify handlers in logs). */
  register<E extends DomainEvent>(handler: EventHandler<E>): Result<void, HandlerAlreadyRegistered>
  /** Test support: buffers every event published until `close`. */
  subscribe(): EventSubscription
}

export type EventSubscription = {
  /** Returns (and removes) every event received so far, oldest first. */
  drain(): DomainEvent[]
  close(): void
}

export function createEventBus(): EventBus {
  let handlers: readonly EventHandler[] = []
  return {
    async publish(event) {
      for (const h of handlers) {
        if (h.tags !== 'all' && !h.tags.includes(event._tag)) continue
        try {
          await h.handle(event)
        } catch (cause) {
          console.error(`Event handler '${h.name}' failed on ${event._tag}`, cause)
        }
      }
    },
    register(handler) {
      if (handlers.some(h => h.name === handler.name))
        return err({ _tag: 'HandlerAlreadyRegistered', name: handler.name })
      handlers = [...handlers, handler as unknown as EventHandler]
      return ok()
    },
    subscribe() {
      let buffer: DomainEvent[] = []
      const handler: EventHandler = {
        name: 'subscription',
        tags: 'all',
        handle: async e => {
          buffer.push(e)
        },
      }
      handlers = [...handlers, handler]
      return {
        drain: () => {
          const out = buffer
          buffer = []
          return out
        },
        close: () => {
          handlers = handlers.filter(h => h !== handler)
        },
      }
    },
  }
}
