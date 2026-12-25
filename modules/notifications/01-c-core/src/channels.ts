import { type AsyncResult, absurd, err, ok } from '@mpb/shared'
import {
  type DeliveryError,
  type NotificationChannel,
  type NotificationContent,
  type NotificationError,
  type NotificationId,
  type NotificationKind,
  Recipient,
  RecipientAddress,
  RenderedMessage,
} from './model.ts'

/** Outbound port rendering typed content into a channel-specific message. Copy, localisation and markup live in
 * adapters (`02-o-templates`), never in the core.
 */
export type NotificationRenderer = {
  render(content: NotificationContent, recipient: Recipient): AsyncResult<RenderedMessage, NotificationError>
}
export const NotificationRenderer = {
  /** Routes rendering to the adapter registered for the recipient's channel. */
  byChannel: (renderers: Partial<Record<NotificationChannel, NotificationRenderer>>): NotificationRenderer => ({
    render: async (content, recipient) => {
      const channel = Recipient.channel(recipient)
      return (await renderers[channel]?.render(content, recipient)) ?? err({ _tag: 'UnsupportedChannel', channel })
    },
  }),
}

/** What a [[NotificationSender]] delivers; its channel is the message's. */
export type OutboundNotification = {
  id: NotificationId
  kind: NotificationKind
  recipient: Recipient
  message: RenderedMessage
}

/** Outbound port delivering rendered messages over their channel. */
export type NotificationSender = {
  send(notification: OutboundNotification): AsyncResult<void, DeliveryError>
}

/** Logs each notification as a warning, so it shows with the server's default log level. */
export const createLoggingNotificationSender = (): NotificationSender => ({
  send: async ({ id, recipient, message }) => {
    const channel = RenderedMessage.channel(message).toUpperCase()
    console.warn(`[DEV ${channel}] to=${RecipientAddress.raw(recipient.address)} id=${id} ${describe(message)}`)
    return ok()
  },
})

function describe(m: RenderedMessage): string {
  switch (m._tag) {
    case 'Email':
      return `subject="${m.subject}"\n${m.text}`
    case 'Sms':
      return m.text
    case 'WhatsApp':
      return `template=${m.templateName} lang=${m.languageCode} params=[${m.parameters.join(', ')}]`
    default:
      return absurd(m)
  }
}

export const NotificationSender = {
  /** Routes each outbound notification to the sender registered for its channel. */
  byChannel: (senders: Partial<Record<NotificationChannel, NotificationSender>>): NotificationSender => ({
    send: async notification => {
      const channel = RenderedMessage.channel(notification.message)
      return (
        (await senders[channel]?.send(notification)) ??
        err({ message: `No sender configured for channel ${channel}`, permanent: true })
      )
    },
  }),
  /** The default for local development and the static browser demo. */
  logging: createLoggingNotificationSender(),
}
