package mpbuilder.platform
package mail

import cats.data.EitherT
import mpbuilder.shared.*
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.time.{Instant, ZoneOffset}
import java.time.format.DateTimeFormatter
import java.util.Base64

/** Local-development [[MailClient]]: writes every mail into `dir` instead of sending it —
  *
  *   - `<time>-<id>.html` to open in a browser (what the recipient would see),
  *   - `<time>-<id>.eml`, a complete MIME message (text + HTML) any mail client opens,
  *
  * and logs the HTML file's `file://` URI at `WARN`.
  */
final class FileDropMailClient(dir: Path) extends MailClient:

  override def send(message: MailMessage): EitherT[IO, MailError, Unit] =
    IO.blocking(write(message)).attempt.liftE.flatMap {
      case Right(html) =>
        Log.warn(s"[DEV E-MAIL] to=${message.to.email.value} \"${message.subject}\" → ${html.toUri}").liftE
      case Left(other) => Effects.fail(MailError(s"Cannot write mail to $dir: $other"))
    }

  private def write(message: MailMessage): Path =
    Files.createDirectories(dir)
    val id   = FileDropMailClient.fileId(message)
    val base = s"${FileDropMailClient.stamp.format(Instant.now())}-$id"
    val html = dir.resolve(s"$base.html")
    Files.write(html, message.html.getBytes(UTF_8))
    Files.write(dir.resolve(s"$base.eml"), Mime.render(message, id).getBytes(UTF_8))
    html

private[mail] object FileDropMailClient:
  val stamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC)

  def fileId(message: MailMessage): String =
    val raw = message.headers
      .get("X-Notification-Id")
      .map(_.trim)
      .filter(_.nonEmpty)
      .getOrElse(message.subject)
    raw.replaceAll("[^A-Za-z0-9._-]+", "_").stripPrefix("_").stripSuffix("_") match
      case "" => "mail"
      case s  => s

/** Minimal RFC 5322 / MIME rendering of a [[MailMessage]] (multipart/alternative, base64 bodies). */
private[mail] object Mime:

  def render(m: MailMessage, id: String): String =
    val boundary      = s"=_mpb_${id.hashCode.toHexString}"
    val customHeaders =
      m.headers.toList.sortBy(_._1).map((k, v) => s"$k: $v")
    val headers = List(
      s"From: ${address(m.from)}",
      s"To: ${address(m.to)}"
    ) ++ m.replyTo.map(r => s"Reply-To: ${r.value}").toList ++ List(
      s"Subject: ${encodeWord(m.subject)}",
      s"Message-ID: <${id.replaceAll("[^A-Za-z0-9._-]+", ".")}@mpbuilder>"
    ) ++ customHeaders ++ List(
      "MIME-Version: 1.0",
      s"""Content-Type: multipart/alternative; boundary="$boundary""""
    )
    def part(contentType: String, body: String) =
      s"--$boundary\r\nContent-Type: $contentType; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n${base64Lines(body)}\r\n"
    headers.mkString("\r\n") + "\r\n\r\n" + part("text/plain", m.text) + part(
      "text/html",
      m.html
    ) + s"--$boundary--\r\n"

  private def address(mb: Mailbox): String =
    mb.name.fold(mb.email.value)(n => s"${encodeWord(n)} <${mb.email.value}>")

  /** RFC 2047 encoded-word for non-ASCII header text. */
  private def encodeWord(s: String): String =
    if s.forall(c => c >= ' ' && c < 127) then s
    else s"=?UTF-8?B?${Base64.getEncoder.encodeToString(s.getBytes(UTF_8))}?="

  private def base64Lines(s: String): String =
    Base64.getMimeEncoder(76, "\r\n".getBytes(UTF_8)).encodeToString(s.getBytes(UTF_8))
