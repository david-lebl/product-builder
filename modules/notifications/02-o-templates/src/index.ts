import type { NotificationRenderer } from '@mpb/notifications-core'
import { Recipient } from '@mpb/notifications-core'
import { err, ok } from '@mpb/shared'
import { BrandingSettings } from './branding.ts'
import { EmailTemplates } from './email-templates.ts'

export { formatMoney } from './money-format.ts'
export { BrandingSettings, EmailTemplates }

/** `NotificationRenderer` for the `Email` channel in English and Czech. */
export const createEmailNotificationRenderer = (
  branding: BrandingSettings = BrandingSettings.default,
): NotificationRenderer => ({
  render: async (content, recipient) => {
    const channel = Recipient.channel(recipient)
    return channel === 'Email'
      ? ok(EmailTemplates.render(content, recipient, branding))
      : err({ _tag: 'UnsupportedChannel', channel })
  },
})
