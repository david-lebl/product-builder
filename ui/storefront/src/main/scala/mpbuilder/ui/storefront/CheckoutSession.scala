package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.Signal
import mpbuilder.customers.{CompanyLookupError, CzechBusinessIds, RegisteredCompany}
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form, Rule}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.shared.form.DomainRules
import zio.*

/** The state of one checkout (from the cart or a quick single-item order): its form, the available delivery and
  * payment options, the live price preview and, in the end, the confirmation. It outlives the page, so a shopper who
  * leaves to edit a cart line finds everything as they left it.
  */
final class CheckoutSession(
    val source: CheckoutSource,
    lookup: CompanyLookup.Lookup,
    initialOptions: Option[CheckoutOptionsView],
    initialPromo: String
):

  // ── Contact & billing ──────────────────────────────────────────────────────

  val fullName: Field[String, NonEmptyString] = Field("checkout-full-name", "", DomainRules.nonEmpty)
  val email: Field[String, EmailAddress]      = Field("checkout-email", "", DomainRules.email)

  /** Optional; stored as typed. */
  val phone: Field[String, Option[NonEmptyString]] = Field("checkout-phone", "", DomainRules.nonEmpty.optional)

  val billing: AddressFields = AddressFields("checkout-billing")

  /** "Buying as a company": shows the company block (IČO first, ARES autofill) and sends its fields. */
  val companyMode: VarRef[Boolean] = VarRef(false)

  val companyName: Field[String, NonEmptyString] = Field("checkout-company", "", DomainRules.nonEmpty)

  /** Czech ids are checked for companies billed in the Czech Republic only; the server applies the same rule. */
  private val czechBilling: Signal[Boolean] = billing.country.raw.mapDistinct(CzechBusinessIds.isCzech)

  val ico: Field[String, NonEmptyString] =
    val czech = DomainRules.ico.map(id => NonEmptyString.unsafe(id.value))
    Field.dynamic("checkout-ico", VarRef(""), czechBilling.map(if _ then czech else DomainRules.nonEmpty))

  val dic: Field[String, Option[NonEmptyString]] =
    val czech   = DomainRules.dic.map(NonEmptyString.unsafe).optional
    val foreign = DomainRules.nonEmpty.optional
    Field.dynamic("checkout-dic", VarRef(""), czechBilling.map(if _ then czech else foreign))

  /** A registry hit fills the company and its registered seat as the billing address (all still editable). */
  val companyLookup: CompanyLookup.Controller =
    CompanyLookup.Controller.over(
      ico.raw,
      lookup,
      (company: RegisteredCompany) =>
        // The query may have been a DIČ.
        ico.set(company.registrationNumber.value) *>
          companyName.set(company.legalName.value) *>
          dic.set(company.vatId.fold("")(_.value)) *>
          ZIO.foreachDiscard(company.address)(billing.fill)
    )

  // ── Delivery, payment, promo & note ────────────────────────────────────────

  val options: VarRef[Option[CheckoutOptionsView]] = VarRef(initialOptions)

  val delivery: Field[Option[DeliveryOptionQuote], DeliveryOptionQuote] =
    Field("checkout-delivery", initialOptions.flatMap(_.deliveryOptions.find(_.available)), Rule.chosen)

  val sameShipping: VarRef[Boolean]                     = VarRef(true)
  val savedShipping: VarRef[List[SavedShippingAddress]] = VarRef(Nil)
  val shipping: AddressFields                           = AddressFields("checkout-shipping")

  /** A courier delivers to an address other than the billing one. */
  val shipsElsewhere: Signal[Boolean] =
    delivery.raw.signal
      .combineWithFn(sameShipping.signal)((option, same) => option.exists(!_.isPickup) && !same)
      .distinct

  val payment: VarRef[PaymentMethod] =
    VarRef(
      initialOptions.flatMap(_.paymentOptions.find(_.available)).fold(PaymentMethod.BankTransferQR)(_.method)
    )

  val promo: Field[String, String] = Field.text("checkout-promo", initialPromo)
  val note: Field[String, String]  = Field.text("checkout-note")

  // ── Pricing & outcome ──────────────────────────────────────────────────────

  val preview: VarRef[Option[CheckoutPreview]]           = VarRef(None)
  val confirmation: VarRef[Option[CheckoutConfirmation]] = VarRef(None)
  val dockExpanded: VarRef[Boolean]                      = VarRef(false)

  /** Why the server refused the last preview or order, unless it is about a single field. */
  private val serverIssue: VarRef[Option[FieldIssue]] = VarRef(None)

  private def applicable(company: Boolean, elsewhere: Boolean): Seq[Field[?, ?]] =
    (if company then Seq(ico, companyName, dic) else Nil) ++
      Seq(fullName, email, phone) ++ billing.fields ++
      Seq(delivery) ++ (if elsewhere then shipping.fields else Nil)

  private val form: Form = Form.dynamic(applicable(companyMode.now(), shipsElsewhere.unsafeCurrent))

  private val complete: Signal[Boolean] =
    companyMode.signal
      .combineWithFn(shipsElsewhere)(applicable)
      .flatMapSwitch(fields => Signal.combineSeq(fields.map(_.isValid)).map(_.forall(identity)))
      .distinct

  /** The order is being placed. */
  val placing: Signal[Boolean] = form.busy

  /** The issue of the checkout as a whole; "complete the required fields" goes away once they are. */
  val issue: Signal[Option[FieldIssue]] =
    form.issue
      .combineWithFn(complete, serverIssue.signal)((missing, done, refused) =>
        missing.filterNot(_ => done).orElse(refused)
      )
      .distinct

  def toggleDock: UIO[Unit]   = dockExpanded.update(!_)
  def collapseDock: UIO[Unit] = dockExpanded.set(false)

  /** Fills contact, billing and shipping with what the account provides (nothing it lacks is cleared). */
  def applyPrefill(prefill: CheckoutPrefill): UIO[Unit] =
    val default = prefill.customer.flatMap(_.defaultShippingAddress)
    for
      _ <- savedShipping.set(prefill.shippingAddresses.map(a => SavedShippingAddress(a, default.contains(a))))
      _ <- ZIO.foreachDiscard(prefill.customer) { customer =>
        val contact = customer.contact
        fullName.set(s"${contact.firstName.value} ${contact.lastName.value}") *>
          email.set(contact.email.value) *>
          ZIO.foreachDiscard(contact.phone)(p => phone.set(p.value)) *>
          ZIO.foreachDiscard(customer.company) { company =>
            companyMode.set(true) *>
              companyName.set(company.legalName.value) *>
              ico.set(company.registrationNumber.value) *>
              ZIO.foreachDiscard(company.vatId)(id => dic.set(id.value))
          }
      }
      _ <- ZIO.foreachDiscard(prefill.billingAddress)(billing.fill)
      _ <- ZIO.foreachDiscard(prefill.shippingAddresses.headOption.filterNot(prefill.billingAddress.contains))(
        selectSavedShipping
      )
    yield ()

  /** One-click pick of a saved delivery address: ships separately from billing and fills the shipping fields. */
  def selectSavedShipping(address: Address): UIO[Unit] = sameShipping.set(false) *> shipping.fill(address)

  /** Switches to a one-off shipping address typed by hand (blank fields, country kept). */
  def selectNewShipping: UIO[Unit] = sameShipping.set(false) *> shipping.clear

  /** Called after the customer signs in on the checkout page: pulls the account prefill and re-prices for the account. */
  def applyAccountPrefill(state: StorefrontState): UIO[Unit] =
    for
      currency <- state.currency.get
      token    <- state.sessionToken
      fetched  <- state.client.getCheckoutOptions(token, source, currency, None).option
      _        <- ZIO.foreachDiscard(fetched)(options => applyPrefill(options.prefill))
      _        <- refreshPreview(state)
    yield ()

  /** Keeps the delivery / payment selections valid after the available options change (e.g. sign-in / sign-out). */
  private def reconcileSelections(available: CheckoutOptionsView): UIO[Unit] =
    val deliveries = available.deliveryOptions.filter(_.available)
    val payments   = available.paymentOptions.filter(_.available).map(_.method)
    for
      chosen <- delivery.raw.get
      _      <- delivery.set(chosen.flatMap(c => deliveries.find(_.id == c.id)).orElse(deliveries.headOption))
      _      <- payment.update(current =>
        if payments.contains(current) then current else payments.headOption.getOrElse(current)
      )
    yield ()

  private def promoCode: Option[String] = promo.raw.now().trim match
    case ""   => None
    case code => Some(code)

  /** Re-prices the order for the current options, delivery and promo code. */
  def refreshPreview(state: StorefrontState): UIO[Unit] =
    for
      currency <- state.currency.get
      token    <- state.sessionToken
      code     <- ZIO.succeed(promoCode)
      fetched  <- state.client.getCheckoutOptions(token, source, currency, code).option
      _      <- ZIO.foreachDiscard(fetched)(available => options.set(Some(available)) *> reconcileSelections(available))
      chosen <- delivery.raw.get
      choice = chosen.map { option =>
        if option.isPickup then DeliveryOptionChoice.ShopPickup(option.id)
        else DeliveryOptionChoice.Courier(option.id, CheckoutSession.PreviewAddress)
      }
      priced <- state.client.previewCheckout(token, source, currency, choice, code).either
      _      <- priced match
        case Right(prices) => preview.set(Some(prices)) *> serverIssue.set(None)
        case Left(error)   => refuse(error)
    yield ()

  /** Applies the typed promo code. Cart checkouts also persist it on the cart (or remove it when the field is
    * cleared) so the cart drawer stays in sync; quick checkouts only use it as a per-order override.
    */
  def applyPromo(state: StorefrontState): UIO[Unit] =
    val onCart = source match
      case CheckoutSource.FromCart => ZIO.suspendSucceed(promoCode.fold(state.removeCartPromo)(state.applyCartPromo))
      case _                       => ZIO.unit
    onCart *> refreshPreview(state)

  /** Places the order, or shows what is missing. */
  def submitOrder(state: StorefrontState): UIO[Unit] =
    for
      _    <- collapseDock
      _    <- form.submit(command(state))(place(state, _))
      done <- complete.current
      _    <- form.reject(FieldIssue.App("checkout-validation-error")).unless(done)
    yield ()

  private def command(state: StorefrontState): Either[FieldIssue, SubmitCheckoutCmd] =
    val company  = companyMode.now()
    val customer = state.currentCustomer.now()
    for
      name        <- fullName.result
      mail        <- email.result
      tel         <- phone.result
      billAddress <- billing.result
      option      <- delivery.result
      choice      <-
        if option.isPickup then Right(DeliveryOptionChoice.ShopPickup(option.id))
        else
          (if sameShipping.now() then Right(billAddress) else shipping.result)
            .map(DeliveryOptionChoice.Courier(option.id, _))
      legalName <- if company then companyName.result.map(Some(_)) else Right(None)
      regNo     <- if company then ico.result.map(Some(_)) else Right(None)
      vatId     <- if company then dic.result else Right(None)
      remark    <- note.result
    yield SubmitCheckoutCmd(
      source = source,
      customer = OrderCustomerSnapshot(
        customerId = customer.map(_.id),
        segment = customer
          .map(_.segment)
          .getOrElse(if company then CustomerSegment.Business else CustomerSegment.Individual),
        fullName = name,
        email = mail,
        phone = tel,
        companyName = legalName,
        companyRegNo = regNo,
        vatId = vatId,
        language = state.i18n.language.now()
      ),
      billingAddress = billAddress,
      deliveryChoice = choice,
      paymentMethod = payment.now(),
      promoCode = promoCode,
      customerNote = Option.when(remark.nonEmpty)(remark)
    )

  private def place(state: StorefrontState, cmd: SubmitCheckoutCmd): UIO[Unit] =
    serverIssue.set(None) *>
      state.sessionToken.flatMap(state.client.submitCheckout(_, cmd).either).flatMap {
        case Right(placed) => confirmation.set(Some(placed)) *> state.onOrderPlaced(source)
        case Left(error)   => refuse(error) *> promo.focus.when(StorefrontIssues.isPromo(error)).unit
      }

  private def refuse(error: StorefrontError): UIO[Unit] =
    val issue = StorefrontIssues.of(error)
    if StorefrontIssues.isPromo(error) then promo.reject(issue) else serverIssue.set(Some(issue))

