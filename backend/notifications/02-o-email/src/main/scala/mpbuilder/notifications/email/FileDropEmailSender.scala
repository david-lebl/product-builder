package mpbuilder.notifications.email

import mpbuilder.notifications.*
import kyo.*

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.ZoneOffset
import java.util.Base64

/** Local-development sender: writes every mail into `dir` instead of sending it —
  *
  *   - `<time>-<id>.html` to open in a browser (what the customer would see),
  *   - `<time>-<id>.eml`, a complete MIME message (text + HTML) any mail client opens.
  *
  * and logs the HTML file's `file://` link.
  */
final class FileDropEmailSender(dir: Path) extends EmailSender:

  override def send(message: EmailMessage): Unit < (Async & Abort[EmailDeliveryError]) =
    Abort
      .run[Throwable](Sync.defer(write(message)))
      .map {
        case Result.Success(html) => Log.warn(s"[DEV E-MAIL] to=${message.to.email.value} \"${message.subject}\" → ${html.toUri}")
        case other                => Abort.fail(EmailDeliveryError(s"Cannot write mail to $dir: $other"))
      }

  private def write(message: EmailMessage): Path =
    Files.createDirectories(dir)
    val base = s"${FileDropEmailSender.stamp.format(Instant.now())}-${message.id.value.replaceAll("[^A-Za-z0-9._-]+", "_")}"
    val html = dir.resolve(s"$base.html")
    Files.write(html, message.html.getBytes(UTF_8))
    Files.write(dir.resolve(s"$base.eml"), Mime.render(message).getBytes(UTF_8))
    html

private[email] object FileDropEmailSender:
  val stamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC)

/** Minimal RFC 5322 / MIME rendering of an [[EmailMessage]] (multipart/alternative, base64 bodies). */
private[email] object Mime:

  def render(m: EmailMessage): String =
    val boundary = s"=_mpb_${m.id.value.hashCode.toHexString}"
    val headers = List(
      s"From: ${address(m.from)}",
      s"To: ${address(m.to)}",
    ) ++ m.replyTo.map(r => s"Reply-To: ${r.value}").toList ++ List(
      s"Subject: ${encodeWord(m.subject)}",
      s"Message-ID: <${m.id.value.replaceAll("[^A-Za-z0-9._-]+", ".")}@mpbuilder>",
      "MIME-Version: 1.0",
      s"""Content-Type: multipart/alternative; boundary="$boundary"""",
    )
    def part(contentType: String, body: String) =
      s"--$boundary\r\nContent-Type: $contentType; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n${base64Lines(body)}\r\n"
    headers.mkString("\r\n") + "\r\n\r\n" + part("text/plain", m.text) + part("text/html", m.html) + s"--$boundary--\r\n"

  private def address(mb: Mailbox): String =
    mb.name.fold(mb.email.value)(n => s"${encodeWord(n)} <${mb.email.value}>")

  /** RFC 2047 encoded-word for non-ASCII header text. */
  private def encodeWord(s: String): String =
    if s.forall(c => c >= ' ' && c < 127) then s
    else s"=?UTF-8?B?${Base64.getEncoder.encodeToString(s.getBytes(UTF_8))}?="

  private def base64Lines(s: String): String =
    Base64.getMimeEncoder(76, "\r\n".getBytes(UTF_8)).encodeToString(s.getBytes(UTF_8))
