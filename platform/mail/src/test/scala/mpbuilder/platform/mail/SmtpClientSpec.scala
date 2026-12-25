package mpbuilder.platform
package mail

import mpbuilder.shared.*
import cats.effect.*
import cats.syntax.all.*
import com.comcast.ip4s.{SocketAddress, host, port}
import fs2.{Chunk, Pull, Stream, text}
import fs2.io.net.{Network, Socket}
import scala.concurrent.duration.*
import mpbuilder.testkit.*

import java.nio.charset.StandardCharsets.UTF_8

class SmtpClientSpec extends CESpec:

  private final case class FakeSmtpHandle(
      port: Int,
      commands: IO[List[String]],
      data: IO[String],
      await: IO[Unit]
  )

  /** A one-connection SMTP server speaking just enough of RFC 5321; `rcptReply` answers RCPT TO. */
  private def withFakeSmtp[A](rcptReply: String)(use: FakeSmtpHandle => IO[A]): IO[A] =
    Network[IO].bind(SocketAddress(host"127.0.0.1", port"0")).use { server =>
      val boundPort = server.address.asIpUnsafe.port.value
      for
        cmdsRef <- Ref.of[IO, List[String]](Nil)
        dataRef <- Ref.of[IO, String]("")
        done    <- Deferred[IO, Unit]
        fiber   <- server.accept
                     .take(1)
                     .evalMap(sock => handleConnection(sock, rcptReply, cmdsRef, dataRef))
                     .compile
                     .drain
                     .guarantee(done.complete(()).void)
                     .start
        result  <- use(FakeSmtpHandle(boundPort, cmdsRef.get, dataRef.get, done.get)).guarantee(fiber.cancel)
      yield result
    }

  private def handleConnection(
      sock: Socket[IO],
      rcptReply: String,
      cmdsRef: Ref[IO, List[String]],
      dataRef: Ref[IO, String]
  ): IO[Unit] =
    def reply(s: String): IO[Unit] =
      sock.write(Chunk.array((s + "\r\n").getBytes(UTF_8)))

    val lines = sock.reads.through(text.utf8.decode).through(text.lines)

    def loop(stream: Stream[IO, String], inData: Boolean, dataLines: List[String]): Pull[IO, Nothing, Unit] =
      stream.pull.uncons1.flatMap {
        case None => Pull.done
        case Some((line, tail)) =>
          if inData then
            if line == "." then
              Pull.eval(dataRef.set(dataLines.reverse.mkString("\n")) *> reply("250 queued")) >>
                loop(tail, inData = false, Nil)
            else loop(tail, inData = true, line :: dataLines)
          else
            val cmd    = line.takeWhile(_ != ' ').toUpperCase
            val action = cmdsRef.update(_ :+ line) *> (cmd match
              case "EHLO" | "HELO" => reply("250-fake.smtp\r\n250 8BITMIME").as((false, true))
              case "MAIL"          => reply("250 OK").as((false, true))
              case "RCPT"          => reply(rcptReply).as((false, true))
              case "DATA"          => reply("354 go ahead").as((true, true))
              case "RSET" | "NOOP" => reply("250 OK").as((false, true))
              case "QUIT"          => reply("221 bye").as((false, false))
              case _               => reply("502 unsupported").as((false, true))
            )
            Pull.eval(action).flatMap {
              case (nextInData, true) => loop(tail, nextInData, Nil)
              case (_, false)         => Pull.done
            }
      }

    reply("220 fake.smtp ESMTP") *> loop(lines, inData = false, Nil).stream.compile.drain

  private val message = MailMessage(
    from = Mailbox(EmailAddress.unsafe("orders@shop.test"), Some("PrintCraft Studio")),
    to = Mailbox(EmailAddress.unsafe("jana@example.cz"), Some("Jana Nováková")),
    replyTo = Some(EmailAddress.unsafe("help@shop.test")),
    subject = "Objednávka ORD-7 je přijata ke zpracování",
    text = "Dobrý den,\n\nobjednávka je přijata.",
    html = "<p>Dobrý den,</p><p>objednávka je přijata.</p>",
    headers = Map(
      "X-Notification-Id" -> "order/ord-7/status/Accepted/1",
      "X-Custom-Trace"    -> "trace-42"
    )
  )

  private def client(port: Int) = new SmtpClient(SmtpConfig("127.0.0.1", port, SmtpSecurity.Plain, timeout = 5.seconds))

  "SmtpClient" - {
    "delivers one multipart/alternative message with custom headers to the recipient" in {
      withFakeSmtp("250 OK") { smtp =>
        for
          result <- client(smtp.port).send(message).value
          _      <- smtp.await
          cmds   <- smtp.commands
          data   <- smtp.data
        yield
          assert(result.isRight, result.toString)
          assert(cmds.exists(_.equalsIgnoreCase("MAIL FROM:<orders@shop.test>")))
          assert(cmds.exists(_.equalsIgnoreCase("RCPT TO:<jana@example.cz>")))
          assert(data.contains("multipart/alternative"))
          assert(data.contains("Reply-To: help@shop.test"))
          assert(data.contains("X-Notification-Id: order/ord-7/status/Accepted/1"))
          assert(data.contains("X-Custom-Trace: trace-42"))
          assert(data.contains("Subject: =?UTF-8?"))
      }
    }

    "a 5xx recipient rejection is permanent, a 4xx one is transient" in {
      withFakeSmtp("550 5.1.1 no such user") { hard =>
        withFakeSmtp("451 4.3.0 try again later") { soft =>
          for
            permanent <- client(hard.port).send(message).value
            transient <- client(soft.port).send(message).value
          yield
            assert(permanent.left.exists(e => e.permanent && e.message.contains("550")), permanent.toString)
            assert(transient.left.exists(e => !e.permanent && e.message.contains("451")), transient.toString)
        }
      }
    }

    "an unreachable server is a transient failure" in {
      for
        closed <- Network[IO]
                    .bind(SocketAddress(host"127.0.0.1", port"0"))
                    .use(s => IO.pure(s.address.asIpUnsafe.port.value))
        r      <- client(closed).send(message).value
      yield assert(r.left.exists(!_.permanent), r.toString)
    }
  }
