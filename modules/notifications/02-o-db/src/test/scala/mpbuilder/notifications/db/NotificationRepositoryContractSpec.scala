package mpbuilder.notifications
package db

import core.*
import kyo.*
import kyo.test.*
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.shared.*

import java.time.Instant

class NotificationRepositoryContractSpec extends Test[Any]:

  private type Fresh = NotificationRepository < (Async & Scope & Abort[Throwable])

  private final class InMemoryNotificationRepository(ref: AtomicRef[Map[NotificationId, Notification]])
      extends NotificationRepository:
    override def insertIfAbsent(n: Notification): Boolean < Async =
      ref.modify { map =>
        if map.contains(n.id) then (false, map) else (true, map + (n.id -> n))
      }
    override def update(n: Notification): Unit < Async =
      ref.update(_ + (n.id -> n))
    override def due(now: Instant, limit: Int): List[Notification] < Async =
      ref.get.map(m => NotificationQueries.due(m.values, now, limit))
    override def search(filter: NotificationFilter): List[Notification] < Async =
      ref.get.map(m => NotificationQueries.search(m.values, filter))

  private def inMemory: Fresh =
    AtomicRef.init(Map.empty[NotificationId, Notification]).map(new InMemoryNotificationRepository(_))

  private def postgres: Fresh =
    PostgresTestSupport.database(List(NotificationsDb.migrations)).map(NotificationsDb.repository)

  private val t0     = Instant.parse("2026-12-01T10:00:00Z")
  private val order1 = OrderId.unsafe("ord-1")
  private val order2 = OrderId.unsafe("ord-2")

  private def emailNote(id: String, order: Option[OrderId], at: Instant, lang: Language = Language.Cs): Notification =
    Delivery.create(
      NotifyCmd(
        NotificationId.unsafe(id),
        Recipient("Jana Nováková", lang, RecipientAddress.Email(EmailAddress.unsafe("jana@example.cz"))),
        order,
        NotificationContent.OrderOnHold(OrderRef("ORD-1", OrderPage.Account), "Barva <Pantone>")
      ),
      RenderedMessage
        .Email("Objednávka ORD-1 pozastavena", "Důvod: Barva <Pantone>", "<p>Důvod: Barva &lt;Pantone&gt;</p>"),
      at
    )

  private def smsNote(id: String, order: Option[OrderId], at: Instant, lang: Language = Language.En): Notification =
    Delivery.create(
      NotifyCmd(
        NotificationId.unsafe(id),
        Recipient("John Doe", lang, RecipientAddress.Sms(NonEmptyString.unsafe("+420777123456"))),
        order,
        NotificationContent.ReadyForPickup(OrderRef("ORD-2", OrderPage.Guest("guest-order-link-key-2")), None)
      ),
      RenderedMessage.Sms("Order ORD-2 is ready for pickup."),
      at
    )

  private def whatsAppNote(
      id: String,
      order: Option[OrderId],
      at: Instant,
      lang: Language = Language.Cs
  ): Notification =
    Delivery.create(
      NotifyCmd(
        NotificationId.unsafe(id),
        Recipient("Petr Svoboda", lang, RecipientAddress.WhatsApp(NonEmptyString.unsafe("+420601999888"))),
        order,
        NotificationContent.OrderDispatched(OrderRef("ORD-3", OrderPage.Account), Some("PPL"))
      ),
      RenderedMessage.WhatsApp("order_dispatched", lang.code, List("ORD-3", "PPL")),
      at
    )

  private def contract(label: String, fresh: => Fresh): Unit =
    label - {
      "insertIfAbsent is idempotent per id and round-trips Email, Sms and WhatsApp payloads" in {
        val email = emailNote("n-email", Some(order1), t0, Language.En)
        val sms   = smsNote("n-sms", Some(order1), t0.plusSeconds(1), Language.Cs)
        val wa    = whatsAppNote("n-wa", None, t0.plusSeconds(2), Language.Cs)
        for
          repo <- fresh
          e1   <- repo.insertIfAbsent(email)
          e2   <- repo.insertIfAbsent(email.copy(attempts = 3))
          s1   <- repo.insertIfAbsent(sms)
          w1   <- repo.insertIfAbsent(wa)
          back <- repo.search(NotificationFilter())
        yield
          assert(e1 && !e2 && s1 && w1)
          assert(back == List(wa, sms, email))
      }

      "delivery state transitions round-trip (Pending -> retry -> Sent / Failed)" in {
        val a       = emailNote("a", Some(order1), t0)
        val b       = smsNote("b", Some(order2), t0.plusSeconds(1))
        val c       = whatsAppNote("c", None, t0.plusSeconds(2))
        val aRetry  = Delivery.failed(a, DeliveryError("421 busy"), RetryPolicy.default, t0.plusSeconds(10))
        val aSent   = Delivery.sent(aRetry, t0.plusSeconds(70))
        val bRetry  = Delivery.failed(b, DeliveryError("SMS gateway timeout"), RetryPolicy.default, t0.plusSeconds(10))
        val cFailed = Delivery.failed(
          c,
          DeliveryError("Template rejected", permanent = true),
          RetryPolicy.default,
          t0.plusSeconds(10)
        )
        for
          repo <- fresh
          _    <- Kyo.foreachDiscard(List(a, b, c))(repo.insertIfAbsent(_).unit)
          _    <- repo.update(aRetry)
          midA <- repo.search(NotificationFilter(orderId = Some(order1)))
          _    <- Kyo.foreachDiscard(List(aSent, bRetry, cFailed))(repo.update)
          back <- repo.search(NotificationFilter())
        yield
          assert(midA == List(aRetry))
          assert(back.sortBy(_.id.value) == List(aSent, bRetry, cFailed))
      }

      "due and search (orderId, channel, limit) agree with NotificationQueries" in {
        val all = List(
          emailNote("p-old", Some(order1), t0),
          smsNote("p-new", Some(order2), t0.plusSeconds(30)),
          Delivery.failed(
            whatsAppNote("p-retry", Some(order1), t0.plusSeconds(5)),
            DeliveryError("transient"),
            RetryPolicy.default,
            t0.plusSeconds(10)
          ),
          Delivery.sent(emailNote("s", Some(order1), t0.plusSeconds(20)), t0.plusSeconds(21)),
          Delivery.failed(
            smsNote("f", None, t0.plusSeconds(25)),
            DeliveryError("invalid number", permanent = true),
            RetryPolicy.default,
            t0.plusSeconds(26)
          )
        )
        val instants = List(t0.minusSeconds(1), t0, t0.plusSeconds(30), t0.plusSeconds(3600))
        val filters  = List(
          NotificationFilter(),
          NotificationFilter(orderId = Some(order1)),
          NotificationFilter(channel = Some(NotificationChannel.Email)),
          NotificationFilter(channel = Some(NotificationChannel.Sms)),
          NotificationFilter(channel = Some(NotificationChannel.WhatsApp)),
          NotificationFilter(orderId = Some(order1), channel = Some(NotificationChannel.Email)),
          NotificationFilter(orderId = Some(order1), channel = Some(NotificationChannel.WhatsApp)),
          NotificationFilter(limit = 2)
        )
        for
          repo <- fresh
          _    <- Kyo.foreachDiscard(all)(n =>
            repo
              .insertIfAbsent(n.copy(status = DeliveryStatus.Pending, nextAttemptAt = Some(n.createdAt), sentAt = None))
              .andThen(repo.update(n))
          )
          dues   <- Kyo.foreach(instants)(at => repo.due(at, 10))
          dueTop <- repo.due(t0.plusSeconds(3600), 1)
          found  <- Kyo.foreach(filters)(repo.search)
        yield
          assert(
            dues.toList.map(_.map(_.id.value)) == instants.map(at =>
              NotificationQueries.due(all, at, 10).map(_.id.value)
            )
          )
          assert(dues(2).map(_.id.value) == List("p-old", "p-new"))
          assert(dueTop.map(_.id.value) == List("p-old"))
          assert(
            found.toList.map(_.map(_.id.value)) == filters.map(f => NotificationQueries.search(all, f).map(_.id.value))
          )
      }
    }

  "NotificationRepositoryContractSpec" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
  }
