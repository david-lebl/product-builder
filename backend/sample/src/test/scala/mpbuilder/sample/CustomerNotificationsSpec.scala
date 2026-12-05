package mpbuilder.sample

import mpbuilder.catalog.ConfigurationId
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.notifications.*
import mpbuilder.ordering.*
import mpbuilder.ordering.sample.SampleDeliveryCatalog
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.identity.sample.SampleIdentity
import kyo.*
import kyo.test.*

/** Customer e-mails end to end: storefront checkout and backoffice actions → domain events → outbox → sender. */
class CustomerNotificationsSpec extends Test[Any]:

  private final class RecordingSender(ref: AtomicRef[Chunk[EmailMessage]]) extends EmailSender:
    def send(m: EmailMessage): Unit < (Async & Abort[EmailDeliveryError]) = ref.update(_.append(m))

  private def runtime: (ShowcaseRuntime, AtomicRef[Chunk[EmailMessage]]) < Async =
    AtomicRef.init(Chunk.empty[EmailMessage]).map { sent =>
      SampleShowcaseRuntime
        .make(
          emailSender = new RecordingSender(sent),
          notificationSettings = NotificationSettings(accountUrl = Some("https://shop.test/#/account")),
        )
        .map((_, sent))
    }

  private val staffPass = SampleIdentity.demoEmployeePassword
  private def nes(s: String) = NonEmptyString.unsafe(s)

  "CustomerNotificationsSpec" - {

    "a guest order is followed by mails for the steps the customer cares about, in their language" in {
      for
        (rt, sent) <- runtime
        sf          = rt.storefront
        bo          = rt.backoffice
        admin      <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, staffPass).map(_.session.token)
        cat        <- sf.getCatalog
        bcCat       = cat.categories(SampleCatalog.businessCardsId)
        item        = QuickOrderItem(
                        cmd = StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-mail"), bcCat.id, bcCat.presets.head),
                        currency = Currency.CZK,
                      )
        guest      <- sf.startSession
        confirm    <- sf.submitCheckout(
                        guest.token,
                        SubmitCheckoutCmd(
                          source = CheckoutSource.QuickSingleLine(item),
                          customer = OrderCustomerSnapshot(
                            customerId = None,
                            segment = CustomerSegment.Individual,
                            fullName = nes("Emma Brown"),
                            email = EmailAddress.unsafe("emma@example.com"),
                            language = Language.En,
                          ),
                          billingAddress = Address(nes("Spálená 12"), nes("Praha"), nes("11000"), nes("CZ")),
                          deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                          paymentMethod = PaymentMethod.BankTransferQR,
                        ),
                      )
        id          = confirm.order.id
        number      = confirm.order.orderNumber.value
        _          <- bo.acceptOrder(admin, id, None)
        _          <- bo.confirmOrderPayment(admin, id, None)
        _          <- bo.putOrderOnHold(admin, id, nes("Which paper finish do you prefer?"))
        _          <- bo.resumeOrderFromHold(admin, id, None)
        _          <- bo.advanceOrderStage(admin, id, OrderStatus.InProduction, None)
        _          <- bo.advanceOrderStage(admin, id, OrderStatus.ReadyForDispatch, None)
        _          <- bo.advanceOrderStage(admin, id, OrderStatus.Completed, None)
        log        <- rt.notifications.listForOrder(id)
        mails      <- sent.get
      yield
        // Mails sent in the same millisecond tie in the log, so the order is the sender's.
        val kindOf = log.map(n => n.id -> n.kind).toMap
        val sequence = mails.toList.map(m => kindOf(m.id))
        assert(sequence == List(
          NotificationKind.OrderReceived,
          NotificationKind.OrderAccepted,
          NotificationKind.PaymentReceived,
          NotificationKind.OrderOnHold,
          NotificationKind.OrderResumed,
          NotificationKind.ReadyForPickup,
        ), sequence.toString)
        assert(log.forall(n => n.status == DeliveryStatus.Sent && n.recipient.language == Language.En))
        assert(mails.size == log.size && mails.forall(_.to.email.value == "emma@example.com"))
        val received = mails.head
        assert(received.subject == s"We received your order $number | PrintCraft Studio")
        assert(received.text.contains("Variable symbol") && received.text.contains("Account (IBAN)"))
        assert(!received.text.contains("https://shop.test"), "guests have no account to link to")
        assert(mails(3).text.contains("Which paper finish do you prefer?"))
        assert(mails.last.subject.contains("ready for pickup"))
    }

    "courier dispatch, cancellation and artwork review reach the right customers" in {
      for
        (rt, sent) <- runtime
        bo          = rt.backoffice
        admin      <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, staffPass).map(_.session.token)
        courier     = OrderId.unsafe("ord-seed-0904") // English customer, courier, in production
        _          <- bo.advanceOrderStage(admin, courier, OrderStatus.ReadyForDispatch, None)
        _          <- bo.advanceOrderStage(admin, courier, OrderStatus.Dispatched, None)
        _          <- bo.cancelOrder(admin, OrderId.unsafe("ord-seed-0903"), nes("Duplicate of ORD-2026-0902"))
        _          <- bo.requestArtworkChanges(admin, ArtworkId.unsafe("art-seed-0901"), nes("Please add 3 mm bleed."))
        _          <- bo.rejectArtwork(admin, ArtworkId.unsafe("art-seed-0902"), nes("This is a different product."))
        recent     <- rt.notifications.listRecent()
        mails      <- sent.get
      yield
        val byId  = recent.map(n => n.id -> n).toMap
        val kinds = mails.toList.map(m => byId(m.id)).map(n => (n.kind, n.orderId.map(_.value)))
        assert(
          kinds == List(
            (NotificationKind.OrderDispatched, Some("ord-seed-0904")),
            (NotificationKind.OrderCancelled, Some("ord-seed-0903")),
            (NotificationKind.ArtworkChangesRequested, Some("ord-seed-0901")),
            (NotificationKind.ArtworkRejected, Some("ord-seed-0902")),
          ),
          kinds.toString,
        )
        val List(dispatched, cancelled, changes, rejected) = mails.toList: @unchecked
        assert(dispatched.to.email.value == "marie@graphicdesign.cz" && dispatched.subject.contains("is on its way"))
        assert(dispatched.text.contains("https://shop.test/#/account"), "registered customers get a link")
        assert(cancelled.subject.contains("byla zrušena") && cancelled.text.contains("Duplicate of ORD-2026-0902"))
        assert(changes.to.email.value == "lukas.dvorak@email.cz" && changes.text.contains("Please add 3 mm bleed."))
        assert(changes.text.contains("odpovědí na tento e-mail"), "guests send the corrected file by e-mail")
        assert(rejected.text.contains("This is a different product."))
    }

    "staff-only changes and draft artwork send nothing" in {
      for
        (rt, sent) <- runtime
        bo          = rt.backoffice
        admin      <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, staffPass).map(_.session.token)
        _          <- bo.addOrderInternalNote(admin, OrderId.unsafe("ord-seed-0901"), nes("Check the paper stock"))
        _          <- bo.advanceOrderStage(admin, OrderId.unsafe("ord-seed-0904"), OrderStatus.ReadyForDispatch, None)
        mails      <- sent.get
      yield assert(mails.isEmpty)
    }
  }
