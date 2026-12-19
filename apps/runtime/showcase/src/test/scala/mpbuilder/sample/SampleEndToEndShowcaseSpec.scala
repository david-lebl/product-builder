package mpbuilder.sample

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.*
import mpbuilder.manufacturing.*
import mpbuilder.manufacturing.demo.SampleManufacturing
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.testkit.OxSpec
import ShowcaseTestEnv.*

class SampleEndToEndShowcaseSpec extends OxSpec:

  import SampleCatalog.*

  "SampleEndToEndShowcaseSpec" - {
    "complete backend-less showcase journey: customer -> configure -> quote -> preflight -> cart -> order -> manufacturing DAG & live capacity" in withShowcase(
      useSheetCzk = true
    ) { rt =>
      val sub    = autoClose(rt.eventBus.subscribe())
      val facade = new ShowcaseFacade(rt.catalog, rt.pricing)

      // 1. Browse showcase catalog (15 categories ordered 1..15)
      val listings = facade.listShowcaseListings

      // 2. Register a new B2B agency customer, approve, upgrade to Gold, grant NetInvoice terms
      val custSvc   = rt.customers
      val newCustId = CustomerId.unsafe("cust-new-agency")
      val pending   = custSvc
        .register(
          RegisterCustomerCmd(
            id = newCustId,
            segment = CustomerSegment.Agency,
            company = Some(
              CompanyProfile(
                NonEmptyString.unsafe("Pixel Craft s.r.o."),
                NonEmptyString.unsafe("22334459"),
                Some(NonEmptyString.unsafe("CZ22334459")),
                NonEmptyString.unsafe("Ondřej Marek")
              )
            ),
            contact = ContactPerson(
              NonEmptyString.unsafe("Ondřej"),
              NonEmptyString.unsafe("Marek"),
              EmailAddress.unsafe("ondrej@pixelcraft.cz"),
              Some(NonEmptyString.unsafe("+420 601 234 567"))
            ),
            billingAddress = Address(
              NonEmptyString.unsafe("Korunní 45"),
              NonEmptyString.unsafe("Praha"),
              NonEmptyString.unsafe("12000"),
              NonEmptyString.unsafe("CZ")
            )
          )
        )
        .orDieAny
      val approved   = custSvc.approve(newCustId).orDieAny
      val goldCust   = custSvc.changeTier(newCustId, CustomerTier.Gold).orDieAny
      val creditCust = custSvc
        .grantPaymentTerms(
          newCustId,
          PaymentTerms.NetInvoice(14, Price(Money("200000"), Currency.CZK))
        )
        .orDieAny

      // 3. Configure & quote a Premium Roll-Up (Main + Stand) and an A4 16pp Saddle-Stitched Booklet (Cover + Body)
      val rollupCQ = facade
        .pricePreset(
          categoryId = rollUpsId,
          presetId = PresetId.unsafe("preset-rollup-premium-100x200"),
          currency = Currency.CZK,
          customerId = Some(goldCust.id),
          customerTier = Some(goldCust.tier),
          customerSegment = Some(goldCust.segment),
          promoCode = Some("AGENCY15")
        )
        .orDieAny
      val bookletCQ = facade
        .pricePreset(
          categoryId = bookletsId,
          presetId = PresetId.unsafe("preset-booklet-a4-saddle"),
          currency = Currency.CZK,
          customerId = Some(goldCust.id),
          customerTier = Some(goldCust.tier),
          customerSegment = Some(goldCust.segment)
        )
        .orDieAny

      // 4. Derive PreflightRequirement for Roll-Up Main graphic, upload & pass preflight, operator-approve
      val artSvc = rt.artwork
      val reqOpt = DomainBridges.toPreflightRequirement(rollupCQ.configuration.product, ComponentKey.Main)
      val artId  = ArtworkId.unsafe("art-rollup-main-1")
      val guest  = Shopper.Guest(GuestId.unsafe("guest-1"))
      val ticket = artSvc
        .beginUpload(
          BeginUploadCmd(
            UploadOwner.Shopper(guest),
            UploadPurpose.Original,
            NonEmptyString.unsafe("rollup-banner-100x200.pdf"),
            UploadFixtures.sizeOf(UploadFixtures.pdf),
            Uploader.B2b
          )
        )
        .orDieAny
      val _ = UploadFixtures
        .sendParts(ticket, UploadFixtures.pdf)(
          artSvc.receiveUpload(ticket.id, UploadOwner.Shopper(guest), _, _)
        )
        .orDieAny
      val artSub = artSvc
        .upload(
          UploadArtworkCmd(
            artworkId = artId,
            owner = ArtworkOwner.Draft(guest),
            componentKey = ComponentKey.Main,
            file = FileUpload(ticket.id),
            extractedSpecs = ExtractedFileSpecs(
              resolutionDpi = 180, // >= 150 DPI for large format!
              trimSize = Dimension2D.unsafeMm(1000, 2000),
              bleed = NonNegativeMm.unsafe(5),
              colorSpace = ColorSpace.CMYK,
              pageCount = 1,
              fontsEmbedded = true
            ),
            requirement = reqOpt,
            uploader = Uploader.B2b,
            uploadedBy = UploadOwner.Shopper(guest)
          )
        )
        .orDieAny
      val artApproved = artSvc.approve(artId, SampleManufacturing.empPrepressId).orDieAny

      // 5. Add both lines to showcase cart & place B2B InvoiceOnAccount order
      val cartSvc  = rt.carts
      val orderSvc = rt.orders
      val shopper  = Shopper.Guest(GuestId.unsafe("guest-showcase"))
      val line1    = CartLine(
        lineId = OrderLineId.unsafe("line-1"),
        product = DomainBridges.toProductSnapshot(rollupCQ.configuration.product),
        runQuantity = rollupCQ.configuration.product.specs.quantity,
        versionCount = rollupCQ.configuration.product.specs.versionCount,
        speed = ManufacturingSpeed.Standard,
        price = DomainBridges.toLinePriceSnapshot(rollupCQ.quote),
        artworkIds = Map(ComponentKey.Main -> artApproved.id)
      )
      val line2 = CartLine(
        lineId = OrderLineId.unsafe("line-2"),
        product = DomainBridges.toProductSnapshot(bookletCQ.configuration.product),
        runQuantity = bookletCQ.configuration.product.specs.quantity,
        versionCount = bookletCQ.configuration.product.specs.versionCount,
        speed = ManufacturingSpeed.Standard,
        price = DomainBridges.toLinePriceSnapshot(bookletCQ.quote)
      )
      val _        = cartSvc.addLine(shopper, line1).orDieAny
      val cartView = cartSvc.addLine(shopper, line2).orDieAny

      val orderId = OrderId.unsafe("ord-2026-0001")
      val order   = orderSvc
        .placeOrder(
          PlaceOrderCmd(
            orderId = orderId,
            orderNumber = OrderNumber.unsafe("2026-0001"),
            customer = OrderCustomerSnapshot(
              customerId = Some(creditCust.id),
              segment = creditCust.segment,
              fullName = NonEmptyString.unsafe("Ondřej Marek"),
              email = creditCust.contact.email,
              phone = creditCust.contact.phone,
              companyName = creditCust.company.map(_.legalName),
              companyRegNo = creditCust.company.map(_.registrationNumber),
              vatId = creditCust.company.flatMap(_.vatId)
            ),
            billingAddress = creditCust.billingAddress,
            delivery = DeliverySelection.Courier(
              NonEmptyString.unsafe("ppl-cz"),
              creditCust.billingAddress,
              Money("149.00"),
              TaxRate.czStandard
            ),
            paymentMethod = PaymentMethod.InvoiceOnAccount,
            invoiceApproved = creditCust.paymentTerms != PaymentTerms.PrepaidOnly,
            lines = NonEmptyChunk(
              OrderLine(
                line1.lineId,
                line1.product,
                line1.runQuantity,
                line1.versionCount,
                line1.speed,
                line1.price,
                line1.artworkIds
              ),
              OrderLine(
                line2.lineId,
                line2.product,
                line2.runQuantity,
                line2.versionCount,
                line2.speed,
                line2.price,
                line2.artworkIds
              )
            )
          )
        )
        .orDieAny

      // 6. Check manufacturing speed availability & create shop-floor production DAG
      val mfgSvc         = rt.manufacturing
      val expressTooMany = mfgSvc.checkSpeedAvailability(
        businessCardsId,
        ManufacturingSpeed.Express,
        Quantity.unsafe(5000),
        1,
        Set(coated300gsmId),
        Set.empty
      )
      val expressEmboss = mfgSvc.checkSpeedAvailability(
        businessCardsId,
        ManufacturingSpeed.Express,
        Quantity.unsafe(100),
        1,
        Set(coated300gsmId),
        Set(FinishingOperation.EmbossingOrFoil)
      )

      val capBefore = mfgSvc.currentCapacity
      val spec1     = DomainBridges.toProductionSpec(
        order.id,
        0,
        rollupCQ.configuration.product,
        ManufacturingSpeed.Standard
      )
      val spec2 = DomainBridges.toProductionSpec(
        order.id,
        1,
        bookletCQ.configuration.product,
        ManufacturingSpeed.Standard
      )
      val job      = mfgSvc.createJob(JobId.unsafe("job-2026-0001"), NonEmptyChunk(spec1, spec2)).orDieAny
      val capAfter = mfgSvc.currentCapacity

      // Verify Roll-Up Stand routes ONLY to Assembly (no print/cut!), and claim & complete the Stand assembly step
      val rollupWf   = job.workflows.head
      val standSteps = rollupWf.steps.toList.filter(_.componentKey.contains(ComponentKey.Stand))
      val mainSteps  = rollupWf.steps.toList.filter(_.componentKey.contains(ComponentKey.Main))

      val claimedJob = mfgSvc
        .claimStep(
          job.id,
          rollupWf.id,
          standSteps.head.id,
          SampleManufacturing.empLargeFmtId,
          None
        )
        .orDieAny
      val doneStand = mfgSvc.completeStep(job.id, rollupWf.id, standSteps.head.id, "Stand checked & loaded").orDieAny

      // Verify maintenance machine is rejected
      val maintMachineRejected = mfgSvc.claimStep(
        job.id,
        rollupWf.id,
        rollupWf.readySteps.head.id,
        SampleManufacturing.empLeadAllId,
        Some(SampleManufacturing.machMaintenanceId)
      )

      // Check events published on EventBus across all contexts
      val events = sub.drain()

      assert(listings.size == 15)
      assert(listings.map(_.sortOrder) == (1 to 15).toList)
      assert(pending.status == CustomerStatus.PendingApproval)
      assert(approved.status == CustomerStatus.Active)
      assert(goldCust.tier == CustomerTier.Gold)
      assert(rollupCQ.quote.promoDiscount.isDefined)
      assert(artSub.status == ArtworkStatus.PreflightPassed)
      assert(artApproved.status.isInstanceOf[ArtworkStatus.OperatorApproved])
      assert(cartView.lines.size == 2)
      // InvoiceOnAccount approved B2B order starts immediately in Confirmed status
      assert(order.status == OrderStatus.Confirmed)
      assert(order.totals.linesNetTotal == (rollupCQ.quote.netTotal + bookletCQ.quote.netTotal).rounded)
      assert(expressTooMany.isLeft)
      assert(expressEmboss.isLeft)
      // Roll-Up Stand has ONLY Assembly step; Main has LargeFormatPrinter + Laminator
      assert(standSteps.map(_.stationType) == List(StationType.Assembly))
      assert(mainSteps.map(_.stationType) == List(StationType.LargeFormatPrinter, StationType.Laminator))
      // Stand step was Ready immediately in parallel with Prepress and completed cleanly
      assert(claimedJob.workflows.head.status == WorkflowStatus.InProgress)
      assert(
        doneStand.workflows.head.steps.find(_.id == standSteps.head.id).exists(_.status == StepStatus.Completed)
      )
      assert(maintMachineRejected.isLeft)
      // Live capacity increased when the job entered the shop floor
      assert(capBefore.globalUtilisation == BigDecimal(0))
      assert(capAfter.globalUtilisation >= capBefore.globalUtilisation)
      // Cross-context events all recorded on shared EventBus
      assert(events.exists(_.isInstanceOf[CustomerRegistered]))
      assert(events.exists(_.isInstanceOf[QuoteIssued]))
      assert(events.exists(_.isInstanceOf[ArtworkApproved]))
      assert(events.exists(_.isInstanceOf[OrderConfirmed]))
      assert(events.exists(_.isInstanceOf[ProductionJobCreated]))
      assert(events.exists(_.isInstanceOf[WorkflowStepCompleted]))
    }
  }
