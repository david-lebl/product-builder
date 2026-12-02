package mpbuilder.ordering
package db

import core.*
import mpbuilder.ordering.sample.*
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
      carts  <- OrderingSampleWiring.cartRepository(Nil)
      orders <- OrderingSampleWiring.orderRepository(Nil)
      p      <- AtomicRef.init(List.empty[ShopPickupLocation])
      c      <- AtomicRef.init(Map.empty[Currency, List[CourierServiceOption]])
      a      <- AtomicRef.init(Map.empty[Currency, BankAccountConfig])
    yield Repos(carts, orders, new InMemoryDeliveryCatalogRepository(p, c, a))

  private def postgres: Fresh =
    PostgresTestSupport.database(List(OrderingDb.migrations)).map { db =>
      val r = OrderingDb.repositories(db)
      Repos(r.carts, r.orders, r.delivery)
    }

  private val orders = SampleSeedOrders.initialOrders
  private val staff  = OrderActor.Employee(EmployeeId.unsafe("emp-1"), Some(NonEmptyString.unsafe("Admin")))

  private def contract(label: String, fresh: => Fresh): Unit =
    label - {
      "carts: save, find & delete with Guest/Customer isolation" in {
        val src   = orders.head.lines.head
        val lineG = CartLine(OrderLineId.unsafe("cg-1"), src.product, src.runQuantity, src.versionCount, src.speed, src.price)
        val lineC = CartLine(OrderLineId.unsafe("cc-1"), src.product, src.runQuantity, src.versionCount, src.speed, src.price)
        val guest = Shopper.Guest(GuestId.unsafe("shared-ref"))
        val cust  = Shopper.Customer(CustomerId.unsafe("shared-ref"))
        val cartG = Cart(guest, NonEmptyChunk.single(lineG))
        val cartC = Cart(cust, NonEmptyChunk.single(lineC))
        for
          repo       <- fresh.map(_.carts)
          _          <- repo.save(cartG)
          _          <- repo.save(cartC)
          backG      <- repo.findByOwner(guest)
          backC      <- repo.findByOwner(cust)
          _          <- repo.delete(guest)
          afterDelG  <- repo.findByOwner(guest)
          afterDelC  <- repo.findByOwner(cust)
          missing    <- repo.findByOwner(Shopper.Guest(GuestId.unsafe("missing")))
        yield {
          assert(backG.contains(cartG))
          assert(backC.contains(cartC))
          assert(afterDelG.isEmpty)
          assert(afterDelC.contains(cartC))
          assert(missing.isEmpty)
        }
      }

      "carts: lines (with artworks), promo, edits and removals round-trip" in {
        val src   = orders.head.lines.head
        val owner = Shopper.Guest(GuestId.unsafe("guest-edit"))
        val promo = AppliedPromoSnapshot(DiscountCodeId.unsafe("promo-1"), NonEmptyString.unsafe("SPRING10"), Money("125.50"), freeDelivery = true)
        val line1 = CartLine(
          OrderLineId.unsafe("cl-1"), src.product, src.runQuantity, src.versionCount, src.speed, src.price,
          Map(ComponentKey.Main -> ArtworkId.unsafe("art-1")), Quantity.unsafe(3), Some(BigDecimal("12.5")), Some("Logo side first"),
        )
        val line2 = line1.copy(lineId = OrderLineId.unsafe("cl-2"), artworkIds = Map.empty, weightGrams = None, productionNote = None)
        val cart  = Cart(owner, NonEmptyChunk(line1, line2), Some(promo))
        for
          repo   <- fresh.map(_.carts)
          _      <- repo.save(cart)
          back   <- repo.findByOwner(owner)
          edited  = cart.removeLine(line1.lineId).toOption.flatten.get.withoutPromo
          _      <- repo.save(edited)
          back2  <- repo.findByOwner(owner)
        yield {
          assert(back.contains(cart))
          assert(back2.contains(edited))
        }
      }

      "carts: rejects duplicate artwork across shoppers without mutating either cart" in {
        val src   = orders.head.lines.head
        val owner1 = Shopper.Guest(GuestId.unsafe("guest-art-1"))
        val owner2 = Shopper.Customer(CustomerId.unsafe("cust-art-2"))
        val art1  = ArtworkId.unsafe("art-shared-1")
        val art2  = ArtworkId.unsafe("art-free-2")
        val line1 = CartLine(OrderLineId.unsafe("ca-1"), src.product, src.runQuantity, src.versionCount, src.speed, src.price, Map(ComponentKey.Main -> art1))
        val line2 = CartLine(
          OrderLineId.unsafe("ca-2"), src.product, src.runQuantity, src.versionCount, src.speed, src.price,
          Map(ComponentKey.unsafe("front") -> art2, ComponentKey.unsafe("back") -> art1),
        )
        val cart1 = Cart(owner1, NonEmptyChunk.single(line1))
        val cart2 = Cart(owner2, NonEmptyChunk.single(line2))
        for
          repo   <- fresh.map(_.carts)
          _      <- repo.save(cart1)
          res    <- repo.save(cart2).either
          back1  <- repo.findByOwner(owner1)
          back2  <- repo.findByOwner(owner2)
        yield {
          assert(res == Left(OrderError.ArtworkAlreadyInCart(art1)))
          assert(back1.contains(cart1))
          assert(back2.isEmpty)
        }
      }

      "carts: transfer atomically moves and merges carts with artworks" in {
        val src    = orders.head.lines.head
        val guest1 = Shopper.Guest(GuestId.unsafe("guest-tr-1"))
        val guest2 = Shopper.Guest(GuestId.unsafe("guest-tr-2"))
        val cust   = Shopper.Customer(CustomerId.unsafe("cust-tr"))
        val art1   = ArtworkId.unsafe("art-tr-1")
        val art2   = ArtworkId.unsafe("art-tr-2")
        val line1  = CartLine(OrderLineId.unsafe("ctr-1"), src.product, src.runQuantity, src.versionCount, src.speed, src.price, Map(ComponentKey.Main -> art1))
        val line2  = CartLine(OrderLineId.unsafe("ctr-2"), src.product, src.runQuantity, src.versionCount, src.speed, src.price, Map(ComponentKey.Main -> art2))
        val cartG1 = Cart(guest1, NonEmptyChunk.single(line1))
        val cartG2 = Cart(guest2, NonEmptyChunk.single(line2))
        val moved  = cartG1.copy(owner = cust)
        val merged = Cart(cust, NonEmptyChunk(line1, line2))
        for
          repo  <- fresh.map(_.carts)
          _     <- repo.save(cartG1)
          _     <- repo.transfer(guest1, moved)
          g1Now <- repo.findByOwner(guest1)
          cNow1 <- repo.findByOwner(cust)
          _     <- repo.save(cartG2)
          _     <- repo.transfer(guest2, merged)
          g2Now <- repo.findByOwner(guest2)
          cNow2 <- repo.findByOwner(cust)
        yield {
          assert(g1Now.isEmpty && cNow1.contains(moved))
          assert(g2Now.isEmpty && cNow2.contains(merged))
        }
      }

      "orders: promo, staff notes, line edits and cancellation round-trip" in {
        val base  = orders.find(o => !o.status.isTerminal && !o.status.isInstanceOf[OrderStatus.OnHold]).get
        val promo = AppliedPromoSnapshot(DiscountCodeId.unsafe("promo-2"), NonEmptyString.unsafe("VIP"), Money("10"))
        val t0    = Instant.parse("2026-03-02T10:00:00Z")
        val order = base
          .copy(appliedPromo = Some(promo), lines = base.lines.map(_.copy(specNote = Some("Use matte stock"))))
          .addNote(EmployeeId.unsafe("emp-2"), None, NonEmptyString.unsafe("Customer called"), t0)
          .addNote(EmployeeId.unsafe("emp-1"), Some(NonEmptyString.unsafe("Admin")), NonEmptyString.unsafe("Rush it"), t0.plusSeconds(60))
        for
          repo      <- fresh.map(_.orders)
          _         <- repo.save(order)
          back      <- repo.findById(order.id)
          cancelled <- Kyo.lift(
                         order.putOnHold(NonEmptyString.unsafe("Check stock"), staff, t0.plusSeconds(90))
                           .flatMap(_.transitionTo(OrderStatus.Cancelled(NonEmptyString.unsafe("Duplicate")), staff, None, t0.plusSeconds(120)))
                           .fold(e => throw new RuntimeException(e.message), identity)
                       )
          _         <- repo.save(cancelled)
          back2     <- repo.findById(order.id)
        yield {
          assert(back.contains(order))
          assert(back2.contains(cancelled))
        }
      }

      "sample orders round-trip with full status history, newest first" in {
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
          OrderFilter(statuses = Set(o.status.kind), paymentStatus = Some(o.payment.status), query = Some(c.fullName.value.take(4))),
        )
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

      "status transitions append to the immutable audit trail" in {
        val placed = orders.find(o => o.status == OrderStatus.Placed || o.status == OrderStatus.AwaitingPayment || o.status == OrderStatus.Confirmed).getOrElse(orders.head)
        val t0     = Instant.parse("2026-03-01T09:00:00Z")
        for
          repo     <- fresh.map(_.orders)
          _        <- repo.save(placed)
          held     <- Kyo.lift(placed.putOnHold(NonEmptyString.unsafe("Waiting for customer"), staff, t0).fold(e => throw new RuntimeException(e.message), identity))
          _        <- repo.save(held)
          back     <- repo.findById(placed.id).map(_.get)
        yield {
          assert(back == held)
          assert(back.statusHistory.size == placed.statusHistory.size + 1)
          assert(back.statusHistory.last.occurredAt == t0)
        }
      }

      "orders by customer" in {
        val withCustomer = orders.filter(_.customer.customerId.isDefined)
        val cid          = withCustomer.head.customer.customerId.get
        for
          repo <- fresh.map(_.orders)
          _    <- Kyo.foreachDiscard(orders)(repo.save)
          mine <- repo.search(OrderFilter(customerId = Some(cid)))
        yield {
          assert(mine.map(_.id).toSet == orders.filter(_.customer.customerId.contains(cid)).map(_.id).toSet)
          assert(mine.nonEmpty)
        }
      }

      "delivery settings: pickup locations, couriers per currency, bank accounts" in {
        val loc = SampleDeliveryCatalog.pickupLocations.head
        for
          repo  <- fresh.map(_.delivery)
          _     <- Kyo.foreachDiscard(SampleDeliveryCatalog.pickupLocations)(repo.savePickupLocation)
          _     <- Kyo.foreachDiscard(SampleDeliveryCatalog.courierOptionsByCurrency.values.flatten)(repo.saveCourierOption)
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

  "Ordering repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
  }
