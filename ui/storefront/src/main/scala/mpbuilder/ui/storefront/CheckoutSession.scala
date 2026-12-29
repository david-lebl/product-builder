package mpbuilder.ui.storefront

import zio.*
import com.raquo.airstream.core.Signal
import mpbuilder.customers.{CompanyLookupError, CzechBusinessIds, Ico, RegisteredCompany}
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.shared.form.DomainRules

/** State of one checkout (of the cart, or a quick order of a single item). It lives until the next checkout starts, so
  * the form keeps its values while the customer signs in or edits a cart line.
  */
final class CheckoutSession private (
    state: StorefrontState,
    val source: CheckoutSource,
    initialOptions: Option[CheckoutOptionsView],
    initialPromo: String
):
  import CheckoutSession.*

  val optionsRef: VarRef[Option[CheckoutOptionsView]]    = VarRef(initialOptions)
  val selectedDeliv: VarRef[Option[DeliveryOptionQuote]] =
    VarRef(initialOptions.flatMap(_.deliveryOptions.find(_.available)))
  val selectedPay: VarRef[PaymentMethod] = VarRef(
    initialOptions.flatMap(_.paymentOptions.find(_.available)).map(_.method).getOrElse(PaymentMethod.BankTransferQR)
  )
  val savedShipRef: VarRef[List[SavedShippingAddress]] = VarRef(Nil)

  // ── Fields ─────────────────────────────────────────────────────────────────

  val fullName: FormField[String, NonEmptyString] = FormField.text("checkout-name", DomainRules.nonEmpty)
  val email: FormField[String, EmailAddress]      = FormField.text("checkout-email", DomainRules.email)
  val phone: FormField[String, Option[String]]    = FormField.text("checkout-phone", Rule.optional(Rule.phone))
  val billing: AddressFields                      = AddressFields("checkout-bill")

  /** "Buying as a company": shows the company fields (IČO first, ARES autofill) and sends them. */
  val companyModeRef: VarRef[Boolean]                = VarRef(false)
  val companyName: FormField[String, NonEmptyString] =
    FormField.text("checkout-company", DomainRules.nonEmpty, active = companyModeRef.signal)
  val ico: FormField[String, NonEmptyString] =
    FormField.dynamic("checkout-ico", "", billing.country.raw.map(icoRule), companyModeRef.signal)
  val dic: FormField[String, Option[String]] =
    FormField.dynamic("checkout-dic", "", billing.country.raw.map(dicRule), companyModeRef.signal)

  /** Ships to the billing address. */
  val sameShipRef: VarRef[Boolean] = VarRef(true)
  val shipping: AddressFields      = AddressFields(
    "checkout-ship",
    active = selectedDeliv.combineLatest(sameShipRef).map((option, same) => option.exists(!_.isPickup) && !same)
  )

  val promo: FormField[String, Option[String]] =
    FormField.text("checkout-promo", Rule.optional(Rule.text), initialPromo)
  val note: FormField[String, Option[String]] = FormField.text("checkout-note", Rule.optional(Rule.text))

  val form: Form = Form(
    (Seq(ico, companyName, dic, fullName, email, phone) ++ billing.all ++ shipping.all ++ Seq(promo, note))*
  )

  /** A registry hit fills the company and its registered seat as the billing address (all still editable). */
  val companyLookup: CompanyLookup.Controller = CompanyLookup.Controller.over(ico)(
    registryLookup(state),
    (c: RegisteredCompany) =>
      ico.load(c.registrationNumber.value) *> companyName.load(c.legalName.value) *>
        dic.load(c.vatId.map(_.value).getOrElse("")) *> ZIO.foreachDiscard(c.address)(billing.load)
  )

  // ── Status ─────────────────────────────────────────────────────────────────

  val previewRef: VarRef[Option[CheckoutPreview]] = VarRef(None)

  /** The promo code the shown prices include, with their currency; `None` once the server refuses it. */
  val appliedPromo: VarRef[Option[(AppliedPromoSnapshot, Currency)]] = VarRef(None)

  private val promoBusyRef       = VarRef(false)
  val promoBusy: Signal[Boolean] = promoBusyRef.signal

  /** An error no field explains. */
  val errorRef: VarRef[Option[FieldIssue]]                  = VarRef(None)
  val confirmationRef: VarRef[Option[CheckoutConfirmation]] = VarRef(None)

  /** Phones and tablets: the bottom dock shows the whole summary. */
  val dockExpanded: VarRef[Boolean] = VarRef(false)

  private val previewRequests = VarRef(0)

  def toggleDock: UIO[Unit]   = dockExpanded.update(!_)
  def collapseDock: UIO[Unit] = dockExpanded.set(false)

  // ── Account ────────────────────────────────────────────────────────────────

  /** Overwrites contact, billing and shipping fields with the values the account provides (blank ones stay untouched). */
  private def applyPrefill(prefill: CheckoutPrefill): UIO[Unit] =
    def put(field: FormField[String, ?], v: Option[String]): UIO[Unit] =
      ZIO.foreachDiscard(v.filter(_.trim.nonEmpty))(field.load)
    val cust    = prefill.customer
    val company = cust.flatMap(_.company)
    val ship    = prefill.shippingAddresses.headOption.filterNot(prefill.billingAddress.contains)
    val default = cust.flatMap(_.defaultShippingAddress)
    for
      _ <- savedShipRef.set(prefill.shippingAddresses.map(a => SavedShippingAddress(a, default.contains(a))))
      _ <- put(fullName, cust.map(c => s"${c.contact.firstName.value} ${c.contact.lastName.value}"))
      _ <- put(email, cust.map(_.contact.email.value))
      _ <- put(phone, cust.flatMap(_.contact.phone).map(_.value))
      _ <- ZIO.when(company.isDefined)(companyModeRef.set(true) *> companyLookup.reset)
      _ <- put(companyName, company.map(_.legalName.value))
      _ <- put(ico, company.map(_.registrationNumber.value))
      _ <- put(dic, company.flatMap(_.vatId).map(_.value))
      _ <- ZIO.foreachDiscard(prefill.billingAddress)(billing.load)
      _ <- ZIO.foreachDiscard(ship)(selectSavedShipping)
    yield ()

  /** One-click pick of a saved delivery address: ships separately from billing and fills the shipping fields. */
  def selectSavedShipping(a: Address): UIO[Unit] = sameShipRef.set(false) *> shipping.load(a)

  /** Switches to a one-off shipping address typed by hand (blank fields, country kept). */
  def selectNewShipping: UIO[Unit] = sameShipRef.set(false) *> shipping.clear

  /** Called after the customer signs in on the checkout page: pulls the account prefill and re-prices for the account. */
  def applyAccountPrefill: UIO[Unit] =
    for
      cur <- state.currency.get
      tok <- state.sessionToken
      res <- state.client.getCheckoutOptions(tok, source, cur, None).either
      _   <- ZIO.foreachDiscard(res.toOption)(opts => applyPrefill(opts.prefill))
      _   <- refreshPreview
    yield ()

  // ── Pricing ────────────────────────────────────────────────────────────────

  /** Keeps the delivery / payment selections valid after the available options change (e.g. sign-in / sign-out). */
  private def reconcileSelections(opts: CheckoutOptionsView): UIO[Unit] =
    selectedDeliv.update(selected =>
      selected
        .flatMap(d => opts.deliveryOptions.find(o => o.id == d.id && o.available))
        .orElse(opts.deliveryOptions.find(_.available))
    ) *> selectedPay.update(selected =>
      if opts.paymentOptions.exists(o => o.method == selected && o.available) then selected
      else opts.paymentOptions.find(_.available).fold(selected)(_.method)
    )

  private def promoCode: UIO[Option[String]] = promo.get.map(s => Option(s.trim).filter(_.nonEmpty))

  /** Re-prices the order for the current selections. When several run at once, only the latest one shows its result. */
  def refreshPreview: UIO[Unit] =
    previewRequests.updateAndGet(_ + 1).flatMap { request =>
      def ifLatest(action: UIO[Unit]): UIO[Unit] =
        previewRequests.get.flatMap(latest => ZIO.when(latest == request)(action).unit)
      for
        cur     <- state.currency.get
        tok     <- state.sessionToken
        code    <- promoCode
        options <- state.client.getCheckoutOptions(tok, source, cur, code).either
        _ <- ZIO.foreachDiscard(options.toOption)(o => ifLatest(optionsRef.set(Some(o)) *> reconcileSelections(o)))
        delivery <- selectedDeliv.get
        choice = delivery.map { option =>
          if option.isPickup then DeliveryOptionChoice.ShopPickup(option.id)
          else DeliveryOptionChoice.Courier(option.id, PreviewAddress)
        }
        priced <- state.client.previewCheckout(tok, source, cur, choice, code).either
        _      <- priced match
          case Right(preview) =>
            ifLatest(
              previewRef.set(Some(preview)) *> appliedPromo.set(preview.appliedPromo.map(_ -> preview.currency)) *>
                errorRef.set(None)
            )
          case Left(err) => ifLatest(report(err))
      yield ()
    }

  /** Applies the typed promo code. Cart checkouts also persist it on the cart (or remove it when the field is
    * cleared) so the cart drawer stays in sync; quick checkouts only use it as a per-order override.
    */
  def applyPromo: UIO[Unit] =
    val apply = source match
      case CheckoutSource.FromCart =>
        promoCode.flatMap {
          case None       => state.removeCartPromo *> refreshPreview
          case Some(code) => state.applyCartPromo(code).flatMap(_.fold(refreshPreview)(refusePromo))
        }
      case _ => refreshPreview
    promoBusyRef.set(true) *> apply.ensuring(promoBusyRef.set(false))

  def removePromo: UIO[Unit] = promo.load("") *> applyPromo

  /** The promo field, which an applied code replaces, comes back to show the issue. */
  private def refusePromo(issue: FieldIssue): UIO[Unit] = appliedPromo.set(None) *> promo.fail(issue)

  /** Shows a server error at the field it is about, else in the alert. */
  private def report(error: StorefrontError): UIO[Unit] =
    ServerIssues.promo(error).fold(errorRef.set(Some(ServerIssues.general(error))))(refusePromo)

  // ── Submit ─────────────────────────────────────────────────────────────────

  /** What an order carries about the customer's company; nothing for a private person. */
  private def companyDetails(asCompany: Boolean): IO[FormInvalid, CompanyDetails] =
    if !asCompany then ZIO.succeed(CompanyDetails(None, None, None))
    else
      for
        regNo <- ico.valid
        name  <- companyName.valid
        vatId <- dic.valid
      yield CompanyDetails(Some(name), Some(regNo), vatId.flatMap(NonEmptyString(_).toOption))

  private def deliveryChoice(billTo: Address): IO[FormInvalid, DeliveryOptionChoice] =
    selectedDeliv.get.flatMap {
      case None =>
        errorRef.set(Some(FieldIssue.App("checkout-delivery-required"))) *> ZIO.fail(FormInvalid(DeliveryId))
      case Some(option) if option.isPickup => ZIO.succeed(DeliveryOptionChoice.ShopPickup(option.id))
      case Some(option)                    =>
        sameShipRef.get
          .flatMap(same => if same then ZIO.succeed(billTo) else shipping.valid)
          .map(DeliveryOptionChoice.Courier(option.id, _))
    }

  /** The order as the form describes it. Fields are read as they follow on the page: the first invalid one is focused. */
  private def command: IO[FormInvalid, SubmitCheckoutCmd] =
    for
      asCompany <- companyModeRef.get
      company   <- companyDetails(asCompany)
      name      <- fullName.valid
      mail      <- email.valid
      tel       <- phone.valid
      billTo    <- billing.valid
      choice    <- deliveryChoice(billTo)
      payment   <- selectedPay.get
      code      <- promo.valid
      message   <- note.valid
      customer  <- state.currentCustomer.current
      lang      <- state.i18n.currentLanguage
    yield SubmitCheckoutCmd(
      source = source,
      customer = OrderCustomerSnapshot(
        customerId = customer.map(_.id),
        segment =
          customer.map(_.segment).getOrElse(if asCompany then CustomerSegment.Business else CustomerSegment.Individual),
        fullName = name,
        email = mail,
        phone = tel.flatMap(NonEmptyString(_).toOption),
        companyName = company.name,
        companyRegNo = company.regNo,
        vatId = company.vatId,
        language = lang
      ),
      billingAddress = billTo,
      deliveryChoice = choice,
      paymentMethod = payment,
      promoCode = code,
      customerNote = message
    )

  /** Marks every invalid field, or places the order. */
  def submitOrder: UIO[Unit] =
    errorRef.set(None) *> collapseDock *> form.submit(command) { cmd =>
      state.sessionToken.flatMap(state.client.submitCheckout(_, cmd).either).flatMap {
        case Right(placed) => confirmationRef.set(Some(placed)) *> state.onOrderPlaced(source)
        case Left(err)     =>
          report(err) *> ZIO.when(ServerIssues.promo(err).isDefined)(KitDom.focus(promo.id)).unit
      }
    }
