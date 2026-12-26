package mpbuilder.platform
package mail

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import com.comcast.ip4s.{Host, Port, SocketAddress}
import fs2.Chunk
import fs2.io.net.{Network, Socket}
import scala.concurrent.duration.*

import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import java.util.concurrent.TimeoutException

/** Cross-platform (JVM + Scala Native) SMTP transport built on `fs2-io` (`Network[IO]` + `TLSContext`): delivers one
  * `multipart/alternative` message (text + HTML) per call. Rejections the server reports as permanent (5xx on MAIL,
  * RCPT, or DATA) carry `permanent = true`; everything else — connection problems, timeouts, 4xx, authentication — is
  * marked transient (`permanent = false`).
  */
final class SmtpClient(config: SmtpConfig) extends MailClient:

  override def send(message: MailMessage): EitherT[IO, MailError, Unit] =
    val run: IO[Either[MailError, Unit]] =
      (Host.fromString(config.host), Port.fromInt(config.port)) match
        case (None, _) =>
          IO.pure(Left(MailError(s"SMTP: invalid host '${config.host}'", permanent = false)))
        case (_, None) =>
          IO.pure(Left(MailError(s"SMTP: invalid port ${config.port}", permanent = false)))
        case (Some(host), Some(port)) =>
          val attempt = deliver(SocketAddress(host, port), message).value
          val bounded = config.timeout match
            case fd: FiniteDuration => attempt.timeout(fd)
            case _                  => attempt
          bounded.attempt.map {
            case Right(res)              => res
            case Left(_: TimeoutException) =>
              Left(MailError(s"SMTP: timed out after ${config.timeout}", permanent = false))
            case Left(err) =>
              val what = Option(err.getMessage).map(_.trim).filter(_.nonEmpty).getOrElse(err.getClass.getSimpleName)
              Left(MailError(s"SMTP: $what", permanent = false))
          }
    EitherT(run)

  private def deliver(address: SocketAddress[Host], message: MailMessage): EitherT[IO, MailError, Unit] =
    EitherT(
      Network[IO].connect(address).use { rawSock =>
        config.security match
          case SmtpSecurity.Plain =>
            SmtpClient.Conn.make(rawSock).flatMap(c => runPlainOrTls(c, message).value)
          case SmtpSecurity.Tls =>
            Network[IO].tlsContext.systemResource.flatMap(_.client(rawSock)).use { tlsSock =>
              SmtpClient.Conn.make(tlsSock).flatMap(c => runPlainOrTls(c, message).value)
            }
          case SmtpSecurity.StartTls =>
            runStartTls(rawSock, message).value
      }
    )

  private def runPlainOrTls(conn: SmtpClient.Conn, message: MailMessage): EitherT[IO, MailError, Unit] =
    for
      _ <- expectGreeting(conn)
      _ <- ehlo(conn)
      _ <- authenticateAndSend(conn, message)
    yield ()

  private def runStartTls(rawSock: Socket[IO], message: MailMessage): EitherT[IO, MailError, Unit] =
    for
      plain <- EitherT.right[MailError](SmtpClient.Conn.make(rawSock))
      _     <- expectGreeting(plain)
      _     <- ehlo(plain)
      reply <- plain.command("STARTTLS")
      _     <- EitherT.cond[IO](
                 reply.code == 220,
                 (),
                 MailError(s"SMTP STARTTLS failed: ${reply.text}", permanent = false)
               )
      _     <- EitherT(
                 Network[IO].tlsContext.systemResource.flatMap(_.client(rawSock)).use { tlsSock =>
                   SmtpClient.Conn.make(tlsSock).flatMap { tlsConn =>
                     (ehlo(tlsConn) *> authenticateAndSend(tlsConn, message)).value
                   }
                 }
               )
    yield ()

  private def expectGreeting(conn: SmtpClient.Conn): EitherT[IO, MailError, Unit] =
    conn.readReply.flatMap { reply =>
      EitherT.cond[IO](reply.code == 220, (), MailError(s"SMTP: ${reply.text}", permanent = false))
    }

  private def ehlo(conn: SmtpClient.Conn): EitherT[IO, MailError, Unit] =
    conn.command("EHLO localhost").flatMap { reply =>
      EitherT.cond[IO](reply.is2xx, (), MailError(s"SMTP: ${reply.text}", permanent = false))
    }

  private def authenticateAndSend(conn: SmtpClient.Conn, message: MailMessage): EitherT[IO, MailError, Unit] =
    val auth: EitherT[IO, MailError, Unit] = (config.username, config.password) match
      case (Some(user), Some(pass)) =>
        val token = Base64.getEncoder.encodeToString(s"\u0000$user\u0000$pass".getBytes(UTF_8))
        conn.command(s"AUTH PLAIN $token").flatMap { reply =>
          EitherT.cond[IO](
            reply.is2xx,
            (),
            MailError(s"SMTP authentication failed: ${reply.text}", permanent = false)
          )
        }
      case _ => EitherT.pure[IO, MailError](())

    val id      = FileDropMailClient.fileId(message)
    val payload = SmtpClient.dotStuff(Mime.render(message, id))

    for
      _       <- auth
      mailRep <- conn.command(s"MAIL FROM:<${message.from.email.value}>")
      _       <- expectDelivery(mailRep, _.is2xx)
      rcptRep <- conn.command(s"RCPT TO:<${message.to.email.value}>")
      _       <- expectDelivery(rcptRep, _.is2xx)
      dataRep <- conn.command("DATA")
      _       <- expectDelivery(dataRep, _.code == 354)
      _       <- EitherT.right[MailError](conn.writeRaw(payload))
      doneRep <- conn.readReply
      _       <- expectDelivery(doneRep, _.is2xx)
      _       <- EitherT.right[MailError](conn.command("QUIT").value.attempt.void)
    yield ()

  private def expectDelivery(reply: SmtpClient.SmtpReply, ok: SmtpClient.SmtpReply => Boolean): EitherT[IO, MailError, Unit] =
    EitherT.cond[IO](ok(reply), (), MailError(s"SMTP: ${reply.text}", permanent = reply.is5xx))

