package mpbuilder.platform
package mail

import mpbuilder.shared.*
import kyo.*
import kyo.test.Test

import java.io.{BufferedReader, InputStreamReader, PrintWriter}
import java.net.ServerSocket
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, TimeUnit}
import scala.jdk.CollectionConverters.*

class SmtpClientSpec extends Test[Any]:

  /** A one-connection SMTP server speaking just enough of RFC 5321; `rcptReply` answers RCPT TO. */
  private final class FakeSmtp(rcptReply: String):
    private val server = new ServerSocket(0)
    val port: Int      = server.getLocalPort
    val commands       = new ConcurrentLinkedQueue[String]()
    @volatile var data = ""
    private val done   = new CountDownLatch(1)

    private val thread = new Thread(() =>
      val socket = server.accept()
      try
        val in               = new BufferedReader(new InputStreamReader(socket.getInputStream, UTF_8))
        val out              = new PrintWriter(socket.getOutputStream, true)
        def reply(s: String) = { out.print(s + "\r\n"); out.flush() }
        reply("220 fake.smtp ESMTP")
        var open = true
        while open do
          val line = in.readLine()
          if line == null then open = false
          else
            commands.add(line)
            line.takeWhile(_ != ' ').toUpperCase match
              case "EHLO" | "HELO" => reply("250-fake.smtp\r\n250 8BITMIME")
              case "MAIL"          => reply("250 OK")
              case "RCPT"          => reply(rcptReply)
              case "DATA" =>
                reply("354 go ahead")
                data = Iterator.continually(in.readLine()).takeWhile(l => l != null && l != ".").mkString("\n")
                reply("250 queued")
              case "RSET" | "NOOP" => reply("250 OK")
              case "QUIT"          => reply("221 bye"); open = false
              case _               => reply("502 unsupported")
      finally
        socket.close()
        server.close()
        done.countDown()
    )
    thread.setDaemon(true)
    thread.start()

    def await(): Unit = { done.await(10, TimeUnit.SECONDS); () }

  private val message = MailMessage(
    from = Mailbox(EmailAddress.unsafe("orders@shop.test"), Some("PrintCraft Studio")),
    to = Mailbox(EmailAddress.unsafe("jana@example.cz"), Some("Jana Nováková")),
    replyTo = Some(EmailAddress.unsafe("help@shop.test")),
    subject = "Objednávka ORD-7 je přijata ke zpracování",
    text = "Dobrý den,\n\nobjednávka je přijata.",
    html = "<p>Dobrý den,</p><p>objednávka je přijata.</p>",
    headers = Map(
      "X-Notification-Id" -> "order/ord-7/status/Accepted/1",
      "X-Custom-Trace"    -> "trace-42",
    ),
  )

  private def client(port: Int) = new SmtpClient(SmtpConfig("127.0.0.1", port, SmtpSecurity.Plain, timeout = 5.seconds))

  "SmtpClient" - {
    "delivers one multipart/alternative message with custom headers to the recipient" in {
      val smtp = new FakeSmtp("250 OK")
      for
        result <- Abort.run[MailError](client(smtp.port).send(message))
        _      <- Sync.defer(smtp.await())
      yield
        val cmds = smtp.commands.asScala.toList
        assert(result.isSuccess)
        assert(cmds.exists(_.equalsIgnoreCase("MAIL FROM:<orders@shop.test>")))
        assert(cmds.exists(_.equalsIgnoreCase("RCPT TO:<jana@example.cz>")))
        assert(smtp.data.contains("multipart/alternative"))
        assert(smtp.data.contains("Reply-To: help@shop.test"))
        assert(smtp.data.contains("X-Notification-Id: order/ord-7/status/Accepted/1"))
        assert(smtp.data.contains("X-Custom-Trace: trace-42"))
        assert(smtp.data.contains("Subject: =?UTF-8?"))
    }

    "a 5xx recipient rejection is permanent, a 4xx one is transient" in {
      val hard = new FakeSmtp("550 5.1.1 no such user")
      val soft = new FakeSmtp("451 4.3.0 try again later")
      for
        permanent <- Abort.run[MailError](client(hard.port).send(message))
        transient <- Abort.run[MailError](client(soft.port).send(message))
      yield
        assert(permanent.failure.exists(e => e.permanent && e.message.contains("550")), permanent.toString)
        assert(transient.failure.exists(e => !e.permanent && e.message.contains("451")), transient.toString)
    }

    "an unreachable server is a transient failure" in {
      val closed = { val s = new ServerSocket(0); val p = s.getLocalPort; s.close(); p }
      Abort.run[MailError](client(closed).send(message)).map { r =>
        assert(r.failure.exists(!_.permanent), r.toString)
      }
    }
  }

  "SmtpConfig" - {
    "fromEnv parses overrides and applies default ports per security mode" in {
      for
        startTls <- Abort.run[String](SmtpConfig.fromEnv(Map("SMTP_HOST" -> "smtp.example.test", "SMTP_SECURITY" -> "starttls")))
        tls      <- Abort.run[String](SmtpConfig.fromEnv(Map("SMTP_HOST" -> "smtp.example.test", "SMTP_SECURITY" -> "tls")))
        plain    <- Abort.run[String](SmtpConfig.fromEnv(Map("SMTP_HOST" -> "localhost", "SMTP_SECURITY" -> "plain", "SMTP_PORT" -> "1025")))
      yield
        assert(startTls.value.contains(SmtpConfig("smtp.example.test", 587, SmtpSecurity.StartTls)))
        assert(tls.value.contains(SmtpConfig("smtp.example.test", 465, SmtpSecurity.Tls)))
        assert(plain.value.contains(SmtpConfig("localhost", 1025, SmtpSecurity.Plain)))
    }

    "reads credentials from env only (ignoring overrides) and redacts password in toString" in {
      val env = Map(
        "SMTP_HOST"     -> "env.example.test",
        "SMTP_USER"     -> "mailer",
        "SMTP_PASSWORD" -> "super-secret",
      )
      val overrides = Map(
        "SMTP_HOST"     -> "flag.example.test",
        "SMTP_PORT"     -> "2525",
        "SMTP_USER"     -> "override-user",
        "SMTP_PASSWORD" -> "override-secret",
      )
      Abort.run[String](SmtpConfig.from(env, overrides)).map { result =>
        val cfg = result.value.get
        assert(cfg.host == "flag.example.test")
        assert(cfg.port == 2525)
        assert(cfg.username.contains("mailer"))
        assert(cfg.password.contains("super-secret"))
        assert(!cfg.toString.contains("super-secret"))
        assert(cfg.toString.contains("password=***"))
      }
    }

    "rejects missing host, invalid port and unknown security" in {
      for
        noHost  <- Abort.run[String](SmtpConfig.from(Map.empty))
        badPort <- Abort.run[String](SmtpConfig.from(Map("SMTP_HOST" -> "h", "SMTP_PORT" -> "abc")))
        badSec  <- Abort.run[String](SmtpConfig.from(Map("SMTP_HOST" -> "h", "SMTP_SECURITY" -> "ssl2")))
      yield
        assert(noHost.isFailure)
        assert(badPort.isFailure)
        assert(badSec.isFailure)
    }
  }
