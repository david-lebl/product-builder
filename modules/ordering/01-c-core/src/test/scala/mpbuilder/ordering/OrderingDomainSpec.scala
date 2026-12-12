package mpbuilder.ordering

import mpbuilder.ordering.core.*
import mpbuilder.shared.*
import kyo.*
import kyo.test.*
import java.time.Instant

class OrderingDomainSpec extends Test[Any]:

  private val now = Instant.parse("2026-03-10T10:00:00Z")

  private val address = Address(
    street = NonEmptyString.unsafe("Karlova 12"),
    city = NonEmptyString.unsafe("Praha"),
    postalCode = NonEmptyString.unsafe("11000"),
    countryCode = NonEmptyString.unsafe("CZ")
  )

  private val customerSnap = OrderCustomerSnapshot(
    customerId = Some(CustomerId.unsafe("cust-1")),
    segment = CustomerSegment.Business,
    fullName = NonEmptyString.unsafe("Petra Svobodová"),
    email = EmailAddress.unsafe("petra@agency.cz"),
    companyName = Some(NonEmptyString.unsafe("Agency s.r.o."))
  )

  private def sampleLine(id: String, currency: Currency, net: Money): OrderLine =
    val tax   = TaxRate.czStandard.taxOnNet(net)
    val gross = (net + tax).rounded
    OrderLine(
      lineId = OrderLineId.unsafe(id),
      product = ProductSnapshot(
        categoryId = CategoryId.unsafe("business-cards"),
        categoryName = LocalizedString("Business Cards"),
        catalogVersion = Version.unsafe("2026.1"),
        components = NonEmptyChunk(
          ComponentSnapshot(
            key = ComponentKey.Main,
            materialId = MaterialId.unsafe("art-350"),
            materialName = LocalizedString("Art 350g"),
            printingMethodId = Some(PrintingMethodId.unsafe("digital")),
            ink = Some(InkSnapshot.cmyk4_4),
            finishes = List(
              FinishSnapshot(
                FinishId.unsafe("matte-lam"),
                LocalizedString("Matte Lamination"),
                "Lamination",
                Some(FinishSnapshot.Side.Both),
                None
              )
            ),
            flatSize = Dimension2D.unsafeMm(90, 50),
            finishedSize = Dimension2D.unsafeMm(90, 50),
            sheetsUsed = 25
          )
        ),
        specs = ProductSpecSnapshot(
          dimensions = ProductSpecSnapshot.Dimensions.Flat2D(Dimension2D.unsafeMm(90, 50)),
          orientation = Some(ProductSpecSnapshot.Orientation.Landscape),
          bleed = NonNegativeMm.unsafe(3),
          binding = None,
          deliveryFormat = ProductSpecSnapshot.DeliveryFormat.CutSingles
        )
      ),
      runQuantity = Quantity.unsafe(500),
      versionCount = VersionCount.unsafe(5),
      speed = ManufacturingSpeed.Standard,
      price = LinePriceSnapshot(
        quoteId = QuoteId.unsafe(s"q-$id"),
        pricelistId = PricelistId.unsafe("czk-2026"),
        pricelistVersion = Version.unsafe("2026.1"),
        currency = currency,
        netAmount = net,
        taxRate = TaxRate.czStandard,
        taxAmount = tax,
        grossAmount = gross
      ),
      artworkIds = Map(ComponentKey.Main -> ArtworkId.unsafe("art-1"))
    )

  private final case class Services(
      orders: OrderService,
      carts: CartService,
      options: CheckoutOptionsService,
      bus: EventBus
  )

  private def services: Services < Sync =
    val orderRepo: OrderRepository < Sync =
      AtomicRef.init(Map.empty[OrderId, Order]).map { ref =>
        new OrderRepository:
          override def findById(id: OrderId): AppIO[Option[Order]]                = ref.get.map(_.get(id))
          override def findByAccessKey(key: OrderAccessKey): AppIO[Option[Order]] =
            ref.get.map(_.values.find(_.accessKey.contains(key)))
          override def search(filter: OrderFilter): AppIO[List[Order]] =
            ref.get.map(all => OrderSearch(filter, all.values))
          override def save(order: Order): AppIO[Unit] = ref.update(_ + (order.id -> order))
      }
    val cartRepo: CartRepository < Sync =
      AtomicRef.init(Map.empty[Shopper, Cart]).map { ref =>
        new CartRepository:
          override def find(owner: Shopper): AppIO[Option[Cart]] = ref.get.map(_.get(owner))
          override def save(cart: Cart): AppIO[Unit]             = ref.update(_ + (cart.owner -> cart))
          override def delete(owner: Shopper): AppIO[Unit]       = ref.update(_ - owner)
      }
    val deliveryRepo: DeliveryCatalogRepository =
      new DeliveryCatalogRepository:
        override def pickupLocations: AppIO[List[ShopPickupLocation]] = Kyo.lift(
          List(
            ShopPickupLocation(
              id = DeliveryOptionId.unsafe("shop-prague"),
              name = LocalizedString("Prague HQ", "Praha HQ"),
              address = LocalizedString("Wenceslas Sq 1", "Václavské nám. 1")
            )
          )
        )
        override def courierOptions(currency: Currency): AppIO[List[CourierServiceOption]] = Kyo.lift(
          if currency == Currency.CZK then
            List(
              CourierServiceOption(
                id = DeliveryOptionId.unsafe("courier-standard"),
                name = LocalizedString("Standard Courier", "Standardní kurýr"),
                estimatedDelivery = LocalizedString("2-3 days", "2-3 dny"),
                feeNet = Money("100.00"),
                currency = Currency.CZK,
                taxRate = TaxRate.czStandard,
                freeShippingThresholdNet = Some(Money("5000.00")),
                maxWeightGrams = Some(BigDecimal(20000))
              )
            )
          else Nil
        )
        override def bankAccount(currency: Currency): AppIO[Option[BankAccountConfig]] = Kyo.lift(
          Some(
            BankAccountConfig(
              NonEmptyString.unsafe("CZ6508000000192000145399"),
              None,
              NonEmptyString.unsafe("PrintShop s.r.o.")
            )
          )
        )
    for
      bus    <- EventBus.init
      orders <- orderRepo
      carts  <- cartRepo
    yield Services(
      OrderingCoreLayers.orderService(orders, bus),
      OrderingCoreLayers.cartService(carts),
      OrderingCoreLayers.checkoutOptionsService(deliveryRepo),
      bus
    )

  "OrderingDomainSpec" - {
    "ProductSnapshot derives artwork page counts from the ordered binding and print sides" in {
      val product  = sampleLine("l-pages", Currency.CZK, Money(BigDecimal(100))).product
      val oneSided = product.copy(components = product.components.map(_.copy(ink = Some(InkSnapshot.cmyk4_0))))
      val booklet  = product.copy(
        components = NonEmptyChunk(
          product.components.head.copy(key = ComponentKey.Cover),
          product.components.head.copy(key = ComponentKey.Body)
        ),
        specs = product.specs.copy(
          bleed = NonNegativeMm.unsafe(5),
          binding =
            Some(ProductSpecSnapshot.Binding(ProductSpecSnapshot.BindingMethod.SaddleStitch, 16, selfCover = false))
        )
      )
      val selfCover = booklet.copy(
        specs = booklet.specs.copy(binding =
          Some(ProductSpecSnapshot.Binding(ProductSpecSnapshot.BindingMethod.SaddleStitch, 16, selfCover = true))
        )
      )
      // Unbound product: one page per printed side
      assert(product.expectedArtworkPages(ComponentKey.Main) == 2)
      assert(oneSided.expectedArtworkPages(ComponentKey.Main) == 1)
      assert(booklet.expectedArtworkPages(ComponentKey.Body) == 12)
      assert(booklet.expectedArtworkPages(ComponentKey.Cover) == 2)
      assert(selfCover.expectedArtworkPages(ComponentKey.Body) == 16)
      assert(booklet.bleed == NonNegativeMm.unsafe(5))
    }

    "Cart enforces currency consistency across lines, scales copies, and applies cart-level promo with VAT" in {
      val czkLine     = sampleLine("l1", Currency.CZK, Money(1000))
      val eurLine     = sampleLine("l2", Currency.EUR, Money(40))
      val cartLineCzk = CartLine(
        czkLine.lineId,
        czkLine.product,
        czkLine.runQuantity,
        czkLine.versionCount,
        czkLine.speed,
        czkLine.price,
        weightGrams = Some(BigDecimal(500))
      )
      val cartLineEur = CartLine(
        eurLine.lineId,
        eurLine.product,
        eurLine.runQuantity,
        eurLine.versionCount,
        eurLine.speed,
        eurLine.price
      )

      val added1  = Cart.start(Shopper.Guest(GuestId.unsafe("guest-1")), cartLineCzk)
      val added2  = added1.addLine(cartLineEur)
      val doubled = added1.updateLine(cartLineCzk.lineId)(_.copy(copies = Quantity.unsafe(2)))
      val removed = added1.removeLine(cartLineCzk.lineId)
      val promo   =
        AppliedPromoSnapshot(DiscountCodeId.unsafe("save10"), NonEmptyString.unsafe("SAVE10"), Money("200.00"))
      val withPr = doubled.map(_.withPromo(promo).toView)

      // 2 copies × 1000 net = 2000 net; -200 promo = 1800 net; 21% VAT = 378.00; gross = 2178.00; weight = 1000g
      assert(added1.currency == Currency.CZK) // a cart takes its first line's currency
      assert(added1.toView.netTotal == Money("1000.00"))
      assert(removed == Right(None)) // removing the last line ends the cart
      assert(added2 == Left(OrderError.CurrencyMismatch(Currency.CZK, Currency.EUR)))
      assert(withPr.map(_.linesNetTotal) == Right(Money("2000.00")))
      assert(withPr.map(_.promoDiscountNet) == Right(Money("200.00")))
      assert(withPr.map(_.netTotal) == Right(Money("1800.00")))
      assert(withPr.map(_.taxTotal) == Right(Money("378.00")))
      assert(withPr.map(_.grossTotal) == Right(Money("2178.00")))
      assert(withPr.map(_.totalWeightGrams) == Right(Some(BigDecimal(1000))))
    }

    "an artwork backs at most one cart line" in {
      val art                 = ArtworkId.unsafe("art-1")
      val owner               = Shopper.Guest(GuestId.unsafe("guest-art"))
      def withArt(id: String) =
        val l = sampleLine(id, Currency.CZK, Money(100))
        CartLine(
          l.lineId,
          l.product,
          l.runQuantity,
          l.versionCount,
          l.speed,
          l.price,
          artworkIds = Map(ComponentKey.Main -> art)
        )
      CallContext.asSystem("test") {
        for
          carts  <- services.map(_.carts)
          first  <- carts.addLine(owner, withArt("a1"))
          second <- carts.addLine(owner, withArt("a2")).either
        yield {
          assert(first.lines.size == 1)
          assert(second == Left(OrderError.ArtworkAlreadyInCart(art)))
        }
      }
    }

    "replaceLine swaps a line's product in place and keeps the cart's invariants" in {
      val owner = Shopper.Guest(GuestId.unsafe("guest-edit"))
      def cartLine(id: String, currency: Currency = Currency.CZK, net: Money = Money(100), art: Option[String] = None) =
        val l = sampleLine(id, currency, net)
        CartLine(
          l.lineId,
          l.product,
          l.runQuantity,
          l.versionCount,
          l.speed,
          l.price,
          artworkIds = art.map(a => ComponentKey.Main -> ArtworkId.unsafe(a)).toMap
        )
      CallContext.asSystem("test") {
        for
          carts    <- services.map(_.carts)
          _        <- carts.addLine(owner, cartLine("e1"))
          _        <- carts.addLine(owner, cartLine("e2", art = Some("art-e2")))
          _        <- carts.addLine(owner, cartLine("e3"))
          _        <- carts.updateLineCopies(owner, OrderLineId.unsafe("e1"), Quantity.unsafe(3))
          replaced <- carts.replaceLine(owner, cartLine("e1", net = Money(250)).copy(copies = Quantity.unsafe(3)))
          missing  <- carts.replaceLine(owner, cartLine("nope")).either
          clash    <- carts.replaceLine(owner, cartLine("e1", art = Some("art-e2"))).either
          currency <- carts.replaceLine(owner, cartLine("e1", currency = Currency.EUR)).either
        yield {
          assert(replaced.lines.map(_.lineId.value) == List("e1", "e2", "e3"))
          assert(replaced.lines.head.price.netAmount == Money(250))
          assert(replaced.lines.head.copies == Quantity.unsafe(3))
          assert(missing == Left(OrderError.CartLineNotFound(OrderLineId.unsafe("nope"))))
          assert(clash == Left(OrderError.ArtworkAlreadyInCart(ArtworkId.unsafe("art-e2"))))
          assert(currency == Left(OrderError.CurrencyMismatch(Currency.CZK, Currency.EUR)))
        }
      }
    }

    "transferCart moves a guest cart to the customer, or merges it into theirs and reports lines in another currency" in {
      def cartLine(id: String, currency: Currency) =
        val l = sampleLine(id, currency, Money(100))
        CartLine(l.lineId, l.product, l.runQuantity, l.versionCount, l.speed, l.price)
      val guestA   = Shopper.Guest(GuestId.unsafe("guest-a"))
      val guestB   = Shopper.Guest(GuestId.unsafe("guest-b"))
      val customer = Shopper.Customer(CustomerId.unsafe("cust-1"))
      CallContext.asSystem("test") {
        for
          carts    <- services.map(_.carts)
          none     <- carts.getCart(guestA)
          _        <- carts.addLine(guestA, cartLine("g1", Currency.CZK))
          _        <- carts.transferCart(guestA, customer)
          moved    <- carts.getCart(customer)
          goneA    <- carts.getCart(guestA)
          _        <- carts.addLine(guestB, cartLine("g2", Currency.CZK))
          _        <- carts.addLine(guestB, cartLine("g3", Currency.CZK))
          noDrops  <- carts.transferCart(guestB, customer)
          merged   <- carts.getCart(customer)
          _        <- carts.addLine(guestA, cartLine("e1", Currency.EUR))
          dropped  <- carts.transferCart(guestA, customer)
          afterEur <- carts.getCart(customer)
          noSource <- carts.transferCart(guestA, customer)
        yield {
          assert(none.isEmpty)
          assert(moved.exists(c => c.owner == customer && c.lines.map(_.lineId.value) == List("g1")))
          assert(goneA.isEmpty)
          assert(noDrops.isEmpty)
          assert(merged.map(_.lines.map(_.lineId.value)) == Some(List("g1", "g2", "g3")))
          assert(dropped.map(_.lineId.value) == List("e1"))
          assert(afterEur == merged)
          assert(noSource.isEmpty)
        }
      }
    }

    "Order.place rejects unapproved InvoiceOnAccount, computes shipping VAT, and auto-confirms approved InvoiceOnAccount" in {
      val line    = sampleLine("l1", Currency.CZK, Money(1000))
      val courier = DeliverySelection.Courier(
        serviceId = NonEmptyString.unsafe("ppl-standard"),
        shippingAddress = address,
        shippingFeeNet = Money(100),
        shippingTaxRate = TaxRate.czStandard
      )
      val unapprovedCmd = PlaceOrderCmd(
        orderId = OrderId.unsafe("ord-unapp"),
        orderNumber = OrderNumber.unsafe("ORD-2026-0001"),
        customer = customerSnap,
        billingAddress = address,
        delivery = courier,
        paymentMethod = PaymentMethod.InvoiceOnAccount,
        invoiceApproved = false,
        lines = NonEmptyChunk.single(line)
      )
      val approvedCmd = unapprovedCmd.copy(orderId = OrderId.unsafe("ord-app"), invoiceApproved = true)

      val key      = OrderAccessKey.unsafe("test-access-key-0001")
      val rejected = Order.place(unapprovedCmd, now, key)
      val accepted = Order.place(approvedCmd, now, key)

      // Lines net=1000 (tax 210), Shipping net=100 (tax 21) -> total tax=231, grand gross=1331
      assert(rejected == Left(OrderError.InvoiceNotAllowed(customerSnap.email)))
      assert(accepted.map(_.status) == Right(OrderStatus.Confirmed))
      assert(accepted.map(_.payment.status) == Right(PaymentStatus.Authorized))
      assert(accepted.map(_.totals.taxTotal) == Right(Money("231.00")))
      assert(accepted.map(_.totals.grandTotalGross) == Right(Money("1331.00")))
    }

    "OrderServiceLive enforces strict state machine transitions, emits events, and lists orders by customer" in {
      val line    = sampleLine("l1", Currency.CZK, Money(2000))
      val cardCmd = PlaceOrderCmd(
        orderId = OrderId.unsafe("ord-card"),
        orderNumber = OrderNumber.unsafe("ORD-2026-0002"),
        customer = customerSnap,
        billingAddress = address,
        delivery = DeliverySelection.ShopPickup(NonEmptyString.unsafe("prague-hq")),
        paymentMethod = PaymentMethod.Card,
        invoiceApproved = false,
        lines = NonEmptyChunk.single(line)
      )

      CallContext.asSystem("test") {
        for
          env <- services
          svc = env.orders
          queue      <- env.bus.subscribe
          placed     <- svc.placeOrder(cardCmd)
          history    <- svc.listOrdersByCustomer(customerSnap.customerId.get)
          illegal1   <- svc.markInProduction(placed.id).either // cannot start production before payment!
          confirmed  <- svc.confirmPayment(placed.id, Some("STRIPE-999"))
          inProd     <- svc.markInProduction(placed.id)
          cantCancel <- svc
            .cancel(placed.id, NonEmptyString.unsafe("Changed mind"))
            .either // cannot cancel once InProduction!
          ready   <- svc.markReadyForDispatch(placed.id)
          shipped <- svc.markDispatched(placed.id)
          done    <- svc.complete(placed.id)
          events  <- queue.drain
          ev1 = events(0)
        yield {
          assert(placed.status == OrderStatus.AwaitingPayment)
          assert(history.map(_.id) == List(placed.id))
          assert(illegal1.isLeft)
          assert(confirmed.status == OrderStatus.Confirmed)
          assert(inProd.status == OrderStatus.InProduction)
          assert(cantCancel.isLeft)
          assert(ready.status == OrderStatus.ReadyForDispatch)
          assert(shipped.status == OrderStatus.Dispatched)
          assert(done.status == OrderStatus.Completed)
          assert(ev1.isInstanceOf[OrderPlaced])
          // Payment confirmation: payment change, status change, then the production hand-off.
          assert(
            events.collect { case e: OrderPaymentStatusChanged => (e.from, e.to) } ==
              Chunk((PaymentStatus.Pending, PaymentStatus.Confirmed))
          )
          assert(events.collect { case e: OrderConfirmed => e.orderId } == Chunk(placed.id))
          // Every transition is announced once, `System` ones included; refused ones are not.
          val sysActor = Actor.System("test")
          assert(
            events.collect { case e: OrderStatusChanged => (e.from, e.to, e.actor) } == Chunk(
              (OrderStatus.AwaitingPayment, OrderStatus.Confirmed, sysActor),
              (OrderStatus.Confirmed, OrderStatus.InProduction, sysActor),
              (OrderStatus.InProduction, OrderStatus.ReadyForDispatch, sysActor),
              (OrderStatus.ReadyForDispatch, OrderStatus.Dispatched, sysActor),
              (OrderStatus.Dispatched, OrderStatus.Completed, sysActor)
            )
          )
        }
      }
    }

    "guest orders get a link key that opens them; customers' orders get none" in {
      val line     = sampleLine("l1", Currency.CZK, Money(500))
      val guestCmd = PlaceOrderCmd(
        orderId = OrderId.unsafe("ord-guest"),
        orderNumber = OrderNumber.unsafe("ORD-2026-0010"),
        customer = customerSnap.copy(customerId = None, segment = CustomerSegment.Individual, companyName = None),
        billingAddress = address,
        delivery = DeliverySelection.ShopPickup(NonEmptyString.unsafe("prague-hq")),
        paymentMethod = PaymentMethod.BankTransferQR,
        invoiceApproved = false,
        lines = NonEmptyChunk.single(line)
      )
      val customerCmd =
        guestCmd
          .copy(orderId = OrderId.unsafe("ord-cust"), orderNumber = OrderNumber.unsafe("ORD-2026-0011"))
          .copy(customer = customerSnap)
      CallContext.asSystem("test") {
        for
          env      <- services
          guest    <- env.orders.placeOrder(guestCmd)
          customer <- env.orders.placeOrder(customerCmd)
          key = guest.accessKey.get
          opened  <- env.orders.getOrderByAccessKey(key)
          unknown <- env.orders.getOrderByAccessKey(OrderAccessKey.unsafe("no-such-order-link-key")).either
          other   <- env.orders.placeOrder(guestCmd.copy(orderId = OrderId.unsafe("ord-guest-2")))
        yield
          assert(opened.id == guest.id)
          assert(customer.accessKey.isEmpty)
          assert(unknown == Left(OrderError.OrderLinkNotFound))
          // Keys are random and URL-safe: every guest order has its own.
          assert(other.accessKey.exists(_ != key))
          assert(OrderAccessKey(key.value).isSuccess)
          assert(OrderAccessKey("too-short").isFailure && OrderAccessKey("has spaces in it okay?").isFailure)
      }
    }

    "linkGuestOrderToCustomer attaches a guest order to a customer account and revokes its access key" in {
      val line     = sampleLine("l-link", Currency.CZK, Money(500))
      val guestCmd = PlaceOrderCmd(
        orderId = OrderId.unsafe("ord-guest-link"),
        orderNumber = OrderNumber.unsafe("ORD-2026-0012"),
        customer = customerSnap.copy(customerId = None, segment = CustomerSegment.Individual, companyName = None),
        billingAddress = address,
        delivery = DeliverySelection.ShopPickup(NonEmptyString.unsafe("prague-hq")),
        paymentMethod = PaymentMethod.BankTransferQR,
        invoiceApproved = false,
        lines = NonEmptyChunk.single(line)
      )
      val targetCustomerId = CustomerId.unsafe("cust-target-1")
      val actor            = Actor.Customer(targetCustomerId, NonEmptyString.unsafe("Target Customer"))
      CallContext.run(CallContext(actor)) {
        for
          env   <- services
          guest <- env.orders.placeOrder(guestCmd)
          key = guest.accessKey.get
          linked  <- env.orders.linkGuestOrderToCustomer(key, targetCustomerId)
          byCust  <- env.orders.listOrdersByCustomer(targetCustomerId)
          revoked <- env.orders.getOrderByAccessKey(key).either
          again   <- env.orders.linkGuestOrderToCustomer(key, targetCustomerId).either
        yield
          assert(linked.id == guest.id)
          assert(linked.customer.customerId.contains(targetCustomerId))
          // Frozen checkout contact details are preserved.
          assert(linked.customer.email == guest.customer.email && linked.customer.fullName == guest.customer.fullName)
          assert(linked.accessKey.isEmpty)
          assert(linked.statusHistory.lastOption.exists(e => e.actor == actor && e.note.exists(_.contains("linked"))))
          assert(byCust.map(_.id) == List(guest.id))
          assert(revoked == Left(OrderError.OrderLinkNotFound))
          assert(again == Left(OrderError.OrderLinkNotFound))
      }
    }

    "CheckoutOptionsService computes courier fees, honors FREESHIP / threshold / weight caps, and builds SPD QR payload" in {
      CallContext.asSystem("test") {
        for
          optsSvc   <- services.map(_.options)
          stdQuotes <- optsSvc.availableDeliveryOptions(
            Currency.CZK,
            Money("1000"),
            Some(BigDecimal(500)),
            freeDeliveryPromo = false
          )
          freeByPromo <- optsSvc.availableDeliveryOptions(
            Currency.CZK,
            Money("1000"),
            Some(BigDecimal(500)),
            freeDeliveryPromo = true
          )
          freeByThresh <- optsSvc.availableDeliveryOptions(
            Currency.CZK,
            Money("6000"),
            Some(BigDecimal(500)),
            freeDeliveryPromo = false
          )
          overweight <- optsSvc
            .resolveDelivery(
              DeliveryOptionChoice.Courier(DeliveryOptionId.unsafe("courier-standard"), address),
              Currency.CZK,
              Money("1000"),
              Some(BigDecimal(25000)),
              freeDeliveryPromo = false
            )
            .either
          guestPay <- optsSvc.availablePaymentOptions(invoiceApproved = false)
          corpPay  <- optsSvc.availablePaymentOptions(invoiceApproved = true)
          qrInstr  <- optsSvc.generatePaymentInstructions(
            OrderNumber.unsafe("ORD-2026-0042"),
            PaymentMethod.BankTransferQR,
            Money("1331.00"),
            Currency.CZK
          )
        yield {
          assert(
            stdQuotes.find(_.id == DeliveryOptionId.unsafe("courier-standard")).map(_.feeNet) == Some(Money("100.00"))
          )
          assert(
            freeByPromo
              .find(_.id == DeliveryOptionId.unsafe("courier-standard"))
              .exists(q => q.feeNet == Money.zero && q.freeShippingApplied)
          )
          assert(
            freeByThresh
              .find(_.id == DeliveryOptionId.unsafe("courier-standard"))
              .exists(q => q.feeNet == Money.zero && q.freeShippingApplied)
          )
          assert(overweight.isLeft)
          assert(!guestPay.find(_.method == PaymentMethod.InvoiceOnAccount).get.available)
          assert(corpPay.find(_.method == PaymentMethod.InvoiceOnAccount).get.available)
          assert(qrInstr match
            case PaymentInstructions.BankTransferQR(_, _, _, vs, amt, cur, payload) =>
              vs.value == "20260042" && amt == Money("1331.00") && cur == Currency.CZK && payload.startsWith(
                "SPD*1.0*ACC:"
              )
            case _ => false)
        }
      }
    }

    "Staff Order Intake supports accept, hold/resume restoring prior stage, payment confirmation, manual stage progression, notes, and filters" in {
      val line       = sampleLine("l-intake", Currency.CZK, Money(1500))
      val staffId    = EmployeeId.unsafe("emp-intake-1")
      val staffActor = Actor.Employee(staffId, NonEmptyString.unsafe("Operations Lead"))
      val cmd        = PlaceOrderCmd(
        orderId = OrderId.unsafe("ord-intake-1"),
        orderNumber = OrderNumber.unsafe("ORD-2026-0101"),
        customer = customerSnap,
        billingAddress = address,
        delivery = DeliverySelection.ShopPickup(NonEmptyString.unsafe("prague-hq")),
        paymentMethod = PaymentMethod.BankTransferQR,
        invoiceApproved = false,
        lines = NonEmptyChunk.single(line)
      )

      CallContext.run(CallContext(staffActor)) {
        for
          svc       <- services.map(_.orders)
          placed    <- svc.placeOrder(cmd)
          accepted  <- svc.acceptOrder(placed.id, Some("Checked artwork and stock"))
          paid      <- svc.confirmPaymentByStaff(placed.id, Some("WIRE-771"))
          onHold    <- svc.putOnHold(placed.id, NonEmptyString.unsafe("Waiting for bleed fix"))
          resumed   <- svc.resumeFromHold(placed.id, Some("Corrected PDF received"))
          noted     <- svc.addInternalNote(placed.id, NonEmptyString.unsafe("Customer picks up after 16:00"))
          inProd    <- svc.advanceStage(placed.id, OrderStatus.InProduction, Some("Press #2"))
          ready     <- svc.advanceStage(placed.id, OrderStatus.ReadyForDispatch, None)
          completed <- svc.advanceStage(placed.id, OrderStatus.Completed, Some("Handed over at reception"))
          byStatus  <- svc.listOrders(OrderFilter(statuses = Set(OrderStatusKind.Completed)))
          byQuery   <- svc.listOrders(OrderFilter(query = Some("0101")))
          byPaid    <- svc.listOrders(OrderFilter(paymentStatus = Some(PaymentStatus.Confirmed)))
          badResume <- svc.resumeFromHold(placed.id, None).either
        yield {
          assert(placed.status == OrderStatus.AwaitingPayment)
          assert(accepted.status == OrderStatus.Accepted)
          assert(paid.status == OrderStatus.Accepted)
          assert(paid.payment.status == PaymentStatus.Confirmed)
          assert(onHold.status == OrderStatus.OnHold(NonEmptyString.unsafe("Waiting for bleed fix")))
          assert(resumed.status == OrderStatus.Accepted)
          assert(noted.internalNotes.size == 1)
          assert(inProd.status == OrderStatus.InProduction)
          assert(ready.status == OrderStatus.ReadyForDispatch)
          assert(completed.status == OrderStatus.Completed)
          assert(completed.statusHistory.size == 8)
          assert(byStatus.map(_.id) == List(placed.id))
          assert(byQuery.map(_.id) == List(placed.id))
          assert(byPaid.map(_.id) == List(placed.id))
          assert(badResume == Left(OrderError.OrderNotOnHold(placed.id, OrderStatus.Completed)))
        }
      }
    }
  }
