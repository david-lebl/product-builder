package mpbuilder.notifications

import core.*
import zio.*
import mpbuilder.testkit.ZSpec
import mpbuilder.shared.*

import java.time.{Duration as JDuration, Instant}

object NotificationsSpec extends ZSpec:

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
        ZIO.succeed(RenderedMessage.Email(s"[${content.kind}]", s"Text for ${content.kind}", s"<p>${content.kind}</p>"))
      case NotificationChannel.Sms =>
        ZIO.succeed(RenderedMessage.Sms(s"SMS ${content.kind}"))
      case NotificationChannel.WhatsApp =>
        ZIO.succeed(RenderedMessage.WhatsApp(s"tpl_${content.kind}", recipient.language.code, List("ORD-2026-0042")))

  private final class FakeRepo(ref: Ref[Map[NotificationId, Notification]]) extends NotificationRepository:
    override def insertIfAbsent(n: Notification): UIO[Boolean] =
      ref.modify { map =>
        if map.contains(n.id) then (false, map) else (true, map + (n.id -> n))
      }
    override def update(n: Notification): UIO[Unit] =
      ref.update(_ + (n.id -> n))
    override def due(now: Instant, limit: Int): UIO[List[Notification]] =
      ref.get.map(m => NotificationQueries.due(m.values, now, limit))
    override def search(filter: NotificationFilter): UIO[List[Notification]] =
      ref.get.map(m => NotificationQueries.search(m.values, filter))

  private def makeRepo: UIO[NotificationRepository] =
    Ref.make(Map.empty[NotificationId, Notification]).map(new FakeRepo(_))

  private def makeService(
      sender: NotificationSender,
      renderer: NotificationRenderer = stubRenderer,
      policy: RetryPolicy = RetryPolicy(3, List(JDuration.ofMinutes(1), JDuration.ofMinutes(5)))
  ): UIO[NotificationServiceLive] =
    makeRepo.map(new NotificationServiceLive(_, renderer, sender, policy, batchSize = 50))

  "outbox & retries" - {
    "enqueue is idempotent by NotificationId and records the channel" in {
      for
        sent <- Ref.make(List.empty[OutboundNotification])
        svc  <- makeService(n => sent.update(_ :+ n))
        cmd = NotifyCmd(
          NotificationId.unsafe("ord/1/accepted/email"),
          aliceEmail,
          Some(OrderId.unsafe("ord-1")),
          NotificationContent.OrderAccepted(sampleRef)
        )
        r1  <- svc.enqueue(cmd).orDieAny
        r2  <- svc.enqueue(cmd).orDieAny
        rep <- svc.dispatchDue
        log <- svc.listForOrder(OrderId.unsafe("ord-1"))
        got <- sent.get
      yield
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
      for
        attempts <- Ref.make(0)
        sender: NotificationSender = _ =>
          attempts.updateAndGet(_ + 1).flatMap(_ => ZIO.fail(DeliveryError("connection reset", permanent = false)))
        svc <- makeService(sender, policy = RetryPolicy(3, List(JDuration.ofMinutes(1), JDuration.ofMinutes(5))))
        cmd = NotifyCmd(
          NotificationId.unsafe("ord/2/hold/email"),
          aliceEmail,
          Some(OrderId.unsafe("ord-2")),
          NotificationContent.OrderOnHold(sampleRef, "missing bleed")
        )
        _ <- svc.enqueue(cmd).orDieAny
        // Attempt 1 fails -> backoff 1m
        r1 <- svc.dispatchDueAt(Instant.now().plusSeconds(5))
        l1 <- svc.listForOrder(OrderId.unsafe("ord-2"))
        // Too early for attempt 2
        r1b <- svc.dispatchDueAt(l1.head.nextAttemptAt.get.minusSeconds(1))
        // Attempt 2 fails -> backoff 5m
        r2 <- svc.dispatchDueAt(l1.head.nextAttemptAt.get)
        l2 <- svc.listForOrder(OrderId.unsafe("ord-2"))
        // Attempt 3 fails -> reaches maxAttempts = 3 -> Failed
        r3  <- svc.dispatchDueAt(l2.head.nextAttemptAt.get)
        l3  <- svc.listForOrder(OrderId.unsafe("ord-2"))
        cnt <- attempts.get
      yield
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
      for
        svc <- makeService(_ => ZIO.fail(DeliveryError("550 no such user", permanent = true)))
        cmd = NotifyCmd(
          NotificationId.unsafe("ord/3/accepted/email"),
          aliceEmail,
          Some(OrderId.unsafe("ord-3")),
          NotificationContent.OrderAccepted(sampleRef)
        )
        _   <- svc.enqueue(cmd).orDieAny
        rep <- svc.dispatchDueAt(Instant.now().plusSeconds(5))
        log <- svc.listForOrder(OrderId.unsafe("ord-3"))
      yield
        assert(rep == DispatchReport(0, 0, 1))
        assert(log.head.status == DeliveryStatus.Failed)
        assert(log.head.attempts == 1)
        assert(log.head.nextAttemptAt.isEmpty)
    }
  }

  "multi-channel routing" - {
    "NotificationRenderer.byChannel rejects unsupported channels and NotificationService rejects channel mismatches" in {
      val emailOnly = NotificationRenderer.byChannel(Map(NotificationChannel.Email -> stubRenderer))
      val buggyRenderer: NotificationRenderer = (_, _) => ZIO.succeed(RenderedMessage.Sms("wrong channel"))
      for
        svc1 <- makeService(NotificationSender.logging, renderer = emailOnly)
        res1 <- (
          svc1
            .enqueue(
              NotifyCmd(NotificationId.unsafe("sms/1"), bobSms, None, NotificationContent.OrderAccepted(sampleRef))
            )
          )
          .either
        svc2 <- makeService(NotificationSender.logging, renderer = buggyRenderer)
        res2 <- (
          svc2
            .enqueue(
              NotifyCmd(
                NotificationId.unsafe("email/1"),
                aliceEmail,
                None,
                NotificationContent.OrderAccepted(sampleRef)
              )
            )
          )
          .either
      yield
        assert(res1 == Left(NotificationError.UnsupportedChannel(NotificationChannel.Sms)))
        assert(
          res2 == Left(NotificationError.ChannelMismatch(NotificationChannel.Email, NotificationChannel.Sms))
        )
    }

    "NotificationSender.byChannel routes Email, Sms and WhatsApp to their respective adapters" in {
      for
        emailLog <- Ref.make(List.empty[NotificationId])
        smsLog   <- Ref.make(List.empty[NotificationId])
        sender = NotificationSender.byChannel(
          Map(
            NotificationChannel.Email -> (n => emailLog.update(_ :+ n.id)),
            NotificationChannel.Sms   -> (n => smsLog.update(_ :+ n.id))
          )
        )
        svc <- makeService(sender)
        _   <- svc
          .enqueue(
            NotifyCmd(NotificationId.unsafe("e1"), aliceEmail, None, NotificationContent.OrderAccepted(sampleRef))
          )
          .orDieAny
        _ <- svc
          .enqueue(
            NotifyCmd(NotificationId.unsafe("s1"), bobSms, None, NotificationContent.ReadyForPickup(sampleRef, None))
          )
          .orDieAny
        _ <- svc
          .enqueue(
            NotifyCmd(NotificationId.unsafe("w1"), carolWa, None, NotificationContent.OrderDispatched(sampleRef, None))
          )
          .orDieAny
        rep <- svc.dispatchDueAt(Instant.now().plusSeconds(5))
        es  <- emailLog.get
        ss  <- smsLog.get
      yield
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
