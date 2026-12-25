import type { NotificationContent, OrderRef, PickupPlace } from '@mpb/notifications-core'
import type { OrderStatus, OrderView } from '@mpb/ordering-core'
import { ComponentKey, type Language } from '@mpb/shared'

/** Order details a status notification may need, read only when that notification is actually sent. */
export type Lookups = {
  pickupPlace(): Promise<PickupPlace | undefined>
  courierName(): Promise<string | undefined>
}

const componentNames: Record<string, { En: string; Cs: string }> = {
  [ComponentKey.Cover]: { En: 'cover', Cs: 'obálka' },
  [ComponentKey.Body]: { En: 'inner pages', Cs: 'vnitřní blok' },
  [ComponentKey.Stand]: { En: 'stand', Cs: 'stojan' },
  [ComponentKey.Insert]: { En: 'insert', Cs: 'vložka' },
  [ComponentKey.BoxBase]: { En: 'box base', Cs: 'spodní díl krabičky' },
  [ComponentKey.BoxLid]: { En: 'box lid', Cs: 'víko krabičky' },
  [ComponentKey.FrontPrint]: { En: 'front', Cs: 'přední strana' },
  [ComponentKey.BackPrint]: { En: 'back', Cs: 'zadní strana' },
}

/** Which order status changes the customer hears about (see docs/features/customer-notifications.md). */
export const CustomerNotificationPolicy = {
  /** The notification for a status change; `undefined` when the customer does not need one. */
  async forStatusChange(
    from: OrderStatus,
    to: OrderStatus,
    view: OrderView,
    order: OrderRef,
    lookups: Lookups,
  ): Promise<NotificationContent | undefined> {
    if (to._tag === 'Cancelled') return { _tag: 'OrderCancelled', order, reason: to.reason }
    if (to._tag === 'OnHold') return { _tag: 'OrderOnHold', order, reason: to.reason }
    if (from._tag === 'OnHold') return { _tag: 'OrderResumed', order }
    switch (to._tag) {
      case 'Accepted':
        return { _tag: 'OrderAccepted', order }
      case 'ReadyForDispatch':
        // Courier orders hear "dispatched" next; only pickups need to know they can come.
        return view.delivery._tag === 'ShopPickup'
          ? { _tag: 'ReadyForPickup', order, place: await lookups.pickupPlace() }
          : undefined
      case 'Dispatched':
        return { _tag: 'OrderDispatched', order, service: await lookups.courierName() }
      default:
        // InProduction (the accepted notification announced it), Completed (after pickup/delivery it is noise),
        // Confirmed (the payment notification covers it) and the initial statuses are silent.
        return undefined
    }
  },

  componentName: (key: ComponentKey, lang: Language): string => componentNames[key]?.[lang] ?? key,
}
