package mpbuilder.notifications
package db

import core.*
import kyo.*
import kyo.test.*
import mpbuilder.notifications.sample.NotificationsSampleWiring
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.shared.*

import java.time.Instant

class NotificationRepositoryContractSpec extends Test[Any]:

  private type Fresh = NotificationRepository < (Async & Scope & Abort[Throwable])

  private def inMemory: Fresh = NotificationsSampleWiring.repository
  private def postgres: Fresh = PostgresTestSupport.database(List(NotificationsDb.migrations)).map(NotificationsDb.repository)

  private val t0       = Instant.parse("2026-12-01T10:00:00Z")
  private val settings = NotificationSettings()
  private val order1   = OrderId.unsafe("ord-1")
  private val order2   = OrderId.unsafe("ord-2")

  private def note(id: String, order: Option[OrderId], at: Instant, lang: Language = Language.Cs): Notification =
    Delivery.create(
      NotifyCmd(
        NotificationId.unsafe(id),
        Recipient(EmailAddress.unsafe("jana@example.cz"), "Jana Nováková", lang),
        order,
        NotificationContent.OrderOnHold(OrderRef("ORD-1", hasAccount = true), "Barva <Pantone>"),
      ),
      settings,
      at,
    )

  private def contract(label: String, fresh: => Fresh): Unit =
    label - {
      "insert stores once per id; every field round-trips" in {
        val n = note("n-1", Some(order1), t0, Language.En)
        for
          repo   <- fresh
          first  <- repo.insertIfAbsent(n)
          second <- repo.insertIfAbsent(n.copy(attempts = 3))
          back   <- repo.search(NotificationFilter())
        yield
          assert(first && !second)
          assert(back == List(n))
      }

      "delivery state updates round-trip (sent, retrying, failed)" in {
        val a      = note("a", Some(order1), t0)
        val b      = note("b", None, t0)
        val c      = note("c", None, t0)
        val sent   = Delivery.sent(a, t0.plusSeconds(1))
        val retry  = Delivery.failed(b, EmailDeliveryError("421 busy"), RetryPolicy.default, t0.plusSeconds(1))
        val failed = Delivery.failed(c, EmailDeliveryError("550 unknown", permanent = true), RetryPolicy.default, t0.plusSeconds(1))
        for
          repo <- fresh
          _    <- Kyo.foreachDiscard(List(a, b, c))(repo.insertIfAbsent(_).unit)
          _    <- Kyo.foreachDiscard(List(sent, retry, failed))(repo.update)
          back <- repo.search(NotificationFilter())
        yield assert(back.sortBy(_.id.value) == List(sent, retry, failed))
      }

      "due and search agree with the reference NotificationQueries semantics" in {
        val all = List(
          note("p-old", Some(order1), t0),
          note("p-new", Some(order2), t0.plusSeconds(30)),
          Delivery.failed(note("p-retry", Some(order1), t0.plusSeconds(5)), EmailDeliveryError("x"), RetryPolicy.default, t0.plusSeconds(10)),
          Delivery.sent(note("s", Some(order1), t0.plusSeconds(20)), t0.plusSeconds(21)),
          Delivery.failed(note("f", None, t0.plusSeconds(25)), EmailDeliveryError("x", permanent = true), RetryPolicy.default, t0.plusSeconds(26)),
        )
        val instants = List(t0.minusSeconds(1), t0, t0.plusSeconds(30), t0.plusSeconds(3600))
        val filters  = List(NotificationFilter(), NotificationFilter(orderId = Some(order1)), NotificationFilter(limit = 2))
        for
          repo   <- fresh
          _      <- Kyo.foreachDiscard(all)(n => repo.insertIfAbsent(n.copy(status = DeliveryStatus.Pending, nextAttemptAt = Some(n.createdAt), sentAt = None)).andThen(repo.update(n)))
          dues   <- Kyo.foreach(instants)(at => repo.due(at, 10))
          dueTop <- repo.due(t0.plusSeconds(3600), 1)
          found  <- Kyo.foreach(filters)(repo.search)
        yield
          assert(dues.toList.map(_.map(_.id.value)) == instants.map(at => NotificationQueries.due(all, at, 10).map(_.id.value)))
          assert(dues(2).map(_.id.value) == List("p-old", "p-new"))
          assert(dueTop.map(_.id.value) == List("p-old"))
          assert(found.toList.map(_.map(_.id.value)) == filters.map(f => NotificationQueries.search(all, f).map(_.id.value)))
      }
    }

  "NotificationRepositoryContractSpec" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
  }
