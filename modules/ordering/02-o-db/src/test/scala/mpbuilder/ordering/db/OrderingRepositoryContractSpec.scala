package mpbuilder.ordering
package db

import core.*
import mpbuilder.ordering.demo.{SampleDeliveryCatalog, SampleSeedOrders}
import mpbuilder.ordering.memory.OrderingMemory
import mpbuilder.platform.db.PostgresTestSupport
import mpbuilder.shared.*
import mpbuilder.testkit.OxSpec
import ox.{Ox, supervised}

import java.time.Instant

class OrderingRepositoryContractSpec extends OxSpec:

  private final case class Repos(carts: CartRepository, orders: OrderRepository, delivery: DeliveryCatalogRepository)

  private type Fresh = Ox ?=> Repos

  private def inMemory: Fresh =
    Repos(
      OrderingMemory.cartRepository,
      OrderingMemory.orderRepository(),
      OrderingMemory.deliveryCatalog()
    )

  private def postgres: Fresh =
    val db = PostgresTestSupport.database(List(OrderingDb.migrations))
    val r  = OrderingDb.repositories(db)
    Repos(r.carts, r.orders, r.delivery)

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
  private val staff = OrderActor.Employee(EmployeeId.unsafe("emp-1"), Some(NonEmptyString.unsafe("Admin")))

  private def contract(label: String, make: Fresh): Unit =
    def fresh(using Ox): Repos = make
    label - {
      "carts: one per shopper — save, find, overwrite, delete" in supervised {
        val customer = Shopper.Customer(CustomerId.unsafe("same-ref"))
        val guest    = Shopper.Guest(GuestId.unsafe("same-ref"))
        val cart     = Cart.start(customer, cartLine("c1", Currency.CZK))
        val repo     = fresh.carts
        repo.save(cart)
        repo.save(Cart.start(guest, cartLine("g1", Currency.EUR)))
        val back    = repo.find(customer)
        val other   = repo.find(guest)
        val more    = cart.addLine(cartLine("c2", Currency.CZK)).toOption.get
        repo.save(more)
        val updated = repo.find(customer)
        repo.delete(customer)
        val gone    = repo.find(customer)
        assert(back.contains(cart))
        assert(other.map(_.currency).contains(Currency.EUR))
        assert(updated.contains(more))
        assert(gone.isEmpty)
      }

      "carts: lines (with artworks), promo, edits and removals round-trip" in supervised {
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
        val owner  = Shopper.Guest(GuestId.unsafe("guest-2"))
        val cart   = Cart(owner, NonEmptyChunk(line1, line2), Some(promo))
        val repo   = fresh.carts
        repo.save(cart)
        val back   = repo.find(owner)
        val edited = cart.removeLine(line1.lineId).toOption.flatten.get.withoutPromo
        repo.save(edited)
        val back2  = repo.find(owner)
        assert(back.contains(cart))
        assert(back2.contains(edited))
      }

      "orders: promo, staff notes, line edits and cancellation round-trip" in supervised {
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
        val repo = fresh.orders
        repo.save(order)
        val back      = repo.findById(order.id)
        val cancelled = order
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
        repo.save(cancelled)
        val back2 = repo.findById(order.id)
        assert(back.contains(order))
        assert(back2.contains(cancelled))
      }

      "sample orders round-trip with full status history, newest first" in supervised {
        val repo = fresh.orders
        orders.foreach(repo.save)
        val all  = repo.search(OrderFilter())
        val one  = repo.findById(orders.last.id)
        assert(all == orders.sortBy(_.placedAt).reverse)
        assert(one.contains(orders.last))
      }

      "search agrees with the reference OrderFilter semantics" in supervised {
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
        val repo = fresh.orders
        orders.foreach(repo.save)
        val results = filters.map(repo.search)
        assert(results.map(_.map(_.id)) == filters.map(f => OrderSearch(f, orders).map(_.id)))
        assert(results(7).exists(_.id == o.id))
        assert(results(13).exists(_.id == o.id))
        assert(results(5).isEmpty && results(11).isEmpty)
      }

      "status transitions append to the immutable audit trail" in supervised {
        val placed = orders
          .find(o =>
            o.status == OrderStatus.Placed || o.status == OrderStatus.AwaitingPayment || o.status == OrderStatus.Confirmed
          )
          .getOrElse(orders.head)
        val t0   = Instant.parse("2026-03-01T09:00:00Z")
        val repo = fresh.orders
        repo.save(placed)
        val held = placed
          .putOnHold(NonEmptyString.unsafe("Waiting for customer"), staff, t0)
          .fold(e => throw new RuntimeException(e.message), identity)
        repo.save(held)
        val back = repo.findById(placed.id).get
        assert(back == held)
        assert(back.statusHistory.size == placed.statusHistory.size + 1)
        assert(back.statusHistory.last.occurredAt == t0)
      }

      "orders by customer" in supervised {
        val withCustomer = orders.filter(_.customer.customerId.isDefined)
        val cid          = withCustomer.head.customer.customerId.get
        val repo         = fresh.orders
        orders.foreach(repo.save)
        val mine         = repo.search(OrderFilter(customerId = Some(cid)))
        assert(mine.map(_.id).toSet == orders.filter(_.customer.customerId.contains(cid)).map(_.id).toSet)
        assert(mine.nonEmpty)
      }

      "guest orders are found by their link key, and only by it" in supervised {
        val guest = orders.find(_.accessKey.isDefined).get
        val repo  = fresh.orders
        orders.foreach(repo.save)
        val found   = repo.findByAccessKey(guest.accessKey.get)
        val unknown = repo.findByAccessKey(OrderAccessKey.unsafe("no-such-order-link-key"))
        assert(found.contains(guest))
        assert(unknown.isEmpty)
        assert(orders.filter(_.customer.customerId.isDefined).forall(_.accessKey.isEmpty))
      }

      "delivery settings: pickup locations, couriers per currency, bank accounts" in supervised {
        val loc  = SampleDeliveryCatalog.pickupLocations.head
        val repo = fresh.delivery
        SampleDeliveryCatalog.pickupLocations.foreach(repo.savePickupLocation)
        SampleDeliveryCatalog.courierOptionsByCurrency.values.flatten.foreach(repo.saveCourierOption)
        SampleDeliveryCatalog.bankAccounts.foreach((c, a) => repo.saveBankAccount(c, a))
        val locs  = repo.pickupLocations
        val czk   = repo.courierOptions(Currency.CZK)
        val banks = repo.allBankAccounts
        repo.deletePickupLocation(loc.id)
        repo.deleteCourierOption(czk.head.id, Currency.CZK)
        val locs2 = repo.pickupLocations
        val czk2  = repo.courierOptions(Currency.CZK)
        val usd   = repo.courierOptions(Currency.USD)
        assert(locs == SampleDeliveryCatalog.pickupLocations)
        assert(czk == SampleDeliveryCatalog.courierOptionsByCurrency(Currency.CZK))
        assert(banks == SampleDeliveryCatalog.bankAccounts)
        assert(locs2.size == locs.size - 1)
        assert(czk2.size == czk.size - 1)
        assert(usd.size == SampleDeliveryCatalog.courierOptionsByCurrency.getOrElse(Currency.USD, Nil).size)
      }
    }

  "Ordering repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
  }
