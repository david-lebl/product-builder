package mpbuilder.identity
package adapters

import scala.concurrent.duration.FiniteDuration
import mpbuilder.identity.core.OtpDeliveryPort
import mpbuilder.notifications.*
import mpbuilder.shared.*

/** Delivers one-time sign-in codes directly through [[NotificationRenderer]] and [[NotificationSender]].
  *
  * Intentionally bypasses the persistent notification outbox so plaintext OTP codes are never stored in
  * PostgreSQL and expired codes are never retried later.
  */
final class NotificationOtpDelivery(
    renderer: NotificationRenderer,
    sender: NotificationSender
) extends OtpDeliveryPort:

  override def sendOtp(
      challengeId: OtpChallengeId,
      principal: Principal,
      code: OtpCode,
      language: Language,
      ttl: FiniteDuration
  ): Unit =
    val minutes   = math.max(1, (ttl.toMillis / 60000L).toInt)
    val recipient = Recipient(principal.displayName.value, language, RecipientAddress.Email(principal.email))
    val content   = NotificationContent.LoginOtp(code.value, minutes)
    val notifId   = NotificationId.unsafe(s"otp/${challengeId.value}/email")
    renderer.render(content, recipient) match
      case Right(rendered) =>
        sender.send(OutboundNotification(notifId, NotificationKind.LoginOtp, recipient, rendered)) match
          case Right(_) => ()
          case other    => PlatformLog.error(s"OTP e-mail delivery failed for ${principal.email.value}: $other")
      case other =>
        PlatformLog.error(s"OTP e-mail rendering failed for ${principal.email.value}: $other")
