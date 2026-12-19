package mpbuilder.platform
package mail

import mpbuilder.shared.EmailAddress
import org.slf4j.LoggerFactory

/** Decorator around [[MailClient]] that only forwards messages whose recipient address ends with one of the configured
  * case-insensitive suffixes (e.g. `@yourcompany.cz` or `tester@gmail.com`). Non-matching messages are logged and
  * silently dropped so staging environments can use real SMTP without risking delivery to seeded or external addresses.
  */
final class FilteredMailClient(
    delegate: MailClient,
    allowedSuffixes: List[String]
) extends MailClient:

  private val log = LoggerFactory.getLogger(getClass)

  private val suffixes: List[String] = FilteredMailClient.normalize(allowedSuffixes)

  def isAllowed(email: EmailAddress): Boolean =
    suffixes.isEmpty || {
      val lower = email.value.toLowerCase
      suffixes.exists(lower.endsWith)
    }

  override def send(message: MailMessage): Either[MailError, Unit] =
    if isAllowed(message.to.email) then delegate.send(message)
    else
      log.info(
        s"Mail suppressed by recipient allowlist (to=${message.to.email.value}, subject=${message.subject}, " +
          s"allowedSuffixes=${suffixes.mkString(",")})"
      )
      Right(())

object FilteredMailClient:

  private[mail] def normalize(raw: Iterable[String]): List[String] =
    raw.iterator.map(_.trim.toLowerCase).filter(_.nonEmpty).distinct.toList

  /** Wraps `client` when at least one suffix is configured; returns `client` unchanged when the allowlist is empty. */
  def wrap(client: MailClient, allowedSuffixes: List[String]): MailClient =
    val normalized = normalize(allowedSuffixes)
    if normalized.isEmpty then client else new FilteredMailClient(client, normalized)
