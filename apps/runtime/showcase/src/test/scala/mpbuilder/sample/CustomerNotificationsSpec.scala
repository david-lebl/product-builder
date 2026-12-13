package mpbuilder.sample

import mpbuilder.catalog.ConfigurationId
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.notifications.*
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.ordering.*
import mpbuilder.ordering.demo.SampleDeliveryCatalog
import mpbuilder.shared.*
import mpbuilder.storefront.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*

/** Customer notifications end to end: storefront checkout and backoffice actions → domain events → outbox → sender. */
class CustomerNotificationsSpec extends CESpec:

  private final class RecordingSender(ref: Ref[IO, Vector[OutboundNotification]]) extends NotificationSender:
    override def send(n: OutboundNotification): EitherT[IO, DeliveryError, Unit] = ref.update(_.appended(n)).liftE

  private def emailOf(n: OutboundNotification): RenderedMessage.Email = n.message match
    case e: RenderedMessage.Email => e
    case other                    => throw AssertionError(s"Expected RenderedMessage.Email, got $other")

  private def runtime: IO[(ShowcaseRuntime, Ref[IO, Vector[OutboundNotification]])] =
    IO.ref(Vector.empty[OutboundNotification]).flatMap { sent =>
      SampleShowcaseRuntime
        .make(
          notificationRenderer = new EmailNotificationRenderer(
            BrandingSettings(storefrontUrl = Some("https://shop.test"))
          ),
          notificationSender = new RecordingSender(sent)
        )
        .map((_, sent))
    }

  private val staffPass      = SampleIdentity.demoEmployeePassword
  private def nes(s: String) = NonEmptyString.unsafe(s)

  "CustomerNotificationsSpec" - {

    "a guest order is followed by mails for the steps the customer cares about, in their language" in {
      for
        (rt, sent) <- runtime
        sf = rt.storefront
        bo = rt.backoffice
        admin <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, staffPass).map(_.session.token).ok
        cat   <- sf.getCatalog
        bcCat = cat.categories(SampleCatalog.businessCardsId)
        item  = QuickOrderItem(
          cmd = StorefrontTranslators.presetToConfigureCmd(
            ConfigurationId.unsafe("cfg-mail"),
            bcCat.id,
            bcCat.presets.head
          ),
          currency = Currency.CZK
        )
        guest   <- sf.startSession
        confirm <- sf
          .submitCheckout(
            guest.token,
            SubmitCheckoutCmd(
              source = CheckoutSource.QuickSingleLine(item),
              customer = OrderCustomerSnapshot(
                customerId = None,
                segment = CustomerSegment.Individual,
                fullName = nes("Emma Brown"),
                email = EmailAddress.unsafe("emma@example.com"),
                language = Language.En
              ),
              billingAddress = Address(nes("Spálená 12"), nes("Praha"), nes("11000"), nes("CZ")),
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.BankTransferQR
            )
          )
          .ok
        id     = confirm.order.id
        number = confirm.order.orderNumber.value
        _     <- bo.acceptOrder(admin, id, None).ok
        _     <- bo.confirmOrderPayment(admin, id, None).ok
        _     <- bo.putOrderOnHold(admin, id, nes("Which paper finish do you prefer?")).ok
        _     <- bo.resumeOrderFromHold(admin, id, None).ok
        _     <- bo.advanceOrderStage(admin, id, OrderStatus.InProduction, None).ok
        _     <- bo.advanceOrderStage(admin, id, OrderStatus.ReadyForDispatch, None).ok
        _     <- bo.advanceOrderStage(admin, id, OrderStatus.Completed, None).ok
        log   <- rt.notifications.listForOrder(id)
        mails <- sent.get
      yield
        // Mails sent in the same millisecond tie in the log, so the order is the sender's.
        val kindOf   = log.map(n => n.id -> n.kind).toMap
        val sequence = mails.toList.map(m => kindOf(m.id))
        assert(
          sequence == List(
            NotificationKind.OrderReceived,
            NotificationKind.OrderAccepted,
            NotificationKind.PaymentReceived,
            NotificationKind.OrderOnHold,
            NotificationKind.OrderResumed,
            NotificationKind.ReadyForPickup
          ),
          sequence.toString
        )
        assert(log.forall(n => n.status == DeliveryStatus.Sent && n.recipient.language == Language.En))
        assert(mails.size == log.size && mails.forall(_.recipient.address.raw == "emma@example.com"))
        assert(mails.forall(_.channel == NotificationChannel.Email))
        val received = emailOf(mails.head)
        assert(received.subject == s"We received your order $number | PrintCraft Studio")
        assert(received.text.contains("Variable symbol") && received.text.contains("Account (IBAN)"))
        val link = s"https://shop.test/#/order/${confirm.order.accessKey.get.value}"
        // Guests have no account: every mail links to the order's own page instead.
        assert(mails.forall(m => emailOf(m).text.contains(link) && !emailOf(m).text.contains("#/account")))
        assert(received.text.contains("Keep this e-mail"))
        assert(emailOf(mails(3)).text.contains("Which paper finish do you prefer?"))
        assert(emailOf(mails.last).subject.contains("ready for pickup"))
    }

    "courier dispatch, cancellation and artwork review reach the right customers" in {
      for
        (rt, sent) <- runtime
        bo = rt.backoffice
        admin <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, staffPass).map(_.session.token).ok
        courier = OrderId.unsafe("ord-seed-0904") // English customer, courier, in production
        _      <- bo.advanceOrderStage(admin, courier, OrderStatus.ReadyForDispatch, None).ok
        _      <- bo.advanceOrderStage(admin, courier, OrderStatus.Dispatched, None).ok
        _      <- bo.cancelOrder(admin, OrderId.unsafe("ord-seed-0903"), nes("Duplicate of ORD-2026-0902")).ok
        _      <- bo.requestArtworkChanges(admin, ArtworkId.unsafe("art-seed-0901"), nes("Please add 3 mm bleed.")).ok
        _      <- bo.rejectArtwork(admin, ArtworkId.unsafe("art-seed-0902"), nes("This is a different product.")).ok
        recent <- rt.notifications.listRecent()
        mails  <- sent.get
      yield
        val byId  = recent.map(n => n.id -> n).toMap
        val kinds = mails.toList.map(m => byId(m.id)).map(n => (n.kind, n.orderId.map(_.value)))
        assert(
          kinds == List(
            (NotificationKind.OrderDispatched, Some("ord-seed-0904")),
            (NotificationKind.OrderCancelled, Some("ord-seed-0903")),
            (NotificationKind.ArtworkChangesRequested, Some("ord-seed-0901")),
            (NotificationKind.ArtworkRejected, Some("ord-seed-0902"))
          ),
          kinds.toString
        )
        val List(dispatched, cancelled, changes, rejected) = mails.toList: @unchecked
        assert(
          dispatched.recipient.address.raw == "marie@graphicdesign.cz" &&
            emailOf(dispatched).subject.contains("is on its way")
        )
        assert(emailOf(dispatched).text.contains("https://shop.test/#/account"), "registered customers get a link")
        assert(
          emailOf(cancelled).subject.contains("byla zrušena") &&
            emailOf(cancelled).text.contains("Duplicate of ORD-2026-0902")
        )
        assert(
          changes.recipient.address.raw == "lukas.dvorak@email.cz" &&
            emailOf(changes).text.contains("Please add 3 mm bleed.")
        )
        assert(
          emailOf(changes).text.contains("Nahrát upravený soubor: https://shop.test/#/order/demo-guest-order-0901"),
          "guests upload the corrected file on their order's page"
        )
        assert(emailOf(rejected).text.contains("This is a different product."))
    }

    "staff-only changes and draft artwork send nothing" in {
      for
        (rt, sent) <- runtime
        bo = rt.backoffice
        admin <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, staffPass).map(_.session.token).ok
        _     <- bo.addOrderInternalNote(admin, OrderId.unsafe("ord-seed-0901"), nes("Check the paper stock")).ok
        _     <- bo.advanceOrderStage(admin, OrderId.unsafe("ord-seed-0904"), OrderStatus.ReadyForDispatch, None).ok
        mails <- sent.get
      yield assert(mails.isEmpty)
    }

    "OTP login requests e-mail the 6-digit code in the requested language without storing it in the outbox" in {
      for
        (rt, sent) <- runtime
        ident = mpbuilder.identity.LoginIdentifier.Email(EmailAddress.unsafe("jan@printshoppro.cz"))
        chCs   <- rt.storefront.requestCustomerOtp(ident, Language.Cs).ok
        chEn   <- rt.storefront.requestCustomerOtp(ident, Language.En).ok
        codeCs <- rt.otpInbox.codeFor(chCs.challengeId).map(_.get)
        codeEn <- rt.otpInbox.codeFor(chEn.challengeId).map(_.get)
        mails  <- sent.get
        outbox <- rt.notifications.listRecent()
      yield
        assert(mails.size == 2)
        val List(csMail, enMail) = mails.toList: @unchecked
        assert(csMail.kind == NotificationKind.LoginOtp && csMail.recipient.address.raw == "jan@printshoppro.cz")
        assert(emailOf(csMail).subject.contains("přihlašovací kód") && emailOf(csMail).text.contains(codeCs.value))
        assert(enMail.kind == NotificationKind.LoginOtp && enMail.recipient.address.raw == "jan@printshoppro.cz")
        assert(emailOf(enMail).subject.contains("sign-in code") && emailOf(enMail).text.contains(codeEn.value))
        assert(outbox.isEmpty, "plaintext OTP codes must never be stored in the persistent outbox")
    }
  }
