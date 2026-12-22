import type { OtpDeliveryPort } from '@mpb/identity-core/ports'
import {
  NotificationId,
  type NotificationRenderer,
  type NotificationSender,
  type Recipient,
} from '@mpb/notifications-core'

const MsPerMinute = 60_000

/** Delivers one-time sign-in codes directly through the notification renderer and sender. It bypasses the persistent
 * outbox on purpose: plaintext codes are never stored and expired ones never retried. Failures are only logged.
 */
export const createNotificationOtpDelivery = (
  renderer: NotificationRenderer,
  sender: NotificationSender,
): OtpDeliveryPort => ({
  async sendOtp(challengeId, principal, code, language, ttl) {
    const recipient: Recipient = {
      name: principal.displayName,
      language,
      address: { _tag: 'Email', address: principal.email },
    }
    const expiresInMinutes = Math.max(1, Math.floor(ttl / MsPerMinute))
    const rendered = await renderer.render({ _tag: 'LoginOtp', code, expiresInMinutes }, recipient)
    if (!rendered.ok) {
      console.error(`OTP e-mail rendering failed for ${principal.email}`, rendered.error)
      return
    }
    const id = NotificationId.unsafe(`otp/${challengeId}/email`)
    const sent = await sender.send({ id, kind: 'LoginOtp', recipient, message: rendered.value })
    if (!sent.ok) console.error(`OTP e-mail delivery failed for ${principal.email}`, sent.error)
  },
})
