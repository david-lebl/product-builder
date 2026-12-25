package mpbuilder.ui.storefront

import kyo.*
import mpbuilder.customers.{CompanyLookupError, CzechBusinessIds, Ico, RegisteredCompany}
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.shared.form.DomainRules

/** State of one checkout (of the cart, or a quick order of a single item). It lives until the next checkout starts, so
  * the form keeps its values while the customer signs in or edits a cart line.
  */
final class CheckoutSession private (
    val source: CheckoutSource,
    val fullName: FormField[String, NonEmptyString],
    val email: FormField[String, EmailAddress],
    val phone: FormField[String, Option[String]],
    /** "Buying as a company": shows the company fields (IČO first, ARES autofill) and sends them. */
    val companyModeRef: SignalRef[Boolean],
    val companyLookup: CompanyLookup.Controller,
    val companyName: FormField[String, NonEmptyString],
    val ico: FormField[String, NonEmptyString],
    val dic: FormField[String, Option[String]],
    val billing: AddressFields,
    val sameShipRef: SignalRef[Boolean],
    val shipping: AddressFields,
    val savedShipRef: SignalRef[List[SavedShippingAddress]],
    val optionsRef: SignalRef[Option[CheckoutOptionsView]],
    val selectedDeliv: SignalRef[Option[DeliveryOptionQuote]],
    val selectedPay: SignalRef[PaymentMethod],
    val promo: FormField[String, Option[String]],
    val promoBusy: SignalRef[Boolean],
    val note: FormField[String, Option[String]],
    val previewRef: SignalRef[Option[CheckoutPreview]],
    val form: Form,
    /** An error no field explains. */
    val errorRef: SignalRef[Option[FieldIssue]],
    val confirmationRef: SignalRef[Option[CheckoutConfirmation]],
    val dockExpanded: SignalRef[Boolean],
    previewRequests: AtomicInt
):
  import CheckoutSession.CompanyDetails

  def toggleDock: Unit < Sync   = dockExpanded.updateAndGet(!_).unit
  def collapseDock: Unit < Sync = dockExpanded.set(false)

  /** Overwrites contact, billing and shipping fields with the values the account provides (blank ones stay untouched). */
  def applyPrefill(prefill: CheckoutPrefill): Unit < Sync =
    def put(field: FormField[String, ?], v: Option[String]): Unit < Sync =
      v.filter(_.trim.nonEmpty).fold(Kyo.unit: Unit < Sync)(field.load)
    val cust    = prefill.customer
    val company = cust.flatMap(_.company)
    val ship    = prefill.shippingAddresses.headOption.filterNot(prefill.billingAddress.contains)
    val default = cust.flatMap(_.defaultShippingAddress)
    for
      _ <- savedShipRef.set(prefill.shippingAddresses.map(a => SavedShippingAddress(a, default.contains(a))))
      _ <- put(fullName, cust.map(c => s"${c.contact.firstName.value} ${c.contact.lastName.value}"))
      _ <- put(email, cust.map(_.contact.email.value))
      _ <- put(phone, cust.flatMap(_.contact.phone).map(_.value))
      _ <- if company.isDefined then companyModeRef.set(true).andThen(companyLookup.reset) else Kyo.unit
      _ <- put(companyName, company.map(_.legalName.value))
      _ <- put(ico, company.map(_.registrationNumber.value))
      _ <- put(dic, company.flatMap(_.vatId).map(_.value))
      _ <- prefill.billingAddress.fold(Kyo.unit: Unit < Sync)(billing.load)
      _ <- ship.fold(Kyo.unit: Unit < Sync)(selectSavedShipping)
    yield ()

  /** One-click pick of a saved delivery address: ships separately from billing and fills the shipping fields. */
  def selectSavedShipping(a: Address): Unit < Sync = sameShipRef.set(false).andThen(shipping.load(a))

  /** Switches to a one-off shipping address typed by hand (blank fields, country kept). */
  def selectNewShipping: Unit < Sync = sameShipRef.set(false).andThen(shipping.clear)

  /** Called after the customer signs in on the checkout page: pulls the account prefill and re-prices for the account. */
  def applyAccountPrefill(state: StorefrontState): Unit < Async =
    for
      cur <- state.currency.get
      tok <- state.sessionToken
      res <- Abort.run[StorefrontError](state.client.getCheckoutOptions(tok, source, cur, None))
      _   <- res match
        case Result.Success(opts) => applyPrefill(opts.prefill)
        case _                    => Kyo.unit
      _ <- refreshPreview(state)
    yield ()

  /** Keeps the delivery / payment selections valid after the available options change (e.g. sign-in / sign-out). */
  private def reconcileSelections(opts: CheckoutOptionsView): Unit < Sync =
    for
      del <- selectedDeliv.get
      _   <- selectedDeliv.set(
        del
          .flatMap(d => opts.deliveryOptions.find(o => o.id == d.id && o.available))
          .orElse(opts.deliveryOptions.find(_.available))
      )
      pay <- selectedPay.get
      _   <-
        if opts.paymentOptions.exists(o => o.method == pay && o.available) then Kyo.unit
        else opts.paymentOptions.find(_.available).map(o => selectedPay.set(o.method)).getOrElse(Kyo.unit)
    yield ()

  private def promoCode: Option[String] < Sync = promo.raw.get.map(s => Option(s.trim).filter(_.nonEmpty))

  /** Re-prices the order for the current selections. When several run at once, only the latest one shows its result. */
  def refreshPreview(state: StorefrontState): Unit < Async =
    previewRequests.incrementAndGet.map { request =>
      def ifLatest(action: => Unit < Sync): Unit < Sync =
        previewRequests.get.map(latest => if latest == request then action else Kyo.unit)
      for
        cur     <- state.currency.get
        tok     <- state.sessionToken
        code    <- promoCode
        optsRes <- Abort.run[StorefrontError](state.client.getCheckoutOptions(tok, source, cur, code))
        _       <- optsRes.toMaybe.toOption match
          case Some(o) => ifLatest(optionsRef.set(Some(o)).andThen(reconcileSelections(o)))
          case None    => Kyo.unit
        delivery <- selectedDeliv.get
        choice = delivery.map { opt =>
          if opt.isPickup then DeliveryOptionChoice.ShopPickup(opt.id)
          else DeliveryOptionChoice.Courier(opt.id, CheckoutSession.PreviewAddress)
        }
        prevRes <- Abort.run[StorefrontError](state.client.previewCheckout(tok, source, cur, choice, code))
        _       <- prevRes match
          case Result.Success(prev) => ifLatest(previewRef.set(Some(prev)).andThen(errorRef.set(None)))
          case Result.Failure(err)  => ifLatest(report(err))
          case _                    => Kyo.unit
      yield ()
    }

  /** Applies the typed promo code. Cart checkouts also persist it on the cart (or remove it when the field is
    * cleared) so the cart drawer stays in sync; quick checkouts only use it as a per-order override.
    */
  def applyPromo(state: StorefrontState): Unit < Async =
    val apply: Unit < Async = source match
      case CheckoutSource.FromCart =>
        promoCode.map {
          case None       => state.removeCartPromo.andThen(refreshPreview(state))
          case Some(code) =>
            state.applyCartPromo(code).map {
              case Some(issue) => promo.fail(issue)
              case None        => refreshPreview(state)
            }
        }
      case _ => refreshPreview(state)
    promoBusy.set(true).andThen(Sync.ensure(promoBusy.set(false))(apply))

  /** Shows a server error at the field it is about, else in the alert. */
  private def report(error: StorefrontError): Unit < Sync =
    ServerIssues.promo(error) match
      case Some(issue) => promo.fail(issue)
      case None        => errorRef.set(Some(ServerIssues.general(error)))

  /** What an order carries about the customer's company; nothing for a private person. */
  private def companyDetails: CompanyDetails < (Sync & Abort[FormInvalid]) =
    companyModeRef.get.map { asCompany =>
      if asCompany then
        for
          regNo <- ico.valid
          name  <- companyName.valid
          vat   <- dic.valid
        yield CompanyDetails(Some(name), Some(regNo), vat.flatMap(NonEmptyString(_).toOption))
      else CompanyDetails(None, None, None)
    }

  private def deliveryChoice(billAddr: Address): DeliveryOptionChoice < (Sync & Abort[FormInvalid]) =
    selectedDeliv.get.map {
      case None =>
        errorRef
          .set(Some(FieldIssue.App("checkout-delivery-required")))
          .andThen(Abort.fail(FormInvalid(CheckoutSession.DeliveryId)))
      case Some(opt) if opt.isPickup => DeliveryOptionChoice.ShopPickup(opt.id)
      case Some(opt)                 =>
        sameShipRef.get
          .map(same => if same then billAddr else shipping.valid)
          .map(DeliveryOptionChoice.Courier(opt.id, _))
    }

  /** The order as the form describes it. Fields are read as they follow on the page: the first invalid one is focused. */
  private def command(state: StorefrontState): SubmitCheckoutCmd < (Async & Abort[FormInvalid]) =
    for
      asCompany <- companyModeRef.get
      company   <- companyDetails
      name      <- fullName.valid
      mail      <- email.valid
      tel       <- phone.valid
      billAddr  <- billing.valid
      choice    <- deliveryChoice(billAddr)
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
      billingAddress = billAddr,
      deliveryChoice = choice,
      paymentMethod = payment,
      promoCode = code,
      customerNote = message
    )

  /** Marks every invalid field, or places the order in the background. */
  def submitOrder(state: StorefrontState): Unit < Async =
    errorRef.set(None).andThen(collapseDock).andThen {
      form.submit(command(state)) { cmd =>
        state.sessionToken.map(tok => Abort.run[StorefrontError](state.client.submitCheckout(tok, cmd))).map {
          case Result.Success(conf) => confirmationRef.set(Some(conf)).andThen(state.onOrderPlaced(source))
          case Result.Failure(err)  =>
            report(err).andThen(if ServerIssues.promo(err).isDefined then KitDom.focus(promo.id) else Kyo.unit)
          case Result.Panic(_) => errorRef.set(Some(FieldIssue.App("checkout-failed")))
        }
      }
    }
