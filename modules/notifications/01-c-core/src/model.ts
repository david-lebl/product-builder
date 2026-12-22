import {
  absurd,
  type Brand,
  Currency,
  EmailAddress,
  type Instant,
  idType,
  Language,
  list,
  Money,
  NonEmptyString,
  type OrderId,
  Result,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'

/** Identifies one notification. Producers derive it from the event and channel that caused it (e.g.
 * `order/ord-1/status/Pending-Accepted/1733130000000/email`), so handling the same event twice enqueues it once while
 * one event fanned out over several channels stays distinct.
 */
export type NotificationId = Brand<string, 'NotificationId'>
export const NotificationId = idType<NotificationId>('NotificationId')

/** Adding a provider for a channel takes only a `NotificationRenderer` and a `NotificationSender` adapter. */
export const NotificationChannel = z.enum(['Email', 'Sms', 'WhatsApp'])
export type NotificationChannel = z.infer<typeof NotificationChannel>

const recipientAddress = tagged(
  variant('Email', { address: EmailAddress }),
  variant('Sms', { phone: NonEmptyString }),
  variant('WhatsApp', { phone: NonEmptyString }),
)
/** Channel-specific destination address. */
export type RecipientAddress = z.infer<typeof recipientAddress>
export const RecipientAddress = Object.assign(recipientAddress, {
  channel: (a: RecipientAddress): NotificationChannel => a._tag,
  raw: (a: RecipientAddress): string => (a._tag === 'Email' ? a.address : a.phone),
  parse: (channel: NotificationChannel, raw: string): Result<RecipientAddress, string> => {
    switch (channel) {
      case 'Email':
        return Result.map(EmailAddress.of(raw), address => ({ _tag: channel, address }))
      case 'Sms':
      case 'WhatsApp':
        return Result.map(NonEmptyString.of(raw), phone => ({ _tag: channel, phone }))
      default:
        return absurd(channel)
    }
  },
})

const recipient = z.object({ name: z.string(), language: Language, address: recipientAddress })
/** Who receives a notification, in which language, and on which channel. */
export type Recipient = z.infer<typeof recipient>
export const Recipient = Object.assign(recipient, {
  channel: (r: Recipient): NotificationChannel => RecipientAddress.channel(r.address),
})

/** Where the customer follows an order: under *My account* once signed in, or (a guest order) on the order's own page,
 * opened by the secret key of its link.
 */
export const OrderPage = tagged(variant('Account'), variant('Guest', { accessKey: z.string() }))
export type OrderPage = z.infer<typeof OrderPage>

/** Order as referenced from a notification. */
export const OrderRef = z.object({ number: z.string(), page: OrderPage })
export type OrderRef = z.infer<typeof OrderRef>

/** One ordered product and how many (prices are left to the order total, which includes shipping and discounts). */
export const OrderLineSummary = z.object({ description: z.string(), quantity: z.int(), copies: z.int() })
export type OrderLineSummary = z.infer<typeof OrderLineSummary>

export const PickupPlace = z.object({ name: z.string(), address: z.string(), openingHours: z.string().optional() })
export type PickupPlace = z.infer<typeof PickupPlace>

export const DeliveryInfo = tagged(
  variant('Pickup', { place: PickupPlace }),
  variant('Courier', { service: z.string(), address: z.string() }),
)
export type DeliveryInfo = z.infer<typeof DeliveryInfo>

export const PaymentInfo = tagged(
  /** Unpaid bank transfer: what the customer needs to pay. */
  variant('BankTransfer', {
    iban: z.string(),
    bic: z.string().optional(),
    accountHolder: z.string(),
    variableSymbol: z.string(),
  }),
  variant('Card'),
  variant('OnAccount', { dueDays: z.int().optional() }),
)
export type PaymentInfo = z.infer<typeof PaymentInfo>

export const NotificationKind = z.enum([
  'OrderReceived',
  'PaymentReceived',
  'OrderAccepted',
  'OrderOnHold',
  'OrderResumed',
  'ReadyForPickup',
  'OrderDispatched',
  'OrderCancelled',
  'ArtworkChangesRequested',
  'ArtworkRejected',
  'LoginOtp',
])
export type NotificationKind = z.infer<typeof NotificationKind>

const notificationContent = tagged(
  variant('OrderReceived', {
    order: OrderRef,
    lines: list(OrderLineSummary),
    totalGross: Money,
    currency: Currency,
    delivery: DeliveryInfo,
    payment: PaymentInfo,
  }),
  variant('PaymentReceived', { order: OrderRef, amount: Money, currency: Currency }),
  variant('OrderAccepted', { order: OrderRef }),
  variant('OrderOnHold', { order: OrderRef, reason: z.string() }),
  variant('OrderResumed', { order: OrderRef }),
  variant('ReadyForPickup', { order: OrderRef, place: PickupPlace.optional() }),
  variant('OrderDispatched', { order: OrderRef, service: z.string().optional() }),
  variant('OrderCancelled', { order: OrderRef, reason: z.string() }),
  variant('ArtworkChangesRequested', { order: OrderRef, item: z.string(), notes: z.string() }),
  variant('ArtworkRejected', { order: OrderRef, item: z.string(), reason: z.string() }),
  /** Passwordless sign-in one-time code. Delivered directly (never stored in the persistent outbox). */
  variant('LoginOtp', { code: z.string(), expiresInMinutes: z.int() }),
)
/** What one notification is about. Each case carries only the (already localised) facts a channel renderer needs, so
 * this context knows nothing about the contexts that trigger notifications.
 */
export type NotificationContent = z.infer<typeof notificationContent>
export const NotificationContent = Object.assign(notificationContent, {
  kind: (c: NotificationContent): NotificationKind => c._tag,
})

const renderedMessage = tagged(
  /** Plain text + inline-styled HTML body. */
  variant('Email', { subject: z.string(), text: z.string(), html: z.string() }),
  variant('Sms', { text: z.string() }),
  /** Pre-approved WhatsApp Business template + positional parameters. */
  variant('WhatsApp', { templateName: z.string(), languageCode: z.string(), parameters: list(z.string()) }),
)
/** Channel-specific message produced by a `NotificationRenderer` and frozen in the outbox. */
export type RenderedMessage = z.infer<typeof renderedMessage>
export const RenderedMessage = Object.assign(renderedMessage, {
  channel: (m: RenderedMessage): NotificationChannel => m._tag,
})

/** `Pending` waits for its first or next attempt; `Failed` was given up (a permanent error or too many attempts). */
export const DeliveryStatus = z.enum(['Pending', 'Sent', 'Failed'])
export type DeliveryStatus = z.infer<typeof DeliveryStatus>

/** One customer notification in the outbox, rendered when it was enqueued; doubles as the delivery log. */
export type Notification = {
  id: NotificationId
  kind: NotificationKind
  channel: NotificationChannel
  recipient: Recipient
  orderId?: OrderId | undefined
  message: RenderedMessage
  status: DeliveryStatus
  attempts: number
  lastError?: string | undefined
  createdAt: Instant
  nextAttemptAt?: Instant | undefined
  sentAt?: Instant | undefined
}

export type NotifyCmd = {
  id: NotificationId
  recipient: Recipient
  /** The order the notification is about, for the per-order delivery log. */
  orderId?: OrderId | undefined
  content: NotificationContent
}

export type NotificationFilter = {
  orderId?: OrderId | undefined
  channel?: NotificationChannel | undefined
  /** 100 when absent. */
  limit?: number | undefined
}
export const NotificationFilter = { defaultLimit: 100 }

export type DispatchReport = { sent: number; retrying: number; failed: number }
export const DispatchReport = {
  empty: { sent: 0, retrying: 0, failed: 0 } satisfies DispatchReport,
  attempted: (r: DispatchReport): number => r.sent + r.retrying + r.failed,
}

const notificationError = tagged(
  variant('UnsupportedChannel', { channel: NotificationChannel }),
  variant('ChannelMismatch', { expected: NotificationChannel, actual: NotificationChannel }),
  variant('RenderFailed', { channel: NotificationChannel, reason: z.string() }),
)
/** Errors when rendering/enqueueing a notification (not delivery transport errors). */
export type NotificationError = z.infer<typeof notificationError>
export const NotificationError = Object.assign(notificationError, {
  message: (e: NotificationError): string => {
    switch (e._tag) {
      case 'UnsupportedChannel':
        return `No notification renderer configured for channel ${e.channel}`
      case 'ChannelMismatch':
        return `Renderer returned ${e.actual} payload for ${e.expected} recipient`
      case 'RenderFailed':
        return `Failed to render ${e.channel} notification: ${e.reason}`
      default:
        return absurd(e)
    }
  },
})

/** Why a notification could not be delivered. `permanent` errors (bad address, rejected message) are not retried. */
export type DeliveryError = { message: string; permanent: boolean }
