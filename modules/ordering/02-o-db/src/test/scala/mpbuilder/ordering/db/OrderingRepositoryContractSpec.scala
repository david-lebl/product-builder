package mpbuilder.ordering
package db

import core.*
import mpbuilder.ordering.demo.{SampleDeliveryCatalog, SampleSeedOrders}
import mpbuilder.ordering.memory.OrderingMemory
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.shared.*
import kyo.*
import kyo.test.*

import java.time.Instant

class OrderingRepositoryContractSpec extends Test[Any]:

  private final case class Repos(carts: CartRepository, orders: OrderRepository, delivery: DeliveryCatalogRepository)

  private type Fresh = Repos < (Async & Scope & Abort[Throwable])

  private def inMemory: Fresh =
    for
      carts    <- OrderingMemory.cartRepository
      orders   <- OrderingMemory.orderRepository()
      delivery <- OrderingMemory.deliveryCatalog()
    yield Repos(carts, orders, delivery)

  private def postgres: Fresh =
    PostgresTestSupport.database(List(OrderingDb.migrations)).map { db =>
      val r = OrderingDb.repositories(db)
      Repos(r.carts, r.orders, r.delivery)
    }

  private val orders = SampleSeedOrders.initialOrders

  /** A cart line built from a seeded order line, priced in `currency`. */
  private def cartLine(id: String, currency: Currency): CartLine =
    val l = orders.head.lines.head
    CartLine(
      OrderLineId.unsafe(id),
      l.product,
      l.runQuantity,
      l.versionCount,
      l.speed,
      l.price.copy(currency = currency)
    )
  private val staff = Actor.Employee(EmployeeId.unsafe("emp-1"), NonEmptyString.unsafe("Admin"))

  private def contract(label: String, fresh: => Fresh): Unit =
    label - {
      "carts: one per shopper — save, find, overwrite, delete" in {
        val customer = Shopper.Customer(CustomerId.unsafe("same-ref"))
        val guest    = Shopper.Guest(GuestId.unsafe("same-ref"))
        val cart     = Cart.start(customer, cartLine("c1", Currency.CZK))
        CallContext.asSystem("test") {
          for
            repo  <- fresh.map(_.carts)
            _     <- repo.save(cart)
            _     <- repo.save(Cart.start(guest, cartLine("g1", Currency.EUR)))
            back  <- repo.find(customer)
            other <- repo.find(guest)
            more = cart.addLine(cartLine("c2", Currency.CZK)).toOption.get
            _       <- repo.save(more)
            updated <- repo.find(customer)
            _       <- repo.delete(customer)
            gone    <- repo.find(customer)
          yield {
            assert(back.contains(cart))
            assert(other.map(_.currency).contains(Currency.EUR))
            assert(updated.contains(more))
            assert(gone.isEmpty)
          }
        }
      }

      "carts: lines (with artworks), promo, edits and removals round-trip" in {
        val src   = orders.head.lines.head
        val promo = AppliedPromoSnapshot(
          DiscountCodeId.unsafe("promo-1"),
          NonEmptyString.unsafe("SPRING10"),
          Money("125.50"),
          freeDelivery = true
        )
        val line1 = CartLine(
          OrderLineId.unsafe("cl-1"),
          src.product,
          src.runQuantity,
          src.versionCount,
          src.speed,
          src.price,
          Map(ComponentKey.Main -> ArtworkId.unsafe("art-1")),
          Quantity.unsafe(3),
          Some(BigDecimal("12.5")),
          Some("Logo side first")
        )
        val line2 = line1.copy(
          lineId = OrderLineId.unsafe("cl-2"),
          artworkIds = Map.empty,
          weightGrams = None,
          productionNote = None
        )
        val owner = Shopper.Guest(GuestId.unsafe("guest-2"))
        val cart  = Cart(owner, NonEmptyChunk(line1, line2), Some(promo))
        CallContext.asSystem("test") {
          for
            repo <- fresh.map(_.carts)
            _    <- repo.save(cart)
            back <- repo.find(owner)
            edited = cart.removeLine(line1.lineId).toOption.flatten.get.withoutPromo
            _     <- repo.save(edited)
            back2 <- repo.find(owner)
          yield {
            assert(back.contains(cart))
            assert(back2.contains(edited))
          }
        }
      }

      "orders: promo, staff notes, line edits and cancellation round-trip" in {
        val base  = orders.find(o => !o.status.isTerminal && !o.status.isInstanceOf[OrderStatus.OnHold]).get
        val promo = AppliedPromoSnapshot(DiscountCodeId.unsafe("promo-2"), NonEmptyString.unsafe("VIP"), Money("10"))
        val t0    = Instant.parse("2026-03-02T10:00:00Z")
        val order = base
          .copy(appliedPromo = Some(promo), lines = base.lines.map(_.copy(specNote = Some("Use matte stock"))))
          .addNote(EmployeeId.unsafe("emp-2"), None, NonEmptyString.unsafe("Customer called"), t0)
          .addNote(
            EmployeeId.unsafe("emp-1"),
            Some(NonEmptyString.unsafe("Admin")),
            NonEmptyString.unsafe("Rush it"),
            t0.plusSeconds(60)
          )
        CallContext.asSystem("test") {
          for
            repo      <- fresh.map(_.orders)
            _         <- repo.save(order)
            back      <- repo.findById(order.id)
            cancelled <- Kyo.lift(
              order
                .putOnHold(NonEmptyString.unsafe("Check stock"), staff, t0.plusSeconds(90))
                .flatMap(
                  _.transitionTo(
                    OrderStatus.Cancelled(NonEmptyString.unsafe("Duplicate")),
                    staff,
                    None,
                    t0.plusSeconds(120)
                  )
                )
                .fold(e => throw new RuntimeException(e.message), identity)
            )
            _     <- repo.save(cancelled)
            back2 <- repo.findById(order.id)
          yield {
            assert(back.contains(order))
            assert(back2.contains(cancelled))
          }
        }
      }

      "sample orders round-trip with full status history, newest first" in {
        CallContext.asSystem("test") {
          for
            repo <- fresh.map(_.orders)
            _    <- Kyo.foreachDiscard(orders)(repo.save)
            all  <- repo.search(OrderFilter())
            one  <- repo.findById(orders.last.id)
          yield {
            assert(all == orders.sortBy(_.placedAt).reverse)
            assert(one.contains(orders.last))
          }
        }
      }

      "search agrees with the reference OrderFilter semantics" in {
        val o       = orders.find(_.customer.companyName.isDefined).getOrElse(orders.head)
        val c       = o.customer
        val filters = List(
          OrderFilter(),
          OrderFilter(statuses = Set(o.status.kind)),
          OrderFilter(statuses = Set(OrderStatusKind.Completed, OrderStatusKind.Cancelled, OrderStatusKind.Placed)),
          OrderFilter(paymentStatus = Some(o.payment.status)),
          OrderFilter(customerId = orders.flatMap(_.customer.customerId).headOption),
          OrderFilter(customerId = Some(CustomerId.unsafe("nobody"))),
          OrderFilter(query = Some(o.orderNumber.value.takeRight(3))),
          OrderFilter(query = Some(s"  ${c.fullName.value.toUpperCase}  ")),
          OrderFilter(query = Some(c.email.value.split('@').last)),
          OrderFilter(query = c.companyName.map(_.value.drop(2).toUpperCase)),
          OrderFilter(query = c.companyRegNo.map(_.value)),
          OrderFilter(query = Some("%")),
          OrderFilter(query = Some("   ")),
          OrderFilter(
            statuses = Set(o.status.kind),
            paymentStatus = Some(o.payment.status),
            query = Some(c.fullName.value.take(4))
          )
        )
        CallContext.asSystem("test") {
          for
            repo    <- fresh.map(_.orders)
            _       <- Kyo.foreachDiscard(orders)(repo.save)
            results <- Kyo.foreach(filters)(repo.search)
          yield {
            assert(results.toList.map(_.map(_.id)) == filters.map(f => OrderSearch(f, orders).map(_.id)))
            assert(results(7).exists(_.id == o.id))
            assert(results(13).exists(_.id == o.id))
            assert(results(5).isEmpty && results(11).isEmpty)
          }
        }
      }

      "status transitions append to the immutable audit trail" in {
        val placed = orders
          .find(o =>
            o.status == OrderStatus.Placed || o.status == OrderStatus.AwaitingPayment || o.status == OrderStatus.Confirmed
          )
          .getOrElse(orders.head)
        val t0 = Instant.parse("2026-03-01T09:00:00Z")
        CallContext.asSystem("test") {
          for
            repo <- fresh.map(_.orders)
            _    <- repo.save(placed)
            held <- Kyo.lift(
              placed
                .putOnHold(NonEmptyString.unsafe("Waiting for customer"), staff, t0)
                .fold(e => throw new RuntimeException(e.message), identity)
            )
            _    <- repo.save(held)
            back <- repo.findById(placed.id).map(_.get)
          yield {
            assert(back == held)
            assert(back.statusHistory.size == placed.statusHistory.size + 1)
            assert(back.statusHistory.last.occurredAt == t0)
          }
        }
      }

      "orders by customer" in {
        val withCustomer = orders.filter(_.customer.customerId.isDefined)
        val cid          = withCustomer.head.customer.customerId.get
        CallContext.asSystem("test") {
          for
            repo <- fresh.map(_.orders)
            _    <- Kyo.foreachDiscard(orders)(repo.save)
            mine <- repo.search(OrderFilter(customerId = Some(cid)))
          yield {
            assert(mine.map(_.id).toSet == orders.filter(_.customer.customerId.contains(cid)).map(_.id).toSet)
            assert(mine.nonEmpty)
          }
        }
      }

      "guest orders are found by their link key, and only by it" in {
        val guest = orders.find(_.accessKey.isDefined).get
        CallContext.asSystem("test") {
          for
            repo    <- fresh.map(_.orders)
            _       <- Kyo.foreachDiscard(orders)(repo.save)
            found   <- repo.findByAccessKey(guest.accessKey.get)
            unknown <- repo.findByAccessKey(OrderAccessKey.unsafe("no-such-order-link-key"))
          yield {
            assert(found.contains(guest))
            assert(unknown.isEmpty)
            assert(orders.filter(_.customer.customerId.isDefined).forall(_.accessKey.isEmpty))
          }
        }
      }

      "delivery settings: pickup locations, couriers per currency, bank accounts" in {
        val loc = SampleDeliveryCatalog.pickupLocations.head
        CallContext.asSystem("test") {
          for
            repo <- fresh.map(_.delivery)
            _    <- Kyo.foreachDiscard(SampleDeliveryCatalog.pickupLocations)(repo.savePickupLocation)
            _    <- Kyo.foreachDiscard(SampleDeliveryCatalog.courierOptionsByCurrency.values.flatten)(
              repo.saveCourierOption
            )
            _     <- Kyo.foreachDiscard(SampleDeliveryCatalog.bankAccounts.toList)((c, a) => repo.saveBankAccount(c, a))
            locs  <- repo.pickupLocations
            czk   <- repo.courierOptions(Currency.CZK)
            banks <- repo.allBankAccounts
            _     <- repo.deletePickupLocation(loc.id)
            _     <- repo.deleteCourierOption(czk.head.id, Currency.CZK)
            locs2 <- repo.pickupLocations
            czk2  <- repo.courierOptions(Currency.CZK)
            usd   <- repo.courierOptions(Currency.USD)
          yield {
            assert(locs == SampleDeliveryCatalog.pickupLocations)
            assert(czk == SampleDeliveryCatalog.courierOptionsByCurrency(Currency.CZK))
            assert(banks == SampleDeliveryCatalog.bankAccounts)
            assert(locs2.size == locs.size - 1)
            assert(czk2.size == czk.size - 1)
            assert(usd.size == SampleDeliveryCatalog.courierOptionsByCurrency.getOrElse(Currency.USD, Nil).size)
          }
        }
      }
    }

  "Ordering repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
  }
