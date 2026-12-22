import { type NotificationSender, RecipientAddress, RenderedMessage } from '@mpb/notifications-core'
import type { Mailbox, MailClient } from '@mpb/platform-mail'
import { EmailAddress, err, Result } from '@mpb/shared'

/** Sender and optional Reply-To of every notification e-mail. */
export type EmailEnvelopeConfig = { from: Mailbox; replyTo?: EmailAddress | undefined }
export const EmailEnvelopeConfig = {
  default: {
    from: { email: EmailAddress.unsafe('orders@printcraft.demo'), name: 'PrintCraft Studio' },
  } satisfies EmailEnvelopeConfig,
}

/** Delivers `Email` notifications through the platform's `MailClient`. */
export const createEmailNotificationSender = (
  client: MailClient,
  envelope: EmailEnvelopeConfig = EmailEnvelopeConfig.default,
): NotificationSender => ({
  send: async ({ id, recipient, message }) => {
    const { address } = recipient
    if (address._tag !== 'Email' || message._tag !== 'Email')
      return err({
        message: `EmailNotificationSender cannot deliver recipient channel ${RecipientAddress.channel(address)} with ${RenderedMessage.channel(message)} payload`,
        permanent: true,
      })
    const { subject, text, html } = message
    const sent = await client.send({
      from: envelope.from,
      to: { email: address.address, name: recipient.name.trim() || undefined },
      replyTo: envelope.replyTo,
      subject,
      text,
      html,
      headers: { 'X-Notification-Id': id },
    })
    return Result.mapError(sent, e => ({ message: e.message, permanent: e.permanent }))
  },
})
