package mpbuilder.identity
package wiring

import core.*
import db.IdentityDb
import mpbuilder.customers.CustomerService
import mpbuilder.identity.adapters.{CustomerServiceLookupAdapter, NotificationOtpDelivery}
import mpbuilder.platform.db.Database
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

import java.security.SecureRandom
import java.util.{Base64, UUID}

/** Cryptographically secure token generator for real deployments (in-memory runtimes use sequential demo tokens). */
private[identity] final class SecureTokenGenerator extends TokenGenerator:
  private val random = new SecureRandom()

  private def randomBytes(n: Int): Array[Byte] =
    val bytes = new Array[Byte](n)
    random.nextBytes(bytes)
    bytes

  override def generateSessionToken: IO[SessionToken] =
    IO(SessionToken.unsafe(Base64.getUrlEncoder.withoutPadding.encodeToString(randomBytes(32))))
  override def generateGuestId: IO[GuestId] =
    IO(GuestId.unsafe(s"guest-${UUID.randomUUID()}"))
  override def generateOtpChallengeId: IO[OtpChallengeId] =
    IO(OtpChallengeId.unsafe(s"otp-${UUID.randomUUID()}"))
  override def generateOtpCode: IO[OtpCode] =
    IO(OtpCode.unsafe(f"${random.nextInt(900000) + 100000}%06d"))
  override def generateSalt: IO[String] =
    IO(randomBytes(16).map(b => f"${b & 0xff}%02x").mkString)

object IdentityWiring:

  /** `IdentityService` on PostgreSQL with secure random tokens, bridged to `CustomerService` for IČO / DIČ / e-mail
    * OTP lookups and delivering OTP codes through `otpDelivery` (bypassing the persistent outbox).
    */
  def postgres(
      db: Database,
      customers: CustomerService,
      eventBus: EventBus,
      otpDelivery: NotificationOtpDelivery
  ): IdentityService =
    val repos = IdentityDb.repositories(db)
    IdentityCoreLayers.make(
      repos.credentials,
      repos.otps,
      repos.sessions,
      new CustomerServiceLookupAdapter(customers),
      otpDelivery,
      new SecureTokenGenerator,
      eventBus
    )
