package mpbuilder.ordering.demo

import mpbuilder.ordering.*
import mpbuilder.ordering.core.Order
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** The 4 demo orders seeded into every demo runtime (their artworks: `artwork.demo.SampleArtworks`). */
object SampleSeedOrders:
  import java.time.Instant

  private val baseInstant = Instant.parse("2026-06-15T08:30:00Z")

  /** The seeded guest order's link secret, fixed so the demo can open it (`#/order/<key>`). */
  val guestAccessKey: OrderAccessKey = OrderAccessKey.unsafe("demo-guest-order-0901")

  /** Unused: customers' orders get no link. */
  private val customerAccessKey: OrderAccessKey = OrderAccessKey.unsafe("unused-customer-order-key")
  private val adminId                           = EmployeeId.unsafe("emp-1")
  private val adminName                         = Some(NonEmptyString.unsafe("Admin Operator"))
  private val managerId                         = EmployeeId.unsafe("emp-3")
  private val managerName                       = Some(NonEmptyString.unsafe("Operations Manager"))

  private def mkLine(
      lineId: String,
      catId: String,
      catEn: String,
      catCs: String,
      matId: String,
      matEn: String,
      matCs: String,
      pmId: String,
      ink: InkSnapshot,
      wMm: Int,
      hMm: Int,
      qty: Int,
      sheets: Int,
      net: BigDecimal,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      artworkId: Option[String] = None,
      productionNote: Option[String] = None,
      finishes: List[FinishSnapshot] = Nil
  ): OrderLine =
    val netMoney = Money(net)
    val taxAmt   = (netMoney * (TaxRate.czStandard.value / BigDecimal(100))).rounded
    val gross    = netMoney + taxAmt
    OrderLine(
      lineId = OrderLineId.unsafe(lineId),
      product = ProductSnapshot(
        categoryId = CategoryId.unsafe(catId),
        categoryName = LocalizedString(catEn, catCs),
        catalogVersion = Version.unsafe("1.0"),
        components = NonEmptyChunk.single(
          ComponentSnapshot(
            key = ComponentKey.Main,
            materialId = MaterialId.unsafe(matId),
            materialName = LocalizedString(matEn, matCs),
            printingMethodId = Some(PrintingMethodId.unsafe(pmId)),
            ink = Some(ink),
            finishes = finishes,
            flatSize = Dimension2D(PositiveMm.unsafe(wMm), PositiveMm.unsafe(hMm)),
            finishedSize = Dimension2D(PositiveMm.unsafe(wMm), PositiveMm.unsafe(hMm)),
            sheetsUsed = sheets
          )
        ),
        specs = ProductSpecSnapshot(
          dimensions =
            ProductSpecSnapshot.Dimensions.Flat2D(Dimension2D(PositiveMm.unsafe(wMm), PositiveMm.unsafe(hMm))),
          orientation = Some(
            if wMm > hMm then ProductSpecSnapshot.Orientation.Landscape else ProductSpecSnapshot.Orientation.Portrait
          ),
          bleed = NonNegativeMm.unsafe(3),
          binding = None,
          deliveryFormat = ProductSpecSnapshot.DeliveryFormat.CutSingles
        )
      ),
      runQuantity = Quantity.unsafe(qty),
      versionCount = VersionCount.single,
      speed = speed,
      price = LinePriceSnapshot(
        quoteId = QuoteId.unsafe(s"q-$lineId"),
        pricelistId = PricelistId.unsafe("pl-czk-sheet-2026"),
        pricelistVersion = Version.unsafe("1.0"),
        currency = Currency.CZK,
        netAmount = netMoney,
        taxRate = TaxRate.czStandard,
        taxAmount = taxAmt,
        grossAmount = gross
      ),
      artworkIds = artworkId.map(aid => ComponentKey.Main -> ArtworkId.unsafe(aid)).toMap,
      productionNote = productionNote
    )

  /** 4 realistic demo orders across the intake workflow:
    *   - ORD-2026-0901: AwaitingPayment (Bank transfer, walk-in customer, Standard)
    *   - ORD-2026-0902: Confirmed (NetInvoice, Print Shop Pro s.r.o. — Express Rush, ChangesRequested artwork)
    *   - ORD-2026-0903: Accepted (NetInvoice, MegaCorp a.s. — Standard, Approved artwork)
    *   - ORD-2026-0904: InProduction (Paid, Graphic Design Co. — Economy, Approved artwork)
    */
  val initialOrders: List[Order] =
    val ord1Line = mkLine(
      "seed-line-1",
      "cat-business-cards",
      "Business Cards",
      "Vizitky",
      "mat-coated-350",
      "Coated Silk 350g",
      "Křída matná 350g",
      "pm-digital",
      InkSnapshot.cmyk4_4,
      90,
      50,
      500,
      26,
      BigDecimal("690.00"),
      artworkId = Some("art-seed-0901"),
      finishes = List(
        FinishSnapshot(
          finishId = FinishId.unsafe("fin-matte-lamination"),
          name = LocalizedString("Matte Lamination", "Matná laminace"),
          finishType = "Lamination",
          side = Some(FinishSnapshot.Side.Both),
          params = None
        ),
        FinishSnapshot(
          finishId = FinishId.unsafe("fin-round-corners"),
          name = LocalizedString("Rounded Corners", "Zaoblené rohy"),
          finishType = "RoundCorners",
          side = None,
          params = Some(FinishSnapshot.Params.RoundCorners(cornerCount = 4, radiusMm = 3))
        )
      )
    )
    val ord1 = Order
      .place(
        PlaceOrderCmd(
          orderId = OrderId.unsafe("ord-seed-0901"),
          orderNumber = OrderNumber.unsafe("ORD-2026-0901"),
          customer = OrderCustomerSnapshot(
            customerId = None,
            segment = CustomerSegment.Individual,
            fullName = NonEmptyString.unsafe("Lukáš Dvořák"),
            email = EmailAddress.unsafe("lukas.dvorak@email.cz"),
            phone = Some(NonEmptyString.unsafe("+420 603 221 900"))
          ),
          billingAddress = Address(
            NonEmptyString.unsafe("Korunní 45"),
            NonEmptyString.unsafe("Praha"),
            NonEmptyString.unsafe("12000"),
            NonEmptyString.unsafe("CZ")
          ),
          delivery = DeliverySelection.ShopPickup(NonEmptyString.unsafe(SampleDeliveryCatalog.shopPragueId.value)),
          paymentMethod = PaymentMethod.BankTransferQR,
          invoiceApproved = false,
          lines = NonEmptyChunk.single(ord1Line),
          customerNote = Some("Please double-check bleed on the logo edge.")
        ),
        baseInstant,
        guestAccessKey
      )
      .toOption
      .get

    val ord2Line = mkLine(
      "seed-line-2",
      "cat-flyers",
      "Flyers",
      "Letáky",
      "mat-coated-170",
      "Coated Silk 170g",
      "Křída matná 170g",
      "pm-digital",
      InkSnapshot.cmyk4_4,
      148,
      210,
      1000,
      260,
      BigDecimal("2450.00"),
      speed = ManufacturingSpeed.Express,
      artworkId = Some("art-seed-0902"),
      productionNote = Some("Logo side is the front. Please match the blue to Pantone 286 C as closely as possible.")
    )
    val ord2 = Order
      .place(
        PlaceOrderCmd(
          orderId = OrderId.unsafe("ord-seed-0902"),
          orderNumber = OrderNumber.unsafe("ORD-2026-0902"),
          customer = OrderCustomerSnapshot(
            customerId = Some(CustomerId.unsafe("cust-print-shop-pro")),
            segment = CustomerSegment.Agency,
            fullName = NonEmptyString.unsafe("Jan Novák"),
            email = EmailAddress.unsafe("jan@printshoppro.cz"),
            phone = Some(NonEmptyString.unsafe("+420 123 456 789")),
            companyName = Some(NonEmptyString.unsafe("Print Shop Pro s.r.o.")),
            companyRegNo = Some(NonEmptyString.unsafe("12345601")),
            vatId = Some(NonEmptyString.unsafe("CZ12345601"))
          ),
          billingAddress = Address(
            NonEmptyString.unsafe("Vinohradská 10"),
            NonEmptyString.unsafe("Praha"),
            NonEmptyString.unsafe("12000"),
            NonEmptyString.unsafe("CZ")
          ),
          delivery = DeliverySelection.Courier(
            serviceId = NonEmptyString.unsafe(SampleDeliveryCatalog.courierExpressId.value),
            shippingAddress = Address(
              NonEmptyString.unsafe("Vinohradská 10"),
              NonEmptyString.unsafe("Praha"),
              NonEmptyString.unsafe("12000"),
              NonEmptyString.unsafe("CZ")
            ),
            shippingFeeNet = Money("249.00"),
            shippingTaxRate = TaxRate.czStandard
          ),
          paymentMethod = PaymentMethod.InvoiceOnAccount,
          invoiceApproved = true,
          lines = NonEmptyChunk.single(ord2Line),
          customerNote = Some("Rush event on Friday morning.")
        ),
        baseInstant.plusSeconds(1800),
        customerAccessKey
      )
      .toOption
      .get

    val ord3Line = mkLine(
      "seed-line-3",
      "cat-posters",
      "Posters",
      "Plakáty",
      "mat-coated-200",
      "Coated Gloss 200g",
      "Křída lesklá 200g",
      "pm-large-format",
      InkSnapshot.cmyk4_0,
      420,
      594,
      50,
      50,
      BigDecimal("3120.00"),
      artworkId = Some("art-seed-0903")
    )
    val ord3 = Order
      .place(
        PlaceOrderCmd(
          orderId = OrderId.unsafe("ord-seed-0903"),
          orderNumber = OrderNumber.unsafe("ORD-2026-0903"),
          customer = OrderCustomerSnapshot(
            customerId = Some(CustomerId.unsafe("cust-mega-corp")),
            segment = CustomerSegment.Agency,
            fullName = NonEmptyString.unsafe("Petr Dvořák"),
            email = EmailAddress.unsafe("petr@megacorp.cz"),
            phone = Some(NonEmptyString.unsafe("+420 111 222 333")),
            companyName = Some(NonEmptyString.unsafe("MegaCorp a.s.")),
            companyRegNo = Some(NonEmptyString.unsafe("11223341")),
            vatId = Some(NonEmptyString.unsafe("CZ11223341"))
          ),
          billingAddress = Address(
            NonEmptyString.unsafe("Wenceslas Square 1"),
            NonEmptyString.unsafe("Praha"),
            NonEmptyString.unsafe("11000"),
            NonEmptyString.unsafe("CZ")
          ),
          delivery = DeliverySelection.ShopPickup(NonEmptyString.unsafe(SampleDeliveryCatalog.shopPragueId.value)),
          paymentMethod = PaymentMethod.InvoiceOnAccount,
          invoiceApproved = true,
          lines = NonEmptyChunk.single(ord3Line)
        ),
        baseInstant.plusSeconds(3600),
        customerAccessKey
      )
      .flatMap(
        _.accept(
          OrderActor.Employee(managerId, managerName),
          Some("Specs verified, artwork clean"),
          baseInstant.plusSeconds(4200)
        )
      )
      .map(
        _.addNote(
          managerId,
          managerName,
          NonEmptyString.unsafe("Pack in rigid cardboard tubes for pickup."),
          baseInstant.plusSeconds(4260)
        )
      )
      .toOption
      .get

    val ord4Line = mkLine(
      "seed-line-4",
      "cat-brochures",
      "Brochures",
      "Brožury",
      "mat-coated-135",
      "Coated Silk 135g",
      "Křída matná 135g",
      "pm-offset",
      InkSnapshot.cmyk4_4,
      210,
      297,
      250,
      140,
      BigDecimal("4850.00"),
      speed = ManufacturingSpeed.Economy,
      artworkId = Some("art-seed-0904")
    )
    val ord4 = Order
      .place(
        PlaceOrderCmd(
          orderId = OrderId.unsafe("ord-seed-0904"),
          orderNumber = OrderNumber.unsafe("ORD-2026-0904"),
          customer = OrderCustomerSnapshot(
            customerId = Some(CustomerId.unsafe("cust-graphic-design-co")),
            segment = CustomerSegment.Agency,
            fullName = NonEmptyString.unsafe("Marie Svobodová"),
            email = EmailAddress.unsafe("marie@graphicdesign.cz"),
            phone = Some(NonEmptyString.unsafe("+420 987 654 321")),
            companyName = Some(NonEmptyString.unsafe("Graphic Design Co.")),
            companyRegNo = Some(NonEmptyString.unsafe("87654326")),
            vatId = Some(NonEmptyString.unsafe("CZ87654326")),
            language = Language.En
          ),
          billingAddress = Address(
            NonEmptyString.unsafe("Národní 5"),
            NonEmptyString.unsafe("Praha"),
            NonEmptyString.unsafe("11000"),
            NonEmptyString.unsafe("CZ")
          ),
          delivery = DeliverySelection.Courier(
            serviceId = NonEmptyString.unsafe(SampleDeliveryCatalog.courierStandardId.value),
            shippingAddress = Address(
              NonEmptyString.unsafe("Národní 5"),
              NonEmptyString.unsafe("Praha"),
              NonEmptyString.unsafe("11000"),
              NonEmptyString.unsafe("CZ")
            ),
            shippingFeeNet = Money.zero,
            shippingTaxRate = TaxRate.czStandard
          ),
          paymentMethod = PaymentMethod.BankTransferQR,
          invoiceApproved = false,
          lines = NonEmptyChunk.single(ord4Line)
        ),
        baseInstant.minusSeconds(7200),
        customerAccessKey
      )
      .flatMap(
        _.confirmPayment(Some("BANK-TX-88412"), baseInstant.minusSeconds(5400), OrderActor.Employee(adminId, adminName))
      )
      .flatMap(
        _.accept(
          OrderActor.Employee(adminId, adminName),
          Some("Payment matched, accepted for print"),
          baseInstant.minusSeconds(5000)
        )
      )
      .flatMap(
        _.transitionTo(
          OrderStatus.InProduction,
          OrderActor.Employee(managerId, managerName),
          Some("Started on Heidelberg press"),
          baseInstant.minusSeconds(3600)
        )
      )
      .toOption
      .get

    List(ord1, ord2, ord3, ord4)