end CheckoutSession

object CheckoutSession:

  /** What an order carries about the customer's company; empty for a private person. */
  final private case class CompanyDetails(
      name: Option[NonEmptyString],
      regNo: Option[NonEmptyString],
      vatId: Option[NonEmptyString]
  )

  /** Id of the delivery options, for focusing. */
  private[storefront] val DeliveryId = "checkout-delivery"

  /** Courier fees do not depend on the address, so a price needs none from the customer yet. */
  private val PreviewAddress = Address(
    NonEmptyString.unsafe("Preview Street 1"),
    NonEmptyString.unsafe("Prague"),
    NonEmptyString.unsafe("11000"),
    NonEmptyString.unsafe("CZ")
  )

  /** Czech numbers are checked (the server enforces the same rules), foreign ones are taken as they are. */
  private def icoRule(country: String): Rule[String, NonEmptyString] =
    if !CzechBusinessIds.isCzech(country) then DomainRules.nonEmpty
    else DomainRules.nonEmpty.to(id => Either.cond(Ico(id.value).isRight, id, FieldIssue.App("company-id-invalid-ico")))

  private def dicRule(country: String): Rule[String, Option[String]] =
    Rule.optional(Rule.text.to { id =>
      val accepted = !CzechBusinessIds.isCzech(country) || CzechBusinessIds.validateDic(id).isRight
      Either.cond(accepted, id, FieldIssue.App("company-id-invalid-dic"))
    })

  /** The storefront's registry lookup, its errors narrowed to lookup errors. */
  private def registryLookup(state: StorefrontState): CompanyLookup.Lookup = query =>
    state.sessionToken.flatMap { tok =>
      state.client.lookupCompany(tok, query).mapError {
        case StorefrontError.CompanyLookupFailure(err) => err
        case other                                     => CompanyLookupError.RegistryUnavailable(other.message)
      }
    }

  def init(state: StorefrontState, source: CheckoutSource): UIO[CheckoutSession] =
    for
      cur     <- state.currency.get
      tok     <- state.sessionToken
      options <- state.client.getCheckoutOptions(tok, source, cur, None).either.map(_.toOption)
      promo   <- source match
        case CheckoutSource.FromCart => state.cart.get.map(_.flatMap(_.appliedPromoCode).getOrElse(""))
        case _                       => ZIO.succeed("")
      session <- ZIO.succeed(new CheckoutSession(state, source, options, promo))
      _       <- ZIO.foreachDiscard(options)(o => session.applyPrefill(o.prefill))
      _       <- session.refreshPreview
    yield session
end CheckoutSession

/** A delivery address saved on the signed-in account, offered as a one-click choice at checkout. */
final case class SavedShippingAddress(address: Address, isDefault: Boolean)

/** Which shipping choice the current form state corresponds to. */
enum ShippingChoice:
  case SameAsBilling
  case Saved(index: Int)
  case Other

object ShippingChoice:
  /** Derives the active choice from the form: a saved address is active while the shipping fields still match it. */
  def of(
      sameShip: Boolean,
      saved: List[SavedShippingAddress],
      street: String,
      city: String,
      postal: String,
      country: String
  ): ShippingChoice =
    if sameShip then SameAsBilling
    else
      def norm(s: String) = s.trim
      val idx             = saved.indexWhere { s =>
        val a = s.address
        norm(street) == a.street.value && norm(city) == a.city.value &&
        norm(postal) == a.postalCode.value && norm(country).toUpperCase == a.countryCode.value.toUpperCase
      }
      if idx >= 0 then Saved(idx) else Other
