package mpbuilder.sample

import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.*
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.identity.*
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.ordering.*
import mpbuilder.ordering.demo.SampleDeliveryCatalog
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.testkit.OxSpec
import ShowcaseTestEnv.*

class BackofficeFacadeSpec extends OxSpec:

  private val adminEmail    = SampleIdentity.adminEmployeePrincipal.email
  private val managerEmail  = SampleIdentity.managerEmployeePrincipal.email
  private val prepressEmail = SampleIdentity.prepressEmployeePrincipal.email
  private val staffPass     = SampleIdentity.demoEmployeePassword

  private val customerEmail = EmailAddress.unsafe("jan@printshoppro.cz")
  private val customerPass  = SampleIdentity.demoCustomerPassword

  "BackofficeFacadeSpec" - {
    "enforces staff authentication and RBAC across Customer, Prepress, Manager, and Admin roles" in withShowcase { rt =>
      val sf = rt.storefront
      val bo = rt.backoffice

      // Customer session must be rejected by Backoffice
      val guest     = sf.startSession
      val custAuth  = sf.loginWithPassword(guest.token, customerEmail, customerPass).orDieAny.session
      val custDash  = bo.getDashboardSummary(custAuth.session.token)
      val custLogin = bo.loginStaff(customerEmail, customerPass)

      // Invalid token rejected
      val badTok = bo.getDashboardSummary(SessionToken.unsafe("non-existent-token"))

      // Prepress: can view dashboard/orders and add internal note, CANNOT accept order / mutate catalog / manage staff
      val prepAuth = bo.loginStaff(prepressEmail, staffPass).orDieAny
      val prepDash = bo.getDashboardSummary(prepAuth.session.token).orDieAny
      val orders   = bo.listOrders(prepAuth.session.token).orDieAny
      val firstOrd = orders.head
      val prepAcc  = bo.acceptOrder(prepAuth.session.token, firstOrd.id, None)
      val prepCat  = bo.deleteMaterial(prepAuth.session.token, MaterialId.unsafe("non-existent"))
      val prepNote =
        bo.addOrderInternalNote(prepAuth.session.token, firstOrd.id, NonEmptyString.unsafe("Checked fonts")).orDieAny

      // Manager: CAN list staff and edit catalog/customers, CANNOT create staff (Admin-only)
      val mgrAuth = bo.loginStaff(managerEmail, staffPass).orDieAny
      val staff   = bo.listStaffMembers(mgrAuth.session.token).orDieAny
      val mgrAdd  = bo.createStaffMember(
        mgrAuth.session.token,
        CreateStaffCmd(
          EmployeeId.unsafe("emp-99"),
          NonEmptyString.unsafe("Unauth New"),
          EmailAddress.unsafe("unauth@printshop.cz"),
          Set(EmployeeRole.Operator),
          NonEmptyString.unsafe("pass1234")
        )
      )

      // Admin: CAN create staff, update roles, deactivate
      val admAuth = bo.loginStaff(adminEmail, staffPass).orDieAny
      val created = bo
        .createStaffMember(
          admAuth.session.token,
          CreateStaffCmd(
            EmployeeId.unsafe("emp-10"),
            NonEmptyString.unsafe("Jana Novotná"),
            EmailAddress.unsafe("jana@printshop.cz"),
            Set(EmployeeRole.Operator),
            NonEmptyString.unsafe("newpass123")
          )
        )
        .orDieAny
      val janaAuth = bo.loginStaff(EmailAddress.unsafe("jana@printshop.cz"), NonEmptyString.unsafe("newpass123")).orDieAny
      val promoted = bo
        .updateStaffRoles(
          admAuth.session.token,
          created.employeeId,
          Set(EmployeeRole.Operator, EmployeeRole.Prepress)
        )
        .orDieAny
      val disabled = bo.setStaffActive(admAuth.session.token, created.employeeId, isActive = false).orDieAny
      val blocked  = bo.loginStaff(EmailAddress.unsafe("jana@printshop.cz"), NonEmptyString.unsafe("newpass123"))

      assert(custDash == Left(BackofficeError.NotAnEmployeeSession))
      assert(custLogin == Left(BackofficeError.NotAnEmployeeSession))
      assert(badTok.isLeft)
      assert(prepDash.totalOrders >= 4)
      assert(prepAcc.left.exists(_.isInstanceOf[BackofficeError.Forbidden]))
      assert(prepCat.left.exists(_.isInstanceOf[BackofficeError.Forbidden]))
      assert(prepNote.internalNotes.exists(_.text.value == "Checked fonts"))
      assert(staff.size == 3)
      assert(mgrAdd.left.exists(_.isInstanceOf[BackofficeError.Forbidden]))
      assert(janaAuth.employee.employeeId == created.employeeId)
      assert(promoted.roles == Set(EmployeeRole.Operator, EmployeeRole.Prepress))
      assert(!disabled.isActive)
      assert(blocked.isLeft)
    }

    "E2E Storefront checkout immediately lands in Backoffice Order Intake and flows through full manual lifecycle" in withShowcase {
      rt =>
        val sf      = rt.storefront
        val bo      = rt.backoffice
        val admAuth = bo.loginStaff(adminEmail, staffPass).orDieAny

        // 1. Customer configures Business Cards preset and submits checkout via StorefrontFacade
        val cat    = sf.getCatalog
        val bcCat  = cat.categories(SampleCatalog.businessCardsId)
        val preset = bcCat.presets.head
        val _      = sf
          .configureAndQuote(
            cmd = StorefrontTranslators.presetToConfigureCmd(
              ConfigurationId.unsafe("cfg-e2e-intake"),
              bcCat.id,
              preset
            ),
            currency = Currency.CZK,
            speed = ManufacturingSpeed.Standard,
            sessionToken = None,
            lang = Language.En
          )
          .orDieAny
        val item = QuickOrderItem(
          cmd = StorefrontTranslators.presetToConfigureCmd(
            ConfigurationId.unsafe("cfg-e2e-intake"),
            bcCat.id,
            preset
          ),
          currency = Currency.CZK
        )
        val guest   = sf.startSession
        val confirm = sf
          .submitCheckout(
            guest.token,
            SubmitCheckoutCmd(
              source = CheckoutSource.QuickSingleLine(item),
              customer = OrderCustomerSnapshot(
                customerId = None,
                segment = CustomerSegment.Individual,
                fullName = NonEmptyString.unsafe("Tereza Horáková"),
                email = EmailAddress.unsafe("tereza@example.cz")
              ),
              billingAddress = Address(
                NonEmptyString.unsafe("Spálená 12"),
                NonEmptyString.unsafe("Praha"),
                NonEmptyString.unsafe("11000"),
                NonEmptyString.unsafe("CZ")
              ),
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.BankTransferQR,
              customerNote = Some("Call when ready")
            )
          )
          .orDieAny
        val orderId = confirm.order.id

        // 2. Staff sees it in Order Intake queue immediately
        val intake   = bo.listOrders(admAuth.session.token, OrderFilter(query = Some("Tereza"))).orDieAny
        val accepted =
          bo.acceptOrder(admAuth.session.token, orderId, Some(NonEmptyString.unsafe("Artwork OK"))).orDieAny
        val paid =
          bo.confirmOrderPayment(admAuth.session.token, orderId, Some(NonEmptyString.unsafe("TX-5501"))).orDieAny
        val held = bo
          .putOrderOnHold(admAuth.session.token, orderId, NonEmptyString.unsafe("Confirming paper finish"))
          .orDieAny
        val resumed = bo
          .resumeOrderFromHold(
            admAuth.session.token,
            orderId,
            Some(NonEmptyString.unsafe("Customer confirmed silk"))
          )
          .orDieAny
        val inProd = bo.advanceOrderStage(admAuth.session.token, orderId, OrderStatus.InProduction, None).orDieAny
        val ready  = bo.advanceOrderStage(admAuth.session.token, orderId, OrderStatus.ReadyForDispatch, None).orDieAny
        val done   = bo
          .advanceOrderStage(
            admAuth.session.token,
            orderId,
            OrderStatus.Completed,
            Some(NonEmptyString.unsafe("Picked up"))
          )
          .orDieAny

        assert(intake.exists(_.id == orderId))
        assert(accepted.status == OrderStatus.Accepted)
        assert(paid.payment.status == PaymentStatus.Confirmed)
        assert(held.status.isInstanceOf[OrderStatus.OnHold])
        assert(resumed.status == OrderStatus.Accepted)
        assert(inProd.status == OrderStatus.InProduction)
        assert(ready.status == OrderStatus.ReadyForDispatch)
        assert(done.status == OrderStatus.Completed)
        assert(done.statusHistory.size == 8)
    }

    "Catalog CRUD enforces EntityInUse protection and reflects live edits in Storefront" in withShowcase { rt =>
      val sf      = rt.storefront
      val bo      = rt.backoffice
      val mgrAuth = bo.loginStaff(managerEmail, staffPass).orDieAny
      val initial = bo.getCatalog(mgrAuth.session.token).orDieAny
      // Deleting an actively used material must fail with EntityInUse
      val inUseId = initial.categories.values.head.components.head.allowedMaterialIds.head
      val blocked = bo.deleteMaterial(mgrAuth.session.token, inUseId)

      // Upserting a new material bumps version and is visible in Storefront immediately
      val newMatId = MaterialId.unsafe("mat-bamboo-300")
      val baseMat  = initial.materials.values.head
      val newMat   = baseMat.copy(id = newMatId, name = LocalizedString("Bamboo Paper 300g", "Bambusový papír 300g"))
      val afterAdd = bo.upsertMaterial(mgrAuth.session.token, newMat).orDieAny
      val sfCat    = sf.getCatalog
      val afterDel = bo.deleteMaterial(mgrAuth.session.token, newMatId).orDieAny

      assert(blocked.left.exists {
        case BackofficeError.CatalogFailure(_: CatalogError.EntityInUse) => true
        case _                                                           => false
      })
      assert(afterAdd.materials.contains(newMatId))
      assert(sfCat.materials.contains(newMatId))
      assert(afterAdd.version != initial.version)
      assert(!afterDel.materials.contains(newMatId))
    }

    "Pricing CRUD, Promo Codes, live Margin Simulation, Customer Approval, and Store Settings work end-to-end" in withShowcase {
      rt =>
        val bo      = rt.backoffice
        val mgrAuth = bo.loginStaff(managerEmail, staffPass).orDieAny
        val tok     = mgrAuth.session.token

        // 1. Promo code CRUD
        val promos0  = bo.listPromoCodes(tok).orDieAny
        val newPromo = PromoCode(
          id = DiscountCodeId.unsafe("promo-summer-26"),
          code = NonEmptyString.unsafe("SUMMER26"),
          benefit = PromoBenefit.PercentageOff(Percentage.unsafe(BigDecimal(15))),
          constraints = PromoConstraints(),
          isActive = true
        )
        val _       = bo.savePromoCode(tok, newPromo).orDieAny
        val toggled = bo.setPromoCodeActive(tok, newPromo.id, active = false).orDieAny
        val promos1 = bo.listPromoCodes(tok).orDieAny
        val _       = bo.deletePromoCode(tok, newPromo.id).orDieAny

        // 2. Margin simulation on Business Cards preset
        val cat   = bo.getCatalog(tok).orDieAny
        val bcCat = cat.categories(SampleCatalog.businessCardsId)
        val sim   = bo
          .simulateMargin(
            tok,
            MarginSimulationCmd(
              categoryId = bcCat.id,
              presetId = bcCat.presets.head.id,
              quantity = Quantity.unsafe(500),
              currency = Currency.CZK
            )
          )
          .orDieAny

        // 3. Customer approval + tier + NetInvoice terms + note
        val pending  = bo.listCustomers(tok, CustomerFilter(status = Some(CustomerStatus.PendingApproval))).orDieAny
        val pendId   = SampleCustomers.pendingCoId
        val approved = bo.approveCustomer(tok, pendId).orDieAny
        val gold     = bo.changeCustomerTier(tok, pendId, CustomerTier.Gold).orDieAny
        val credited = bo
          .grantCustomerPaymentTerms(
            tok,
            pendId,
            PaymentTerms.NetInvoice(14, Price(Money("50000"), Currency.CZK))
          )
          .orDieAny
        val noted  = bo.addCustomerNote(tok, pendId, NonEmptyString.unsafe("Verified VAT registration")).orDieAny
        val detail = bo.getCustomerDetail(tok, pendId).orDieAny

        // 4. Store delivery & bank settings CRUD
        val settings0 = bo.getStoreDeliverySettings(tok).orDieAny
        val newShop   = ShopPickupLocation(
          id = DeliveryOptionId.unsafe("shop-plzen"),
          name = LocalizedString("Plzeň — Republic Square 2", "Plzeň — náměstí Republiky 2"),
          address = LocalizedString("Republic Square 2, 301 00 Plzeň", "náměstí Republiky 2, 301 00 Plzeň")
        )
        val shops1 = bo.upsertPickupLocation(tok, newShop).orDieAny
        val shops2 = bo.deletePickupLocation(tok, newShop.id).orDieAny
        val banks1 = bo
          .upsertBankAccount(
            tok,
            Currency.EUR,
            BankAccountConfig(
              iban = NonEmptyString.unsafe("DE89370400440532013000"),
              bic = Some(NonEmptyString.unsafe("COBADEFFXXX")),
              accountHolder = NonEmptyString.unsafe("MP PrintShop s.r.o.")
            )
          )
          .orDieAny

        assert(promos1.size == promos0.size + 1)
        assert(!toggled.isActive)
        assert(sim.quote.netTotal.value > BigDecimal(0))
        assert(sim.margin.productionCostNet.value >= BigDecimal(0))
        assert(pending.exists(_.id == pendId))
        assert(approved.status == CustomerStatus.Active)
        assert(gold.tier == CustomerTier.Gold)
        assert(credited.paymentTerms.isInstanceOf[PaymentTerms.NetInvoice])
        assert(noted.notes.exists(_.text.value == "Verified VAT registration"))
        assert(detail.customer.id == pendId)
        assert(shops1.size == settings0.pickupLocations.size + 1)
        assert(shops2.size == settings0.pickupLocations.size)
        assert(banks1.contains(Currency.EUR))
    }

    "Customer multi-contacts & audit trail, Promo createdAt/lifecycle, Order priority/deadline/payment/line-edit, and Artwork review" in withShowcase(
      at = Some(java.time.Instant.parse("2026-07-01T12:00:00Z"))
    ) { rt =>
      val bo      = rt.backoffice
      val mgrAuth = bo.loginStaff(managerEmail, staffPass).orDieAny
      val tok     = mgrAuth.session.token

      // 1. Business customer profile edit with multiple contacts records employee audit entry
      val pspBefore = bo.getCustomerDetail(tok, SampleCustomers.printShopProId).orDieAny
      val extraC    = ContactPerson(
        NonEmptyString.unsafe("Eva"),
        NonEmptyString.unsafe("Nováková"),
        EmailAddress.unsafe("eva@printshoppro.cz"),
        Some(NonEmptyString.unsafe("+420 777 111 222")),
        Some(NonEmptyString.unsafe("Billing Lead"))
      )
      val psp    = pspBefore.customer
      val edited = bo
        .updateCustomerProfile(
          tok,
          UpdateCustomerProfileCmd(
            id = psp.id,
            company = psp.company,
            contact = psp.contact,
            billingAddress = psp.billingAddress,
            tags = psp.tags,
            additionalContacts = Some(psp.additionalContacts :+ extraC)
          )
        )
        .orDieAny
      // Individual customer rejects additional contacts
      val indivCust = bo
        .registerCustomer(
          tok,
          RegisterCustomerCmd(
            id = CustomerId.unsafe("cust-indiv-test"),
            segment = CustomerSegment.Individual,
            company = None,
            contact = ContactPerson(
              NonEmptyString.unsafe("Anna"),
              NonEmptyString.unsafe("Svobodová"),
              EmailAddress.unsafe("anna.indiv@example.cz")
            ),
            billingAddress = psp.billingAddress
          )
        )
        .orDieAny
      val indivBad = bo.updateCustomerProfile(
        tok,
        UpdateCustomerProfileCmd(
          id = indivCust.id,
          company = indivCust.company,
          contact = indivCust.contact,
          billingAddress = indivCust.billingAddress,
          tags = indivCust.tags,
          additionalContacts = Some(List(extraC))
        )
      )

      // 2. Promo codes newest-first ordering + lifecycle classification
      val now        = Effects.now
      val freshPromo = PromoCode(
        id = DiscountCodeId.unsafe("promo-newest-99"),
        code = NonEmptyString.unsafe("NEWEST99"),
        benefit = PromoBenefit.PercentageOff(Percentage.unsafe(BigDecimal(10))),
        constraints = PromoConstraints(validUntil = Some(now.plusSeconds(86400L * 30))),
        isActive = true
      )
      val _        = bo.savePromoCode(tok, freshPromo).orDieAny
      val promos   = bo.listPromoCodes(tok).orDieAny
      val statuses = promos.map(_.lifecycleStatus(now)).toSet

      // 3. Order priority, deadline, decoupled payment toggle, line editing & artwork reject
      val ord2 = bo.getOrder(tok, OrderId.unsafe("ord-seed-0902")).orDieAny
      // Mark payment Confirmed without changing stage, then toggle back to Pending
      val paidOrd = bo
        .markOrderPaymentStatus(
          tok,
          ord2.id,
          PaymentStatus.Confirmed,
          Some(NonEmptyString.unsafe("Manual bank match"))
        )
        .orDieAny
      val unpaidOrd = bo
        .markOrderPaymentStatus(
          tok,
          ord2.id,
          PaymentStatus.Pending,
          Some(NonEmptyString.unsafe("Reverted"))
        )
        .orDieAny
      // Edit line quantity, speed, and specNote
      val line0     = ord2.lines.head
      val editedOrd = bo
        .editOrderLine(
          tok,
          EditOrderLineCmd(
            orderId = ord2.id,
            lineId = line0.lineId,
            copies = Some(Quantity.unsafe(2)),
            speed = Some(ManufacturingSpeed.Economy),
            specNote = Some(Some("Use Pantone 286C match"))
          )
        )
        .orDieAny
      // Artwork list & reject
      val arts     = bo.listOrderArtwork(tok, OrderId.unsafe("ord-seed-0901")).orDieAny
      val rejected = bo.rejectArtwork(tok, arts.head.id, NonEmptyString.unsafe("Corrupted PDF")).orDieAny

      assert(edited.additionalContacts.exists(_.email.value == "eva@printshoppro.cz"))
      assert(edited.auditLog.exists { e =>
        e.action == "ProfileUpdated" && e.actor.isInstanceOf[CustomerActor.Employee]
      })
      assert(indivBad.left.exists {
        case BackofficeError.CustomerFailure(_: CustomerError.MultipleContactsNotAllowed) => true
        case _                                                                            => false
      })
      assert(promos.head.code.value == "NEWEST99")
      assert(statuses.contains(PromoLifecycleStatus.Active))
      assert(statuses.contains(PromoLifecycleStatus.Expired))
      assert(statuses.contains(PromoLifecycleStatus.Exhausted))
      assert(statuses.contains(PromoLifecycleStatus.Inactive))
      assert(ord2.priority == OrderPriority.Urgent)
      assert(ord2.calculatedDeadline == ord2.placedAt.plusSeconds(24L * 3600L))
      assert(paidOrd.payment.status == PaymentStatus.Confirmed)
      assert(paidOrd.status == ord2.status)
      assert(unpaidOrd.payment.status == PaymentStatus.Pending)
      assert(editedOrd.priority == OrderPriority.Economy)
      assert(editedOrd.lines.head.copies.value == 2)
      assert(editedOrd.lines.head.specNote.contains("Use Pantone 286C match"))
      assert(editedOrd.totals.linesNetTotal.value > ord2.totals.linesNetTotal.value)
      assert(rejected.status == ArtworkStatus.Rejected(NonEmptyString.unsafe("Corrupted PDF")))
    }

    "Customer self-service address editing, payment instructions re-view, and artwork re-upload" in withShowcase { rt =>
      val sf    = rt.storefront
      val guest = sf.startSession
      val auth  = sf.loginWithPassword(guest.token, customerEmail, customerPass).orDieAny.session
      val tok   = auth.session.token
      val cust0 = auth.customer.get

      // 1. Update billing + multiple delivery addresses with default index
      val newBill = cust0.billingAddress.copy(street = NonEmptyString.unsafe("Na Příkopě 22"))
      val deliv1  = Address(
        NonEmptyString.unsafe("Křižíkova 10"),
        NonEmptyString.unsafe("Praha"),
        NonEmptyString.unsafe("18600"),
        NonEmptyString.unsafe("CZ")
      )
      val deliv2 = Address(
        NonEmptyString.unsafe("Masarykova 5"),
        NonEmptyString.unsafe("Brno"),
        NonEmptyString.unsafe("60200"),
        NonEmptyString.unsafe("CZ")
      )
      val updated = sf.updateMyAddresses(tok, newBill, List(deliv1, deliv2), Some(1)).orDieAny

      // 2. View payment instructions for unpaid order ord-seed-0902
      val orders  = sf.listMyOrders(tok).orDieAny
      val ord2    = orders.find(_.id == OrderId.unsafe("ord-seed-0902")).get
      val instr   = sf.getOrderPaymentInstructions(tok, OrderAccess.Mine(ord2.id)).orDieAny
      val instrOk = instr match
        case PaymentInstructions.InvoiceScheduled(due, ref)            => due > 0 && ref.value.nonEmpty
        case PaymentInstructions.BankTransferQR(_, _, _, _, amt, _, _) => amt == ord2.totals.grandTotalGross
        case PaymentInstructions.CardPending(_, msg)                   => msg.nonEmpty

      // 3. List order artworks and re-upload corrected revision for ChangesRequested artwork
      val arts0  = sf.listOrderArtworks(tok, OrderAccess.Mine(ord2.id)).orDieAny
      val art0   = arts0.head
      val upload = UploadFixtures.pdfPayload(sf, tok, "printshoppro-a5-flyers-cmyk-v2.pdf", pageCount = None).orDieAny
      val art1   = sf.reuploadOrderArtwork(tok, OrderAccess.Mine(ord2.id), art0.id, upload).orDieAny

      assert(updated.billingAddress.street.value == "Na Příkopě 22")
      assert(updated.shippingAddresses.size == 2)
      assert(updated.defaultShippingIndex.contains(1))
      assert(updated.defaultShippingAddress.contains(deliv2))
      assert(updated.auditLog.exists(_.actor.isInstanceOf[CustomerActor.CustomerSelf]))
      assert(instrOk)
      assert(art0.status.isInstanceOf[ArtworkStatus.ChangesRequested])
      assert(art1.revisionCount == art0.revisionCount + 1)
      assert(art1.status == ArtworkStatus.PreflightPassed)
    }

    "Staff artwork management: upload revision, upload missing order-line artwork, rerun preflight, and customer detail artworks tab data" in withShowcase {
      rt =>
        val bo   = rt.backoffice
        val auth = bo.loginStaff(adminEmail, staffPass).orDieAny
        val tok  = auth.session.token

        // 1. Seeded customer Print Shop Pro has aggregated artworks across their seeded orders with URLs & createdAt
        val custDet = bo.getCustomerDetail(tok, SampleCustomers.printShopProId).orDieAny
        val ord2Id  = OrderId.unsafe("ord-seed-0902")
        val arts0   = bo.listOrderArtwork(tok, ord2Id).orDieAny
        val art0    = arts0.head

        // 2. Staff uploads a prepress-fixed revision onto existing artwork -> increments revision & passes preflight
        val fixedPdf = UploadFixtures.stageStaff(bo, tok, fileName = "prepress-fixed-v3.pdf").orDieAny
        val fixedSvg =
          UploadFixtures.stageStaff(bo, tok, UploadFixtures.svgPreview, UploadPurpose.Preview, "preview.svg").orDieAny
        val fixedRev = bo
          .uploadStaffArtworkRevision(
            token = tok,
            orderId = ord2Id,
            artworkId = art0.id,
            payload = StaffArtworkUploadPayload(
              file = FileUpload(fixedPdf, Some(fixedSvg)),
              resolutionDpi = 300,
              bleedMm = 3,
              colorSpace = ColorSpace.CMYK,
              pageCount = Some(art0.latestRevision.extractedSpecs.pageCount),
              fontsEmbedded = true
            )
          )
          .orDieAny

        // 3. Re-run preflight creates a fresh re-evaluated revision cleanly
        val rerun = bo.rerunArtworkPreflight(tok, ord2Id, art0.id).orDieAny

        // 4. Staff uploads a new artwork directly onto an order line component
        val coverPdf = UploadFixtures.stageStaff(bo, tok, fileName = "cover-spot-uv.pdf").orDieAny
        val added    = bo
          .uploadStaffOrderLineArtwork(
            token = tok,
            orderId = ord2Id,
            lineIndex = 0,
            componentKey = ComponentKey.Cover,
            payload = StaffArtworkUploadPayload(FileUpload(coverPdf), pageCount = Some(2))
          )
          .orDieAny

        // 5. A staff member's uploads are their own: another staff member cannot claim them
        val other   = bo.loginStaff(SampleIdentity.prepressEmployeePrincipal.email, staffPass).orDieAny
        val foreign = UploadFixtures.stageStaff(bo, other.session.token).orDieAny
        val stolen  = bo.uploadStaffArtworkRevision(tok, ord2Id, art0.id, StaffArtworkUploadPayload(FileUpload(foreign)))

        // 6. The seeded demo files are real bytes in the blob store
        val blobs  = rt.blobs
        val seeded = custDet.artworks
          .flatMap(_.artwork.latestRevision.file.storedFiles)
          .map(f => f -> blobs.stat(f.key).orDieAny)

        // 7. Customer detail artworks list now includes the newly uploaded cover artwork
        val custDet2 = bo.getCustomerDetail(tok, SampleCustomers.printShopProId).orDieAny

        assert(custDet.artworks.nonEmpty)
        assert(custDet.artworks.forall(_.orderNumber.value.nonEmpty))
        assert(
          seeded.nonEmpty && seeded.forall((f, info) =>
            info.exists(i => i.size == f.size && i.contentType == f.format.mediaType)
          )
        )
        assert(fixedRev.latestRevision.file.fileName.value == "prepress-fixed-v3.pdf")
        assert(stolen == Left(BackofficeError.ArtworkFailure(ArtworkError.UploadNotFound(foreign))))
        assert(custDet.artworks.forall(e => e.artwork.createdAt != java.time.Instant.EPOCH))
        assert(fixedRev.revisionCount == art0.revisionCount + 1)
        assert(fixedRev.allRevisions.size == fixedRev.revisionCount)
        assert(fixedRev.status == ArtworkStatus.PreflightPassed)
        assert(rerun.revisionCount == fixedRev.revisionCount)
        assert(rerun.latestRevision.preflight.exists(_.isCleanPass))
        assert(rerun.status == ArtworkStatus.PreflightPassed)
        assert(added.componentKey == ComponentKey.Cover)
        assert(custDet2.artworks.exists(_.artwork.id == added.id))
    }
  }
