package mpbuilder.notifications

import core.*
import mpbuilder.shared.*
import mpbuilder.testkit.*

import java.time.{Duration as JDuration, Instant}
import java.util.concurrent.atomic.AtomicReference

class NotificationsSpec extends OxSpec:

  private val aliceEmail =
    Recipient("Alice", Language.En, RecipientAddress.Email(EmailAddress.unsafe("alice@example.com")))
  private val bobSms  = Recipient("Bob", Language.Cs, RecipientAddress.Sms(NonEmptyString.unsafe("+420777123456")))
  private val carolWa =
    Recipient("Carol", Language.En, RecipientAddress.WhatsApp(NonEmptyString.unsafe("+420777999888")))
  private val sampleRef = OrderRef("ORD-2026-0042", OrderPage.Account)
  private val t0        = Instant.parse("2026-12-01T10:00:00Z")

  private val stubRenderer: NotificationRenderer = (content, recipient) =>
    recipient.channel match
      case NotificationChannel.Email =>
        Right(RenderedMessage.Email(s"[${content.kind}]", s"Text for ${content.kind}", s"<p>${content.kind}</p>"))
      case NotificationChannel.Sms =>
        Right(RenderedMessage.Sms(s"SMS ${content.kind}"))
      case NotificationChannel.WhatsApp =>
        Right(RenderedMessage.WhatsApp(s"tpl_${content.kind}", recipient.language.code, List("ORD-2026-0042")))

  private final class FakeRepo(ref: AtomicReference[Map[NotificationId, Notification]]) extends NotificationRepository:
    override def insertIfAbsent(n: Notification): Boolean =
      ref.modify { map =>
        if map.contains(n.id) then (false, map) else (true, map + (n.id -> n))
      }
    override def update(n: Notification): Unit =
      ref.update(_ + (n.id -> n))
    override def due(now: Instant, limit: Int): List[Notification] =
      NotificationQueries.due(ref.get().values, now, limit)
    override def search(filter: NotificationFilter): List[Notification] =
      NotificationQueries.search(ref.get().values, filter)

  private def makeRepo: NotificationRepository =
    new FakeRepo(new AtomicReference(Map.empty[NotificationId, Notification]))

  private def makeService(
      sender: NotificationSender,
      renderer: NotificationRenderer = stubRenderer,
      policy: RetryPolicy = RetryPolicy(3, List(JDuration.ofMinutes(1), JDuration.ofMinutes(5)))
  ): NotificationServiceLive =
    new NotificationServiceLive(makeRepo, renderer, sender, policy, batchSize = 50)

  "outbox & retries" - {
    "enqueue is idempotent by NotificationId and records the channel" in {
      val sent = new AtomicReference(List.empty[OutboundNotification])
      val svc  = makeService { n => sent.update(_ :+ n); Right(()) }
      val cmd  = NotifyCmd(
        NotificationId.unsafe("ord/1/accepted/email"),
        aliceEmail,
        Some(OrderId.unsafe("ord-1")),
        NotificationContent.OrderAccepted(sampleRef)
      )
      val r1  = svc.enqueue(cmd).orDieAny
      val r2  = svc.enqueue(cmd).orDieAny
      val rep = svc.dispatchDue
      val log = svc.listForOrder(OrderId.unsafe("ord-1"))
      val got = sent.get()
      assert(r1)
      assert(!r2)
      assert(rep == DispatchReport(sent = 1, retrying = 0, failed = 0))
      assert(got.size == 1)
      assert(log.size == 1)
      assert(log.head.channel == NotificationChannel.Email)
      assert(log.head.status == DeliveryStatus.Sent)
      assert(log.head.attempts == 1)
    }

    "transient delivery errors retry with backoff until maxAttempts, then fail" in {
      val attempts               = new AtomicReference(0)
      val sender: NotificationSender = _ => {
        attempts.update(_ + 1)
        Left(DeliveryError("connection reset", permanent = false))
      }
      val svc = makeService(sender, policy = RetryPolicy(3, List(JDuration.ofMinutes(1), JDuration.ofMinutes(5))))
      val cmd = NotifyCmd(
        NotificationId.unsafe("ord/2/hold/email"),
        aliceEmail,
        Some(OrderId.unsafe("ord-2")),
        NotificationContent.OrderOnHold(sampleRef, "missing bleed")
      )
      val _ = svc.enqueue(cmd).orDieAny
      // Attempt 1 fails -> backoff 1m
      val r1 = svc.dispatchDueAt(Instant.now().plusSeconds(5))
      val l1 = svc.listForOrder(OrderId.unsafe("ord-2"))
      // Too early for attempt 2
      val r1b = svc.dispatchDueAt(l1.head.nextAttemptAt.get.minusSeconds(1))
      // Attempt 2 fails -> backoff 5m
      val r2 = svc.dispatchDueAt(l1.head.nextAttemptAt.get)
      val l2 = svc.listForOrder(OrderId.unsafe("ord-2"))
      // Attempt 3 fails -> reaches maxAttempts = 3 -> Failed
      val r3  = svc.dispatchDueAt(l2.head.nextAttemptAt.get)
      val l3  = svc.listForOrder(OrderId.unsafe("ord-2"))
      val cnt = attempts.get()
      assert(r1 == DispatchReport(0, 1, 0))
      assert(r1b == DispatchReport.empty)
      assert(r2 == DispatchReport(0, 1, 0))
      assert(r3 == DispatchReport(0, 0, 1))
      assert(cnt == 3)
      assert(l3.head.status == DeliveryStatus.Failed)
      assert(l3.head.nextAttemptAt.isEmpty)
      assert(l3.head.lastError.contains("connection reset"))
    }

    "permanent delivery errors fail immediately without retry" in {
      val svc = makeService(_ => Left(DeliveryError("550 no such user", permanent = true)))
      val cmd = NotifyCmd(
        NotificationId.unsafe("ord/3/accepted/email"),
        aliceEmail,
        Some(OrderId.unsafe("ord-3")),
        NotificationContent.OrderAccepted(sampleRef)
      )
      val _   = svc.enqueue(cmd).orDieAny
      val rep = svc.dispatchDueAt(Instant.now().plusSeconds(5))
      val log = svc.listForOrder(OrderId.unsafe("ord-3"))
      assert(rep == DispatchReport(0, 0, 1))
      assert(log.head.status == DeliveryStatus.Failed)
      assert(log.head.attempts == 1)
      assert(log.head.nextAttemptAt.isEmpty)
    }
  }

  "multi-channel routing" - {
    "NotificationRenderer.byChannel rejects unsupported channels and NotificationService rejects channel mismatches" in {
      val emailOnly                           = NotificationRenderer.byChannel(Map(NotificationChannel.Email -> stubRenderer))
      val buggyRenderer: NotificationRenderer = (_, _) => Right(RenderedMessage.Sms("wrong channel"))
      val svc1                                = makeService(NotificationSender.logging, renderer = emailOnly)
      val res1                                = svc1.enqueue(
        NotifyCmd(NotificationId.unsafe("sms/1"), bobSms, None, NotificationContent.OrderAccepted(sampleRef))
      )
      val svc2 = makeService(NotificationSender.logging, renderer = buggyRenderer)
      val res2 = svc2.enqueue(
        NotifyCmd(
          NotificationId.unsafe("email/1"),
          aliceEmail,
          None,
          NotificationContent.OrderAccepted(sampleRef)
        )
      )
      assert(res1 == Left(NotificationError.UnsupportedChannel(NotificationChannel.Sms)))
      assert(
        res2 == Left(NotificationError.ChannelMismatch(NotificationChannel.Email, NotificationChannel.Sms))
      )
    }

    "NotificationSender.byChannel routes Email, Sms and WhatsApp to their respective adapters" in {
      val emailLog = new AtomicReference(List.empty[NotificationId])
      val smsLog   = new AtomicReference(List.empty[NotificationId])
      val sender   = NotificationSender.byChannel(
        Map(
          NotificationChannel.Email -> (n => { emailLog.update(_ :+ n.id); Right(()) }),
          NotificationChannel.Sms   -> (n => { smsLog.update(_ :+ n.id); Right(()) })
        )
      )
      val svc = makeService(sender)
      val _   = svc
        .enqueue(
          NotifyCmd(NotificationId.unsafe("e1"), aliceEmail, None, NotificationContent.OrderAccepted(sampleRef))
        )
        .orDieAny
      val _ = svc
        .enqueue(
          NotifyCmd(NotificationId.unsafe("s1"), bobSms, None, NotificationContent.ReadyForPickup(sampleRef, None))
        )
        .orDieAny
      val _ = svc
        .enqueue(
          NotifyCmd(NotificationId.unsafe("w1"), carolWa, None, NotificationContent.OrderDispatched(sampleRef, None))
        )
        .orDieAny
      val rep = svc.dispatchDueAt(Instant.now().plusSeconds(5))
      val es  = emailLog.get()
      val ss  = smsLog.get()
      assert(es == List(NotificationId.unsafe("e1")))
      assert(ss == List(NotificationId.unsafe("s1")))
      // WhatsApp has no sender configured -> permanent failure
      assert(rep == DispatchReport(sent = 2, retrying = 0, failed = 1))
    }

    "RecipientAddress.parse validates per channel" in {
      assert(RecipientAddress.parse(NotificationChannel.Email, "a@b.cz").toEither.isRight)
      assert(RecipientAddress.parse(NotificationChannel.Email, "not-an-email").toEither.isLeft)
      assert(RecipientAddress.parse(NotificationChannel.Sms, "+420777123456").toEither.isRight)
      assert(RecipientAddress.parse(NotificationChannel.Sms, "   ").toEither.isLeft)
      assert(RecipientAddress.parse(NotificationChannel.WhatsApp, "+420777123456").toEither.isRight)
    }
  }
