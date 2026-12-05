package mpbuilder.notifications

import mpbuilder.notifications.core.*
import mpbuilder.shared.*
import kyo.*
import kyo.test.Test
import java.time.{Duration as JDuration, Instant}

class NotificationsSpec extends Test[Any]:

  private val member = OrderRef("ORD-2026-0001", hasAccount = true)
  private val guest  = OrderRef("ORD-2026-0002", hasAccount = false)
  private val place  = PickupPlace("PrintCraft Praha", "Korunní 45, Praha", Some("Po–Pá 9–17"))

  /** One sample of every kind (exhaustive by construction: `kind` is matched below). */
  private val samples: List[NotificationContent] = List(
    NotificationContent.OrderReceived(
      member,
      List(OrderLineSummary("Business cards", 500, 2), OrderLineSummary("Flyers A5", 1000, 1)),
      totalGross = Money("4961.50"),
      currency = Currency.CZK,
      delivery = DeliveryInfo.Pickup(place),
      payment = PaymentInfo.BankTransfer("CZ65 0800 0000 1920 0014 5399", Some("GIBACZPX"), "PrintCraft s.r.o.", "20260001"),
    ),
    NotificationContent.PaymentReceived(member, Money("4961.50"), Currency.CZK),
    NotificationContent.OrderAccepted(member),
    NotificationContent.OrderOnHold(member, "Please confirm the Pantone colour."),
    NotificationContent.OrderResumed(member),
    NotificationContent.ReadyForPickup(member, Some(place)),
    NotificationContent.OrderDispatched(member, Some("PPL")),
    NotificationContent.OrderCancelled(guest, "Duplicate order"),
    NotificationContent.ArtworkChangesRequested(guest, "Flyers A5 – front", "Add 3 mm bleed <b>please</b>"),
    NotificationContent.ArtworkRejected(member, "Business cards", "Wrong format"),
  )

  private val settings = NotificationSettings(
    from = Mailbox(EmailAddress.unsafe("orders@shop.test"), Some("Shop")),
    replyTo = Some(EmailAddress.unsafe("help@shop.test")),
    accountUrl = Some("https://shop.test/#/account"),
  )

  private def recipient(lang: Language) = Recipient(EmailAddress.unsafe("jana@example.cz"), "Jana Nováková", lang)

  private def orderNumberOf(c: NotificationContent): String = c match
    case NotificationContent.OrderReceived(o, _, _, _, _, _)      => o.number
    case NotificationContent.PaymentReceived(o, _, _)             => o.number
    case NotificationContent.OrderAccepted(o)                     => o.number
    case NotificationContent.OrderOnHold(o, _)                    => o.number
    case NotificationContent.OrderResumed(o)                      => o.number
    case NotificationContent.ReadyForPickup(o, _)                 => o.number
    case NotificationContent.OrderDispatched(o, _)                => o.number
    case NotificationContent.OrderCancelled(o, _)                 => o.number
    case NotificationContent.ArtworkChangesRequested(o, _, _)     => o.number
    case NotificationContent.ArtworkRejected(o, _, _)             => o.number

  // ── Test doubles ───────────────────────────────────────────────────────────

  private final class MemoryRepo(ref: AtomicRef[Map[NotificationId, Notification]]) extends NotificationRepository:
    def insertIfAbsent(n: Notification): Boolean < Async =
      ref.modify(m => if m.contains(n.id) then (false, m) else (true, m + (n.id -> n)))
    def update(n: Notification): Unit < Async                  = ref.update(_ + (n.id -> n))
    def due(now: Instant, limit: Int): List[Notification] < Async = ref.get.map(m => NotificationQueries.due(m.values, now, limit))
    def search(f: NotificationFilter): List[Notification] < Async = ref.get.map(m => NotificationQueries.search(m.values, f))
    def get(id: NotificationId): Notification < Async           = ref.get.map(_(id))

  /** Answers each send with the next scripted outcome (`None` = success), then succeeds. */
  private final class ScriptedSender(script: AtomicRef[List[Option[EmailDeliveryError]]], sent: AtomicRef[Chunk[EmailMessage]])
      extends EmailSender:
    def send(m: EmailMessage): Unit < (Async & Abort[EmailDeliveryError]) =
      script.modify(s => (s.headOption.flatten, s.drop(1))).map {
        case Some(err) => Abort.fail(err)
        case None      => sent.update(_.append(m))
      }

  private final case class Fixture(svc: NotificationServiceLive, repo: MemoryRepo, sent: AtomicRef[Chunk[EmailMessage]])

  private val policy = RetryPolicy(maxAttempts = 3, backoff = List(JDuration.ofMinutes(1), JDuration.ofMinutes(10)))

  private def fixture(script: List[Option[EmailDeliveryError]] = Nil): Fixture < Sync =
    for
      store <- AtomicRef.init(Map.empty[NotificationId, Notification])
      s     <- AtomicRef.init(script)
      sent  <- AtomicRef.init(Chunk.empty[EmailMessage])
      repo   = new MemoryRepo(store)
    yield Fixture(NotificationServiceLive(repo, new ScriptedSender(s, sent), settings, policy, batchSize = 10), repo, sent)

  private val orderId = OrderId.unsafe("ord-1")
  private def cmd(id: String, content: NotificationContent = samples(2)) =
    NotifyCmd(NotificationId.unsafe(id), recipient(Language.En), Some(orderId), content)

  private val t0 = Instant.parse("2026-12-01T10:00:00Z")

  "NotificationsSpec" - {

    "every kind renders a complete mail in English and Czech" in {
      assert(samples.map(_.kind).toSet == NotificationKind.values.toSet)
      samples.foreach { content =>
        val en = EmailTemplates.render(content, recipient(Language.En), settings)
        val cs = EmailTemplates.render(content, recipient(Language.Cs), settings)
        List(en, cs).foreach { m =>
          assert(m.subject.contains(orderNumberOf(content)), s"${content.kind} subject: ${m.subject}")
          assert(m.subject.endsWith("| PrintCraft Studio"))
          assert(m.text.trim.nonEmpty && m.html.startsWith("<!doctype html>"))
        }
        assert(en.subject != cs.subject, s"${content.kind} is not translated")
        assert(en.text != cs.text)
        assert(cs.html.contains("""<html lang="cs">"""))
      }
      succeed
    }

    "the order-received mail lists lines, total and the bank-transfer details" in {
      val m = EmailTemplates.render(samples.head, recipient(Language.Cs), settings)
      assert(m.text.contains("2 × 500 ks"))
      assert(m.text.contains("Celkem vč. DPH a dopravy") && m.text.contains("4 961,50 Kč"))
      assert(m.text.contains("Variabilní symbol") && m.text.contains("20260001"))
      assert(m.text.contains("Vyzvednutí: PrintCraft Praha"))
      assert(m.text.contains("Zobrazit objednávku: https://shop.test/#/account"))
      val en = EmailTemplates.render(samples.head, recipient(Language.En), settings)
      assert(en.text.startsWith("Hello Jana Nováková,"))
      assert(en.text.contains("CZK 4,961.50"))
    }

    "staff text is escaped in HTML, guests get no account link" in {
      val m = EmailTemplates.render(samples(8), recipient(Language.En), settings)
      assert(m.html.contains("Add 3 mm bleed &lt;b&gt;please&lt;/b&gt;"))
      assert(!m.html.contains("<b>please</b>"))
      assert(m.text.contains("> Add 3 mm bleed <b>please</b>"))
      assert(!m.text.contains("https://shop.test"))
      assert(m.text.contains("replying to this e-mail"))
    }

    "enqueue stores a rendered Pending notification once per id" in {
      for
        fx     <- fixture()
        first  <- fx.svc.enqueue(cmd("n-1"))
        again  <- fx.svc.enqueue(cmd("n-1", samples(3)))
        stored <- fx.repo.get(NotificationId.unsafe("n-1"))
      yield
        assert(first && !again)
        assert(stored.status == DeliveryStatus.Pending && stored.kind == NotificationKind.OrderAccepted)
        assert(stored.email.subject.contains("ORD-2026-0001"))
    }

    "dispatch sends due mails with the configured sender and marks them Sent" in {
      for
        fx     <- fixture()
        _      <- fx.svc.enqueue(cmd("n-1"))
        report <- fx.svc.dispatchDue
        again  <- fx.svc.dispatchDue
        sent   <- fx.sent.get
        stored <- fx.repo.get(NotificationId.unsafe("n-1"))
      yield
        assert(report == DispatchReport(sent = 1, retrying = 0, failed = 0))
        assert(again == DispatchReport.empty)
        assert(sent.map(m => (m.from.email.value, m.to.email.value, m.replyTo.map(_.value))) ==
          Chunk(("orders@shop.test", "jana@example.cz", Some("help@shop.test"))))
        assert(stored.status == DeliveryStatus.Sent && stored.attempts == 1 && stored.sentAt.isDefined)
    }

    "a transient failure is retried after the backoff, a permanent one is given up" in {
      val transient = Some(EmailDeliveryError("421 try later"))
      val permanent = Some(EmailDeliveryError("550 no such user", permanent = true))
      for
        fx      <- fixture(List(transient, permanent))
        _       <- fx.svc.enqueue(cmd("n-1"))
        _       <- fx.repo.update(Delivery.create(cmd("n-2"), settings, t0).copy(createdAt = t0.plusSeconds(1)))
        _       <- fx.repo.update(Delivery.create(cmd("n-1"), settings, t0))
        r1      <- fx.svc.dispatchDueAt(t0)
        early   <- fx.svc.dispatchDueAt(t0.plusSeconds(30))
        r2      <- fx.svc.dispatchDueAt(t0.plusSeconds(60))
        n1      <- fx.repo.get(NotificationId.unsafe("n-1"))
        n2      <- fx.repo.get(NotificationId.unsafe("n-2"))
      yield
        assert(r1 == DispatchReport(sent = 0, retrying = 1, failed = 1))
        assert(early == DispatchReport.empty)
        assert(r2 == DispatchReport(sent = 1, retrying = 0, failed = 0))
        assert(n1.status == DeliveryStatus.Sent && n1.attempts == 2)
        assert(n2.status == DeliveryStatus.Failed && n2.attempts == 1 && n2.lastError.contains("550 no such user"))
    }

    "delivery is given up after the maximum number of attempts" in {
      val err = Some(EmailDeliveryError("timeout"))
      for
        fx <- fixture(List(err, err, err, err))
        _  <- fx.repo.update(Delivery.create(cmd("n-1"), settings, t0))
        _  <- fx.svc.dispatchDueAt(t0)
        _  <- fx.svc.dispatchDueAt(t0.plusSeconds(60))
        n  <- fx.repo.get(NotificationId.unsafe("n-1"))
        _  <- fx.svc.dispatchDueAt(t0.plusSeconds(60 + 600))
        gaveUp <- fx.repo.get(NotificationId.unsafe("n-1"))
      yield
        assert(n.status == DeliveryStatus.Pending && n.attempts == 2 && n.nextAttemptAt.contains(t0.plusSeconds(660)))
        assert(gaveUp.status == DeliveryStatus.Failed && gaveUp.attempts == 3 && gaveUp.nextAttemptAt.isEmpty)
    }

    "the delivery log lists one order's mails, newest first" in {
      val other = OrderId.unsafe("ord-2")
      for
        fx   <- fixture()
        _    <- fx.repo.update(Delivery.create(cmd("a"), settings, t0))
        _    <- fx.repo.update(Delivery.create(cmd("b"), settings, t0.plusSeconds(5)))
        _    <- fx.repo.update(Delivery.create(cmd("c").copy(orderId = Some(other)), settings, t0.plusSeconds(9)))
        mine <- fx.svc.listForOrder(orderId)
        all  <- fx.svc.listRecent(2)
      yield
        assert(mine.map(_.id.value) == List("b", "a"))
        assert(all.map(_.id.value) == List("c", "b"))
    }
  }