end CheckoutSession

/** A delivery address saved on the signed-in account, offered as a one-click choice at checkout. */
final case class SavedShippingAddress(address: Address, isDefault: Boolean)

/** Which shipping choice the current form state corresponds to. */
enum ShippingChoice derives CanEqual:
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

object CheckoutSession:

  /** What an order carries about the customer's company; empty for a private person. */
  final private[storefront] case class CompanyDetails(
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
    else
      DomainRules.nonEmpty.to { id =>
        if Ico(id.value).isLeft then Result.fail(FieldIssue.App("company-id-invalid-ico")) else Result.succeed(id)
      }

  private def dicRule(country: String): Rule[String, Option[String]] =
    Rule.optional(Rule.text.to { id =>
      if CzechBusinessIds.isCzech(country) && CzechBusinessIds.validateDic(id).isLeft then
        Result.fail(FieldIssue.App("company-id-invalid-dic"))
      else Result.succeed(id)
    })

  /** The storefront's registry lookup, its errors narrowed to lookup errors. */
  private def registryLookup(state: StorefrontState): CompanyLookup.Lookup = query =>
    state.sessionToken.map { tok =>
      state.client.lookupCompany(tok, query).mapAbort {
        case StorefrontError.CompanyLookupFailure(err) => err
        case other                                     => CompanyLookupError.RegistryUnavailable(other.message)
      }
    }

  def init(state: StorefrontState, source: CheckoutSource): CheckoutSession < Async =
    for
      cur            <- state.currency.get
      tok            <- state.sessionToken
      initialOptsRes <- Abort.run[StorefrontError](state.client.getCheckoutOptions(tok, source, cur, None))
      initOpts = initialOptsRes.toMaybe.toOption
      cartPromo <- source match
        case CheckoutSource.FromCart => state.cart.get.map(_.flatMap(_.appliedPromoCode).getOrElse(""))
        case _                       => Kyo.lift("")

      companyMode   <- Signal.initRef(false)
      sameShip      <- Signal.initRef(true)
      savedShip     <- Signal.initRef[List[SavedShippingAddress]](Nil)
      options       <- Signal.initRef[Option[CheckoutOptionsView]](initOpts)
      selectedDeliv <- Signal.initRef(initOpts.flatMap(_.deliveryOptions.find(_.available)))
      selectedPay   <- Signal.initRef(
        initOpts.flatMap(_.paymentOptions.find(_.available)).map(_.method).getOrElse(PaymentMethod.BankTransferQR)
      )

      fullName    <- FormField.text("checkout-name", DomainRules.nonEmpty)
      email       <- FormField.text("checkout-email", DomainRules.email)
      phone       <- FormField.text("checkout-phone", Rule.optional(Rule.phone))
      billing     <- AddressFields.init("checkout-bill")
      companyName <- FormField.text("checkout-company", DomainRules.nonEmpty, active = companyMode)
      ico         <- FormField.dynamic("checkout-ico", "", billing.country.raw.map(icoRule), companyMode)
      dic         <- FormField.dynamic("checkout-dic", "", billing.country.raw.map(dicRule), companyMode)
      shipping    <- AddressFields.init(
        "checkout-ship",
        active = selectedDeliv.combineLatest(sameShip).map((opt, same) => opt.exists(!_.isPickup) && !same)
      )
      promo <- FormField.text("checkout-promo", Rule.optional(Rule.text), cartPromo)
      note  <- FormField.text("checkout-note", Rule.optional(Rule.text))
      form  <- Form.init(state.loaders)(
        (Seq(ico, companyName, dic, fullName, email, phone) ++ billing.all ++ shipping.all ++ Seq(promo, note))*
      )

      // A registry hit fills the company and its registered seat as the billing address (all still editable).
      companyLookup <- CompanyLookup.Controller.over(ico, state.loaders)(
        registryLookup(state),
        (c: RegisteredCompany) =>
          for
            _ <- ico.load(c.registrationNumber.value)
            _ <- companyName.load(c.legalName.value)
            _ <- dic.load(c.vatId.map(_.value).getOrElse(""))
            _ <- c.address.fold(Kyo.unit: Unit < Sync)(billing.load)
          yield ()
      )

      preview      <- Signal.initRef[Option[CheckoutPreview]](None)
      promoBusy    <- Signal.initRef(false)
      error        <- Signal.initRef[Option[FieldIssue]](None)
      confirmation <- Signal.initRef[Option[CheckoutConfirmation]](None)
      dockExpanded <- Signal.initRef(false)
      requests     <- AtomicInt.init(0)

      session = new CheckoutSession(
        source,
        fullName,
        email,
        phone,
        companyMode,
        companyLookup,
        companyName,
        ico,
        dic,
        billing,
        sameShip,
        shipping,
        savedShip,
        options,
        selectedDeliv,
        selectedPay,
        promo,
        promoBusy,
        note,
        preview,
        form,
        error,
        confirmation,
        dockExpanded,
        requests
      )
      _ <- initOpts.fold(Kyo.unit: Unit < Sync)(o => session.applyPrefill(o.prefill))
      _ <- session.refreshPreview(state)
    yield session
end CheckoutSession
