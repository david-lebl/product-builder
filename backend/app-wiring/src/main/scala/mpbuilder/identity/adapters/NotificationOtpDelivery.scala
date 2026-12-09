package mpbuilder.identity
package adapters

import kyo.*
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
      ttl: Duration
  ): Unit < Async =
    val minutes   = math.max(1, (ttl.toMillis / 60000L).toInt)
    val recipient = Recipient(principal.displayName.value, language, RecipientAddress.Email(principal.email))
    val content   = NotificationContent.LoginOtp(code.value, minutes)
    val notifId   = NotificationId.unsafe(s"otp/${challengeId.value}/email")
    Abort.run[NotificationError](renderer.render(content, recipient)).map {
      case Result.Success(rendered) =>
        Abort
          .run[DeliveryError](
            sender.send(OutboundNotification(notifId, NotificationKind.LoginOtp, recipient, rendered))
          )
          .map {
            case Result.Success(_) => ()
            case other             => Log.error(s"OTP e-mail delivery failed for ${principal.email.value}: $other")
          }
      case other =>
        Log.error(s"OTP e-mail rendering failed for ${principal.email.value}: $other")
    }