object CheckoutSession:

  /** Delivery is priced per option, not per address; previews need one before the shopper typed theirs. */
  private val PreviewAddress: Address = Address(
    NonEmptyString.unsafe("Preview Street 1"),
    NonEmptyString.unsafe("Prague"),
    NonEmptyString.unsafe("11000"),
    NonEmptyString.unsafe("CZ")
  )

  /** The storefront's registry lookup, its errors narrowed to lookup errors. */
  def registryLookup(state: StorefrontState): CompanyLookup.Lookup = query =>
    state.sessionToken.flatMap { tok =>
      state.client.lookupCompany(tok, query).mapError {
        case StorefrontError.CompanyLookupFailure(err) => err
        case other                                     => CompanyLookupError.RegistryUnavailable(other.message)
      }
    }

  def init(state: StorefrontState, source: CheckoutSource): UIO[CheckoutSession] =
    for
      currency <- state.currency.get
      token    <- state.sessionToken
      options  <- state.client.getCheckoutOptions(token, source, currency, None).option
      promo    <- source match
        case CheckoutSource.FromCart => state.cart.get.map(_.flatMap(_.appliedPromoCode).getOrElse(""))
        case _                       => ZIO.succeed("")
      session = CheckoutSession(source, registryLookup(state), options, promo)
      _ <- ZIO.foreachDiscard(options)(o => session.applyPrefill(o.prefill))
      _ <- session.refreshPreview(state)
    yield session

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