private[mail] object SmtpClient:

  final case class SmtpReply(code: Int, lines: List[String]):
    def text: String   = lines.mkString("\n")
    def is2xx: Boolean = code >= 200 && code < 300
    def is5xx: Boolean = code >= 500 && code < 600

  /** Dot-stuff a MIME message per RFC 5321 §4.5.2 and append the terminating `<CRLF>.<CRLF>`. */
  def dotStuff(data: String): String =
    val normalized = data.replace("\r\n", "\n").replace("\r", "\n")
    val body       = normalized.split("\n", -1).map(l => if l.startsWith(".") then "." + l else l).mkString("\r\n")
    if body.endsWith("\r\n") then body + ".\r\n" else body + "\r\n.\r\n"

  final class Conn private (socket: Socket[IO], buf: Ref[IO, Array[Byte]]):

    def writeRaw(text: String): IO[Unit] =
      socket.write(Chunk.array(text.getBytes(UTF_8)))

    def command(line: String): EitherT[IO, MailError, SmtpReply] =
      EitherT.right[MailError](writeRaw(line + "\r\n")) *> readReply

    def readReply: EitherT[IO, MailError, SmtpReply] =
      def loop(acc: List[String]): EitherT[IO, MailError, SmtpReply] =
        readLine.flatMap { line =>
          if line.length < 3 || !line.take(3).forall(_.isDigit) then
            EitherT.leftT[IO, SmtpReply](MailError(s"SMTP: malformed reply '$line'", permanent = false))
          else
            val code  = line.take(3).toInt
            val lines = line :: acc
            if line.length == 3 || line.charAt(3) == ' ' then EitherT.rightT[IO, MailError](SmtpReply(code, lines.reverse))
            else if line.charAt(3) == '-' then loop(lines)
            else EitherT.leftT[IO, SmtpReply](MailError(s"SMTP: malformed reply '$line'", permanent = false))
        }
      loop(Nil)

    private def readLine: EitherT[IO, MailError, String] =
      EitherT(buf.get.flatMap(findOrRead))

    private def findOrRead(current: Array[Byte]): IO[Either[MailError, String]] =
      val nl = current.indexOf('\n'.toByte)
      if nl >= 0 then
        val end  = if nl > 0 && current(nl - 1) == '\r'.toByte then nl - 1 else nl
        val line = new String(current, 0, end, UTF_8)
        val rest = current.slice(nl + 1, current.length)
        buf.set(rest).as(Right(line))
      else
        socket.read(4096).flatMap {
          case None =>
            IO.pure(Left(MailError("SMTP: unexpected end of stream", permanent = false)))
          case Some(chunk) =>
            val arr      = chunk.toArray
            val combined = new Array[Byte](current.length + arr.length)
            System.arraycopy(current, 0, combined, 0, current.length)
            System.arraycopy(arr, 0, combined, current.length, arr.length)
            findOrRead(combined)
        }

  object Conn:
    def make(socket: Socket[IO]): IO[Conn] =
      Ref.of[IO, Array[Byte]](Array.emptyByteArray).map(new Conn(socket, _))
