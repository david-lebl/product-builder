package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.customers.{CompanyLookupError, CzechBusinessIds, Ico, RegisteredCompany}
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Controls, Icons}
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.QrCodeVisual
import mpbuilder.ui.configurator.CartLineReturn
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Effectfully initialized reactive state for a single Checkout session (FromCart or QuickSingleLine). */
final class CheckoutSession(
    val source: CheckoutSource,
    val fullNameRef: Ref[String],
    val emailRef: Ref[String],
    val phoneRef: Ref[String],
    /** "Buying as a company": shows the company block (IČO first, ARES autofill) and sends its fields. */
    val companyModeRef: Ref[Boolean],
    val companyLookup: CompanyLookup.Controller,
    val companyRef: Ref[String],
    val icoRef: Ref[String],
    val dicRef: Ref[String],
    val billStreetRef: Ref[String],
    val billCityRef: Ref[String],
    val billPostalRef: Ref[String],
    val billCountryRef: Ref[String],
    val sameShipRef: Ref[Boolean],
    val shipStreetRef: Ref[String],
    val shipCityRef: Ref[String],
    val shipPostalRef: Ref[String],
    val shipCountryRef: Ref[String],
    val savedShipRef: Ref[List[SavedShippingAddress]],
    val optionsRef: Ref[Option[CheckoutOptionsView]],
    val selectedDeliv: Ref[Option[DeliveryOptionQuote]],
    val selectedPay: Ref[PaymentMethod],
    val promoOverride: Ref[String],
    val noteRef: Ref[String],
    val previewRef: Ref[Option[CheckoutPreview]],
    val errorRef: Ref[Option[String]],
    val submittingRef: Ref[Boolean],
    val confirmationRef: Ref[Option[CheckoutConfirmation]],
    val dockExpanded: Ref[Boolean]
):

  def toggleDock: IO[Unit]   = dockExpanded.updateAndGet(!_).void
  def collapseDock: IO[Unit] = dockExpanded.set(false)

  private def buildAddress(st: String, ci: String, po: String, co: String): Either[String, Address] =
    for
      s <- NonEmptyString(st.trim).toEither.left.map(_.mkString(", "))
      c <- NonEmptyString(ci.trim).toEither.left.map(_.mkString(", "))
      p <- NonEmptyString(po.trim).toEither.left.map(_.mkString(", "))
      k <- NonEmptyString(co.trim.toUpperCase).toEither.left.map(_.mkString(", "))
    yield Address(s, c, p, k)

  private def buildDeliveryChoice(opt: DeliveryOptionQuote): IO[Either[String, DeliveryOptionChoice]] =
    if opt.isPickup then IO.pure(Right(DeliveryOptionChoice.ShopPickup(opt.id)))
    else
      for
        same       <- sameShipRef.get
        addrEither <-
          if same then
            for
              s <- billStreetRef.get
              c <- billCityRef.get
              p <- billPostalRef.get
              k <- billCountryRef.get
            yield buildAddress(s, c, p, k)
          else
            for
              s <- shipStreetRef.get
              c <- shipCityRef.get
              p <- shipPostalRef.get
              k <- shipCountryRef.get
            yield buildAddress(s, c, p, k)
      yield addrEither.map(addr => DeliveryOptionChoice.Courier(opt.id, addr))

  /** Overwrites contact, billing and shipping fields with the values the account provides (blank fields stay untouched). */
  def applyPrefill(prefill: CheckoutPrefill): IO[Unit] =
    def put(ref: Ref[String], v: Option[String]): IO[Unit] =
      v.filter(_.trim.nonEmpty).map(ref.set).getOrElse(IO.unit)
    val cust    = prefill.customer
    val bill    = prefill.billingAddress
    val ship    = prefill.shippingAddresses.headOption.filterNot(a => bill.contains(a))
    val default = cust.flatMap(_.defaultShippingAddress)
    for
      _ <- savedShipRef.set(prefill.shippingAddresses.map(a => SavedShippingAddress(a, default.contains(a))))
      _ <- put(fullNameRef, cust.map(c => s"${c.contact.firstName.value} ${c.contact.lastName.value}"))
      _ <- put(emailRef, cust.map(_.contact.email.value))
      _ <- put(phoneRef, cust.flatMap(_.contact.phone).map(_.value))
      _ <- cust.flatMap(_.company).toList.traverse_(_ => companyModeRef.set(true))
      _ <- put(companyRef, cust.flatMap(_.company).map(_.legalName.value))
      _ <- put(icoRef, cust.flatMap(_.company).map(_.registrationNumber.value))
      _ <- put(dicRef, cust.flatMap(_.company).flatMap(_.vatId).map(_.value))
      _ <- put(billStreetRef, bill.map(_.street.value))
      _ <- put(billCityRef, bill.map(_.city.value))
      _ <- put(billPostalRef, bill.map(_.postalCode.value))
      _ <- put(billCountryRef, bill.map(_.countryCode.value))
      _ <- ship match
        case Some(a) => selectSavedShipping(a)
        case None    => IO.unit
    yield ()

  /** One-click pick of a saved delivery address: ships separately from billing and fills the shipping fields. */
  def selectSavedShipping(a: Address): IO[Unit] =
    for
      _ <- sameShipRef.set(false)
      _ <- shipStreetRef.set(a.street.value)
      _ <- shipCityRef.set(a.city.value)
      _ <- shipPostalRef.set(a.postalCode.value)
      _ <- shipCountryRef.set(a.countryCode.value)
    yield ()

  /** Switches to a one-off shipping address typed by hand (blank fields, country kept). */
  def selectNewShipping: IO[Unit] =
    for
      _ <- sameShipRef.set(false)
      _ <- shipStreetRef.set("")
      _ <- shipCityRef.set("")
      _ <- shipPostalRef.set("")
    yield ()

  /** Called after the customer signs in on the checkout page: pulls the account prefill and re-prices for the account. */
  def applyAccountPrefill(state: StorefrontState): IO[Unit] =
    for
      cur <- state.currency.get
      tok <- state.sessionToken
      res <- state.client.getCheckoutOptions(tok, source, cur, None).value.attempt
      _   <- res match
        case Right(Right(opts)) => applyPrefill(opts.prefill)
        case _                  => IO.unit
      _ <- refreshPreview(state)
    yield ()

  /** Keeps the delivery / payment selections valid after the available options change (e.g. sign-in / sign-out). */
  private def reconcileSelections(opts: CheckoutOptionsView): IO[Unit] =
    for
      del <- selectedDeliv.get
      _   <- selectedDeliv.set(
        del
          .flatMap(d => opts.deliveryOptions.find(o => o.id == d.id && o.available))
          .orElse(opts.deliveryOptions.find(_.available))
      )
      pay <- selectedPay.get
      _   <-
        if opts.paymentOptions.exists(o => o.method == pay && o.available) then IO.unit
        else opts.paymentOptions.find(_.available).map(o => selectedPay.set(o.method)).getOrElse(IO.unit)
    yield ()

  def refreshPreview(state: StorefrontState): IO[Unit] =
    for
      cNow    <- state.currency.get
      tNow    <- state.sessionToken
      promo   <- promoOverride.get.map(s => Option(s.trim).filter(_.nonEmpty))
      optsRes <- state.client.getCheckoutOptions(tNow, source, cNow, promo).value.attempt
      _       <- optsRes.toOption.flatMap(_.toOption) match
        case Some(o) => optionsRef.set(Some(o)).flatMap(_ => reconcileSelections(o))
        case None    => IO.unit
      delOpt <- selectedDeliv.get
      choiceOpt = delOpt.map { opt =>
        if opt.isPickup then DeliveryOptionChoice.ShopPickup(opt.id)
        else
          DeliveryOptionChoice.Courier(
            opt.id,
            Address(
              NonEmptyString.unsafe("Preview Street 1"),
              NonEmptyString.unsafe("Prague"),
              NonEmptyString.unsafe("11000"),
              NonEmptyString.unsafe("CZ")
            )
          )
      }
      prevRes <- state.client.previewCheckout(tNow, source, cNow, choiceOpt, promo).value.attempt
      _       <- prevRes match
        case Right(Right(prev)) => previewRef.set(Some(prev)) *> errorRef.set(None)
        case Right(Left(err))   => errorRef.set(Some(err.message))
        case Left(_)            => IO.unit
    yield ()

  /** Applies the typed promo code. Cart checkouts also persist it on the cart (or remove it when the field is
    * cleared) so the cart drawer stays in sync; quick checkouts only use it as a per-order override.
    */
  def applyPromo(state: StorefrontState): IO[Unit] =
    source match
      case CheckoutSource.FromCart =>
        for
          code <- promoOverride.get.map(_.trim)
          _    <- if code.isEmpty then state.removeCartPromo else state.applyCartPromo(code)
          _    <- refreshPreview(state)
        yield ()
      case _ => refreshPreview(state)

  def submitOrder(state: StorefrontState): IO[Unit] =
    for
      _    <- errorRef.set(None)
      _    <- submittingRef.set(true)
      fn   <- fullNameRef.get
      em   <- emailRef.get
      ph   <- phoneRef.get
      biz  <- companyModeRef.get
      co   <- companyRef.get.map(v => if biz then v else "")
      ico  <- icoRef.get.map(v => if biz then v else "")
      dic  <- dicRef.get.map(v => if biz then v else "")
      bs   <- billStreetRef.get
      bc   <- billCityRef.get
      bp   <- billPostalRef.get
      bk   <- billCountryRef.get
      delO <- selectedDeliv.get
      payM <- selectedPay.get
      pr   <- promoOverride.get.map(s => Option(s.trim).filter(_.nonEmpty))
      nt   <- noteRef.get.map(s => Option(s.trim).filter(_.nonEmpty))
      cust <- state.currentCustomer.current
      tok  <- state.sessionToken
      lang <- state.i18n.currentLanguage

      valErrMsg <- state.i18n.now("checkout-validation-error")
      icoErrMsg <- state.i18n.now("company-id-invalid-ico")
      dicErrMsg <- state.i18n.now("company-id-invalid-dic")
      czech      = CzechBusinessIds.isCzech(bk)
      companyErr = CheckoutSession.companyError(biz, co, ico, dic, czech).map {
        case CheckoutSession.CompanyFieldError.Missing    => valErrMsg
        case CheckoutSession.CompanyFieldError.InvalidIco => icoErrMsg
        case CheckoutSession.CompanyFieldError.InvalidDic => dicErrMsg
      }

      validated: Either[String, (OrderCustomerSnapshot, Address, DeliveryOptionChoice)] <-
        (for
          fullName <- NonEmptyString(fn.trim).toEither.left.map(_ => valErrMsg)
          email    <- EmailAddress(em.trim).toEither.left.map(_ => valErrMsg)
          billAddr <- buildAddress(bs, bc, bp, bk).left.map(_ => valErrMsg)
          delOpt   <- delO.toRight(valErrMsg)
          _        <- companyErr.toLeft(())
        yield (fullName, email, billAddr, delOpt)) match
          case Left(msg)                                  => IO.pure(Left(msg))
          case Right((fullName, email, billAddr, delOpt)) =>
            buildDeliveryChoice(delOpt).map {
              case Left(_)       => Left(valErrMsg)
              case Right(choice) =>
                val snap = OrderCustomerSnapshot(
                  customerId = cust.map(_.id),
                  segment = cust
                    .map(_.segment)
                    .getOrElse(
                      if biz then CustomerSegment.Business else CustomerSegment.Individual
                    ),
                  fullName = fullName,
                  email = email,
                  phone = NonEmptyString(ph.trim).toOption,
                  companyName = NonEmptyString(co.trim).toOption,
                  companyRegNo = NonEmptyString(ico.trim).toOption,
                  vatId = NonEmptyString(dic.trim).toOption,
                  language = lang
                )
                Right((snap, billAddr, choice))
            }

      _ <- validated match
        case Left(msg)                       => errorRef.set(Some(msg)).flatMap(_ => collapseDock)
        case Right((snap, billAddr, choice)) =>
          val cmd = SubmitCheckoutCmd(
            source = source,
            customer = snap,
            billingAddress = billAddr,
            deliveryChoice = choice,
            paymentMethod = payM,
            promoCode = pr,
            customerNote = nt
          )
          state.client.submitCheckout(tok, cmd).value.attempt.flatMap {
            case Right(Right(conf)) =>
              for
                _ <- collapseDock
                _ <- confirmationRef.set(Some(conf))
                _ <- state.onOrderPlaced(source)
              yield ()
            case Right(Left(err)) => errorRef.set(Some(err.message)).flatMap(_ => collapseDock)
            case Left(ex)         =>
              errorRef.set(Some(Option(ex.getMessage).getOrElse("Checkout failed"))).flatMap(_ => collapseDock)
          }
      _ <- submittingRef.set(false)
    yield ()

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

object CheckoutSession:

  enum CompanyFieldError:
    case Missing, InvalidIco, InvalidDic

  /** Company-mode checks run before submit (the server enforces the same IČO / DIČ rules). */
  def companyError(
      companyMode: Boolean,
      name: String,
      ico: String,
      dic: String,
      czech: Boolean
  ): Option[CompanyFieldError] =
    if !companyMode then None
    else if name.trim.isEmpty || ico.trim.isEmpty then Some(CompanyFieldError.Missing)
    else if czech && Ico(ico).isLeft then Some(CompanyFieldError.InvalidIco)
    else if czech && dic.trim.nonEmpty && CzechBusinessIds.validateDic(dic).isLeft then
      Some(CompanyFieldError.InvalidDic)
    else None

  /** The storefront's registry lookup, its errors narrowed to lookup errors. */
  def registryLookup(state: StorefrontState): CompanyLookup.Lookup = query =>
    EitherT.liftF(state.sessionToken).flatMap { tok =>
      state.client.lookupCompany(tok, query).leftMap {
        case StorefrontError.CompanyLookupFailure(err) => err
        case other                                     => CompanyLookupError.RegistryUnavailable(other.message)
      }
    }

  def init(state: StorefrontState, source: CheckoutSource): IO[CheckoutSession] =
    for
      cur            <- state.currency.get
      tok            <- state.sessionToken
      initialOptsRes <- state.client.getCheckoutOptions(tok, source, cur, None).value.attempt
      initOpts     = initialOptsRes.toOption.flatMap(_.toOption)
      initDelivOpt = initOpts.flatMap(_.deliveryOptions.find(_.available))
      initPayOpt   = initOpts
        .flatMap(_.paymentOptions.find(_.available))
        .map(_.method)
        .getOrElse(PaymentMethod.BankTransferQR)

      fullNameRef    <- Ref.init("")
      emailRef       <- Ref.init("")
      phoneRef       <- Ref.init("")
      companyModeRef <- Ref.init(false)
      companyRef     <- Ref.init("")
      icoRef         <- Ref.init("")
      dicRef         <- Ref.init("")
      billStreetRef  <- Ref.init("")
      billCityRef    <- Ref.init("")
      billPostalRef  <- Ref.init("")
      billCountryRef <- Ref.init("CZ")
      // A registry hit fills the company and its registered seat as the billing address (all still editable).
      companyLookup <- CompanyLookup.Controller.over(
        icoRef,
        registryLookup(state),
        (c: RegisteredCompany) =>
          for
            _ <- companyRef.set(c.legalName.value)
            _ <- dicRef.set(c.vatId.map(_.value).getOrElse(""))
            _ <- c.address.toList.traverse_ { a =>
              billStreetRef
                .set(a.street.value)
                .flatMap(_ => billCityRef.set(a.city.value))
                .flatMap(_ => billPostalRef.set(a.postalCode.value))
                .flatMap(_ => billCountryRef.set(a.countryCode.value))
            }
          yield ()
      )

      sameShipRef    <- Ref.init(true)
      shipStreetRef  <- Ref.init("")
      shipCityRef    <- Ref.init("")
      shipPostalRef  <- Ref.init("")
      shipCountryRef <- Ref.init("CZ")
      savedShipRef   <- Ref.init[List[SavedShippingAddress]](Nil)

      optionsRef    <- Ref.init[Option[CheckoutOptionsView]](initOpts)
      selectedDeliv <- Ref.init[Option[DeliveryOptionQuote]](initDelivOpt)
      selectedPay   <- Ref.init[PaymentMethod](initPayOpt)
      cartPromo     <- source match
        case CheckoutSource.FromCart => state.cart.get.map(_.flatMap(_.appliedPromoCode).getOrElse(""))
        case _                       => IO.pure("")
      promoOverride   <- Ref.init(cartPromo)
      noteRef         <- Ref.init("")
      previewRef      <- Ref.init[Option[CheckoutPreview]](None)
      errorRef        <- Ref.init[Option[String]](None)
      submittingRef   <- Ref.init(false)
      confirmationRef <- Ref.init[Option[CheckoutConfirmation]](None)
      dockExpanded    <- Ref.init(false)

      session = new CheckoutSession(
        source,
        fullNameRef,
        emailRef,
        phoneRef,
        companyModeRef,
        companyLookup,
        companyRef,
        icoRef,
        dicRef,
        billStreetRef,
        billCityRef,
        billPostalRef,
        billCountryRef,
        sameShipRef,
        shipStreetRef,
        shipCityRef,
        shipPostalRef,
        shipCountryRef,
        savedShipRef,
        optionsRef,
        selectedDeliv,
        selectedPay,
        promoOverride,
        noteRef,
        previewRef,
        errorRef,
        submittingRef,
        confirmationRef,
        dockExpanded
      )
      _ <- initOpts.map(o => session.applyPrefill(o.prefill)).getOrElse(IO.unit)
      _ <- session.refreshPreview(state)
    yield session

/** Pure Checkout & Order Confirmation UI rendering a `CheckoutSession`. */
object CheckoutView:

  /** One-click picker over the account's saved delivery addresses, plus "same as billing" and "different address". */
  private def savedShippingPicker(
      state: StorefrontState,
      session: CheckoutSession,
      saved: List[SavedShippingAddress],
      sameShip: Boolean
  ): UI =
    val fields =
      session.shipStreetRef
        .combineLatest(session.shipCityRef)
        .combineLatest(session.shipPostalRef)
        .combineLatest(session.shipCountryRef)
    div(
      flexDirection.column,
      gap := "8px",
      span(cls := "mp-label", state.i18n.t("checkout-ship-to")),
      fields.render { case (((street, city), postal), country) =>
        val choice     = ShippingChoice.of(sameShip, saved, street, city, postal, country)
        val titleStyle = UI.fragment(fontWeight := ("700"), fontSize := "14px", color := ink)
        def card(active: Boolean, onPick: IO[Unit], title: UI, desc: UI) =
          button(
            cls := (if active then "mp-option-card-active mp-ship-choice" else "mp-option-card mp-ship-choice"),
            onClick.run(onPick.flatMap(_ => session.refreshPreview(state))),
            title,
            desc
          )
        val billingCard = card(
          choice == ShippingChoice.SameAsBilling,
          session.sameShipRef.set(true),
          span(titleStyle, state.i18n.t("checkout-ship-same-billing")),
          div(cls := "mp-small", state.i18n.t("checkout-ship-same-billing-desc"))
        )
        val savedCards = saved.zipWithIndex.map { case (s, idx) =>
          card(
            choice == ShippingChoice.Saved(idx),
            session.selectSavedShipping(s.address),
            div(
              cls := "mp-row-between",
              span(titleStyle, s.address.street.value),
              if s.isDefault then reactiveBadge(state.i18n.t("account-default-badge"), BadgeTone.Emerald) else UI.empty
            ),
            div(
              cls := "mp-small",
              s"${s.address.postalCode.value} ${s.address.city.value}, ${s.address.countryCode.value}"
            )
          )
        }
        val newCard = card(
          choice == ShippingChoice.Other,
          session.selectNewShipping,
          span(titleStyle, state.i18n.t("checkout-ship-new")),
          div(cls := "mp-small", state.i18n.t("checkout-ship-new-desc"))
        )
        val cards: Seq[UI] =
          (billingCard :: savedCards ::: List(newCard)).map(c => c: UI)
        div(cls := "mp-option-grid", cards)
      }
    )

  def render(state: StorefrontState, session: CheckoutSession): UI =
    val combined =
      session.confirmationRef
        .combineLatest(session.optionsRef)
        .combineLatest(session.selectedDeliv)
        .combineLatest(session.selectedPay)
        .combineLatest(session.previewRef)
        .combineLatest(session.errorRef)
        .combineLatest(session.submittingRef)
        .combineLatest(session.sameShipRef)
        .combineLatest(state.i18n.language)

    combined.render {
      case ((((((((confOpt, optsOpt), delOpt), payMethod), prevOpt), errOpt), submitting), sameShip), lang) =>
        confOpt match
          case Some(confirmation) =>
            renderConfirmation(state, confirmation, lang)
          case None =>
            val isQuick = session.source match
              case _: CheckoutSource.QuickSingleLine => true
              case _                                 => false

            div(
              flexDirection.column,
              gap   := "20px",
              width := "100%",
              div(
                cls := "mp-row-between",
                h1(
                  margin     := "0px",
                  fontSize   := "26px",
                  fontWeight := ("800"),
                  color      := ink,
                  state.i18n.t("checkout-title")
                ),
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm",
                  onClick.run(state.openCatalog),
                  "← ",
                  state.i18n.t("checkout-back-catalog")
                )
              ),
              if isQuick then
                div(
                  padding         := "12px 14px",
                  borderRadius    := "12px",
                  backgroundColor := brandSoft,
                  border          := s"1px solid ${brandBorder}",
                  color           := brandDark,
                  fontSize        := "13px",
                  fontWeight      := ("600"),
                  state.i18n.t("checkout-quick-banner")
                )
              else UI.empty,
              errOpt.map(msg => alertBanner(BadgeTone.Rose, span("Error"), List(msg))).getOrElse(UI.empty),
              div(
                cls := "mp-split-layout", // Left form steps
                div(
                  cls := "mp-split-main", // Step 1: Contact & Billing
                  div(
                    cls := "mp-card",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("checkout-step-contact")),
                    accountPrompt(state),
                    buyerBlock(state, session),
                    div(
                      cls := "mp-field-row",
                      textField(state.i18n.t("checkout-full-name"), session.fullNameRef, "Jan Novák"),
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", state.i18n.t("checkout-email")),
                        input(
                          tpe := "email",
                          cls := "mp-input",
                          bindValue(session.emailRef),
                          placeholder.bind("jan@example.com")
                        )
                      ),
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", state.i18n.t("checkout-phone")),
                        input(
                          tpe := "tel",
                          cls := "mp-input",
                          bindValue(session.phoneRef),
                          placeholder.bind("+420 601 234 567")
                        )
                      )
                    ),
                    div(
                      cls := "mp-field-row",
                      textField(state.i18n.t("checkout-street"), session.billStreetRef, "Vodičkova 12"),
                      textField(state.i18n.t("checkout-city"), session.billCityRef, "Praha"),
                      textField(state.i18n.t("checkout-postal"), session.billPostalRef, "11000"),
                      textField(state.i18n.t("checkout-country"), session.billCountryRef, "CZ")
                    )
                  ), // Step 2: Delivery Method
                  div(
                    cls := "mp-card",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("checkout-step-delivery")),
                    (optsOpt match
                      case None       => span(cls := "mp-muted", "Loading delivery options...")
                      case Some(opts) =>
                        div(
                          cls := "mp-option-grid",
                          opts.deliveryOptions.map { dOpt =>
                            val isSel = delOpt.exists(_.id == dOpt.id)
                            button(
                              cls := (if isSel then "mp-option-card-active" else "mp-option-card"),
                              disabled.bind(!dOpt.available),
                              onClick.run(
                                session.selectedDeliv.set(Some(dOpt)).flatMap(_ => session.refreshPreview(state))
                              ),
                              div(
                                cls := "mp-row-between",
                                span(fontWeight := ("700"), fontSize := "14px", color := ink, dOpt.name(lang)),
                                if dOpt.freeShippingApplied || dOpt.feeGross.value == BigDecimal(0) then
                                  reactiveBadge(state.i18n.t("checkout-free-badge"), BadgeTone.Emerald)
                                else badge(formatMoney(dOpt.feeGross, dOpt.currency, lang), BadgeTone.Neutral)
                              ),
                              div(cls := "mp-small", dOpt.description(lang)),
                              dOpt.unavailableReason
                                .map(r => div(fontSize := "12px", color := roseInk, r))
                                .getOrElse(UI.empty)
                            )
                          }
                        )
                    ),
                    if delOpt.exists(!_.isPickup) then
                      div(
                        flexDirection.column,
                        gap       := "10px",
                        padding   := "10px 0px 0px 0px",
                        borderTop := s"1px solid ${Palette.borderDefault}",
                        session.savedShipRef.render { saved =>
                          if saved.isEmpty then
                            div(
                              flexDirection.row,
                              alignItems := "center",
                              gap        := "8px",
                              input(tpe     := "checkbox", bindChecked(session.sameShipRef)),
                              span(fontSize := "13px", color := inkSecondary, state.i18n.t("checkout-same-shipping"))
                            )
                          else savedShippingPicker(state, session, saved, sameShip)
                        },
                        if !sameShip then
                          div(
                            flexDirection.column,
                            gap := "8px",
                            span(cls := "mp-label", state.i18n.t("checkout-shipping-title")),
                            div(
                              cls := "mp-field-row",
                              textField(state.i18n.t("checkout-street"), session.shipStreetRef, "Doručovací 5"),
                              textField(state.i18n.t("checkout-city"), session.shipCityRef, "Brno"),
                              textField(state.i18n.t("checkout-postal"), session.shipPostalRef, "60200"),
                              textField(state.i18n.t("checkout-country"), session.shipCountryRef, "CZ")
                            )
                          )
                        else UI.empty
                      )
                    else UI.empty
                  ), // Step 3: Payment Method
                  div(
                    cls := "mp-card",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("checkout-step-payment")),
                    (optsOpt match
                      case None       => span(cls := "mp-muted", "Loading payment options...")
                      case Some(opts) =>
                        div(
                          cls := "mp-option-grid",
                          opts.paymentOptions.map { pOpt =>
                            val isSel               = payMethod == pOpt.method
                            val (titleKey, descKey) = pOpt.method match
                              case PaymentMethod.BankTransferQR   => ("checkout-pay-qr", "checkout-pay-qr-desc")
                              case PaymentMethod.Card             => ("checkout-pay-card", "checkout-pay-card-desc")
                              case PaymentMethod.InvoiceOnAccount =>
                                ("checkout-pay-invoice", "checkout-pay-invoice-desc")
                            button(
                              cls := (if isSel then "mp-option-card-active" else "mp-option-card"),
                              disabled.bind(!pOpt.available),
                              onClick.run(session.selectedPay.set(pOpt.method)),
                              div(
                                cls := "mp-row-between",
                                span(fontWeight := ("700"), fontSize := "14px", color := ink, state.i18n.t(titleKey)),
                                if pOpt.method == PaymentMethod.InvoiceOnAccount && pOpt.available then
                                  opts.prefill.invoiceDueDays
                                    .map(d => badge(s"Net $d", BadgeTone.Emerald))
                                    .getOrElse(UI.empty)
                                else UI.empty
                              ),
                              div(cls := "mp-small", state.i18n.t(descKey)),
                              pOpt.unavailableReason
                                .map(r => div(fontSize := "12px", color := roseInk, r))
                                .getOrElse(UI.empty)
                            )
                          }
                        )
                    )
                  ), // Step 4: Promo Override & Order Note
                  div(
                    cls := "mp-card",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("checkout-step-note")),
                    div(
                      flexDirection.row,
                      gap        := "8px",
                      alignItems := "flex-end",
                      div(
                        cls := "mp-field",
                        label(cls := "mp-label", state.i18n.t("cart-promo-label")),
                        input(
                          cls := "mp-input",
                          bindValue(session.promoOverride),
                          placeholder.bind("SAVE10, FREESHIP...")
                        )
                      ),
                      button(
                        cls := "mp-btn mp-btn-secondary",
                        onClick.run(session.applyPromo(state)),
                        state.i18n.t("cart-promo-apply")
                      )
                    ),
                    div(
                      cls := "mp-field",
                      textArea(
                        cls := "mp-input",
                        bindValue(session.noteRef),
                        placeholder.bind("Delivery instructions or PO reference..."),
                        minHeight := "76px"
                      )
                    )
                  )
                ), // Right Summary Sidebar (desktop; hidden <= 960px where the sticky bottom dock takes over)
                div(
                  cls := "mp-split-aside mp-dock-aside",
                  div(
                    cls := "mp-card",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("checkout-summary-title")),
                    renderOrderSummary(state, session, prevOpt, lang),
                    (prevOpt match
                      case Some(_) =>
                        button(
                          cls := "mp-btn mp-btn-primary mp-btn-lg mp-btn-full",
                          disabled.bind(submitting),
                          onClick.run(session.submitOrder(state)),
                          if submitting then state.i18n.t("checkout-placing")
                          else state.i18n.t("checkout-place-order")
                        )
                      case None => UI.empty
                    )
                  )
                )
              ), // Mobile / tablet: sticky bottom checkout dock (hidden on desktop)
              renderCheckoutDock(state, session, prevOpt, errOpt, submitting, lang)
            )
    }

  private def renderOrderSummary(
      state: StorefrontState,
      session: CheckoutSession,
      prevOpt: Option[CheckoutPreview],
      lang: Language
  ): UI =
    prevOpt match
      case None =>
        span(cls := "mp-muted", state.i18n.t("cfg-quote-calculating"))
      case Some(prev) =>
        val pCur = prev.currency
        div(
          flexDirection.column,
          gap := "12px",
          div(
            flexDirection.column,
            gap := "8px",
            prev.lines.map { ln =>
              div(
                flexDirection.column,
                gap := "4px",
                div(
                  cls      := "mp-row-between",
                  fontSize := "13px",
                  span(
                    color := inkSecondary,
                    s"${ln.copies.value}× ${ln.product.categoryName(lang)} (${ln.runQuantity.value} pcs)"
                  ),
                  span(fontWeight := ("600"), formatMoney(ln.lineNetTotal, pCur, lang))
                ),
                div(
                  flexDirection.row,
                  flexWrap   := "wrap",
                  alignItems := "center",
                  gap := "4px", // Cart lines re-open for editing; a quick order is still in the configurator's hands.
                  CartLineArtwork.render(
                    state,
                    ln,
                    Option.when(session.source == CheckoutSource.FromCart)(
                      state.editCartLine(ln.lineId, CartLineReturn.Checkout)
                    )
                  ),
                  if ln.productionNote.isDefined then
                    reactiveBadge(state.i18n.t("note-production-badge"), BadgeTone.Brand)
                  else UI.empty
                )
              )
            }
          ),
          div(
            cls := "mp-num",
            flexDirection.column,
            gap             := "6px",
            padding         := "12px",
            borderRadius    := "12px",
            backgroundColor := surfaceAlt,
            border          := s"1px solid ${Palette.borderDefault}",
            div(
              cls      := "mp-row-between",
              fontSize := "13px",
              span(color := inkSecondary, state.i18n.t("cart-subtotal-net")),
              span(formatMoney(prev.itemsNetTotal, pCur, lang))
            ),
            if prev.promoDiscountNet.value > BigDecimal(0) then
              div(
                cls      := "mp-row-between",
                fontSize := "13px",
                span(color := emeraldInk, state.i18n.t("cart-promo-discount")),
                span(color := emeraldInk, fontWeight := ("700"), s"−${formatMoney(prev.promoDiscountNet, pCur, lang)}")
              )
            else UI.empty,
            div(
              cls      := "mp-row-between",
              fontSize := "13px",
              span(color := inkSecondary, state.i18n.t("checkout-shipping")),
              span(formatMoney(prev.shippingNet, pCur, lang))
            ),
            div(
              cls      := "mp-row-between",
              fontSize := "13px",
              span(color := inkSecondary, state.i18n.t("cart-tax")),
              span(formatMoney(prev.taxTotal, pCur, lang))
            ),
            div(
              cls       := "mp-row-between",
              padding   := "8px 0px 0px 0px",
              borderTop := s"1px solid ${Palette.borderDefault}",
              span(fontWeight := ("700"), state.i18n.t("cart-total-gross")),
              span(
                fontSize   := "22px",
                fontWeight := ("800"),
                color      := ink,
                formatMoney(prev.grandTotalGross, pCur, lang)
              )
            )
          )
        )

  // ── Mobile / Tablet Sticky Checkout Dock ─────────────────────────────────
  //
  // Below 960px the Order Summary sidebar is hidden and this dock sticks to the bottom of the
  // viewport: a compact bar (live grand total + item count / shipping + Place Order CTA) that
  // expands into a sheet with the full order summary. Any validation error is echoed right above
  // the bar so tapping Place Order mid-form gives immediate feedback without scrolling up.

  private def renderCheckoutDock(
      state: StorefrontState,
      session: CheckoutSession,
      prevOpt: Option[CheckoutPreview],
      errOpt: Option[String],
      submitting: Boolean,
      lang: Language
  ): UI =
    session.dockExpanded.render { expanded =>
      UI.fragment(
        if expanded then div(cls := "mp-dock-backdrop", aria.hidden := true, onClick.run(session.collapseDock))
        else UI.empty,
        div(
          cls        := (if expanded then "mp-dock mp-dock-open" else "mp-dock"),
          role       := "region",
          aria.label := (if lang == Language.Cs then "Shrnutí objednávky" else "Order Summary"),
          if expanded then
            div(
              cls := "mp-dock-sheet",
              div(cls := "mp-dock-grabber"),
              div(
                cls := "mp-row-between",
                gap := "10px",
                h2(
                  cls      := "mp-section-title",
                  margin   := "0px",
                  fontSize := "16px",
                  state.i18n.t("checkout-summary-title")
                ),
                button(
                  cls        := "mp-icon-btn mp-icon-btn-sm",
                  aria.label := (if lang == Language.Cs then "Zavřít" else "Close"),
                  onClick.run(session.collapseDock),
                  Icons(Icons.Icon.Close, 16)
                )
              ),
              renderOrderSummary(state, session, prevOpt, lang)
            )
          else UI.empty,
          errOpt
            .map { msg =>
              div(cls := "mp-dock-error", role := "alert", Icons(Icons.Icon.AlertTriangle, 15), span(msg))
            }
            .getOrElse(UI.empty),
          div(
            cls := "mp-dock-bar",
            button(
              cls                  := "mp-dock-toggle",
              ariaAttr("expanded") := expanded.toString,
              aria.label := (if lang == Language.Cs then "Zobrazit shrnutí objednávky" else "Show order summary"),
              onClick.run(session.toggleDock),
              renderDockTotal(state, prevOpt, lang),
              span(
                cls := "mp-dock-chevron",
                Icons(if expanded then Icons.Icon.ChevronDown else Icons.Icon.ChevronUp, 18)
              )
            ),
            button(
              cls := "mp-btn mp-btn-primary mp-dock-cta",
              disabled.bind(submitting || prevOpt.isEmpty),
              onClick.run(session.submitOrder(state)),
              if submitting then state.i18n.t("checkout-placing") else state.i18n.t("checkout-place-order")
            )
          )
        )
      )
    }

  private def renderDockTotal(state: StorefrontState, prevOpt: Option[CheckoutPreview], lang: Language): UI =
    div(
      cls := "mp-num",
      flexDirection.column,
      gap        := "1px",
      minWidth   := "0px",
      flexGrow   := "1",
      alignItems := "flex-start",
      (prevOpt match
        case None =>
          UI.fragment(
            span(cls := "mp-dock-label", state.i18n.t("cart-total-gross")),
            span(cls := "mp-dock-price", color := inkMuted, fontSize := "15px", state.i18n.t("cfg-quote-calculating"))
          )
        case Some(prev) =>
          val itemCount = prev.lines.map(_.copies.value).sum
          val itemsKey  = pluralKey("checkout-dock-items", itemCount, lang)
          UI.fragment(
            span(cls := "mp-dock-label", state.i18n.t("cart-total-gross")),
            span(cls := "mp-dock-price", formatMoney(prev.grandTotalGross, prev.currency, lang)),
            div(
              cls := "mp-dock-sub",
              flexDirection.row,
              alignItems := "center",
              gap        := "5px",
              span(state.i18n.t(itemsKey, Map("count" -> itemCount.toString))),
              if prev.shippingNet.value == BigDecimal(0) then
                UI.fragment(
                  span("·"),
                  span(color := emeraldInk, state.i18n.t("checkout-dock-free-shipping"))
                )
              else UI.empty
            )
          )
      )
    )

  private def renderConfirmation(
      state: StorefrontState,
      conf: CheckoutConfirmation,
      lang: Language
  ): UI =
    val order = conf.order
    div(
      flexDirection.column,
      gap      := "20px",
      maxWidth := "820px",
      margin   := "0px auto",
      width    := "100%",
      div(
        cls := "mp-card",
        gap := "16px",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "10px",
          reactiveBadge(state.i18n.t("confirm-badge"), BadgeTone.Emerald),
          span(fontWeight := ("800"), fontSize := "15px", color := ink, order.orderNumber.value)
        ),
        h1(margin := "0px", fontSize := "26px", fontWeight := ("800"), color := ink, state.i18n.t("confirm-title")),
        div(
          cls := "mp-field-row",
          div(
            cls := "mp-field",
            span(cls        := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-order-number")),
            span(fontWeight := ("700"), fontSize      := "15px", order.orderNumber.value)
          ),
          div(
            cls := "mp-field",
            span(cls        := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-status")),
            span(fontWeight := ("700"), fontSize      := "15px", orderStatusLabel(order.status, lang))
          ),
          div(
            cls := "mp-field",
            span(cls := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-amount")),
            span(
              fontWeight := ("800"),
              fontSize   := "18px",
              color      := brand,
              formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)
            )
          )
        )
      ), // Payment Instructions Card
      div(
        cls := "mp-card",
        h2(cls := "mp-section-title", margin := "0px", state.i18n.t("confirm-payment-title")),
        (conf.paymentInstructions match
          case PaymentInstructions.BankTransferQR(iban, bic, holder, vs, amount, cur, qrPayload) =>
            div(
              flexDirection.row,
              flexWrap   := "wrap",
              gap        := "24px",
              alignItems := "flex-start",
              div(
                flexDirection.column,
                alignItems := "center",
                gap        := "8px",
                QrCodeVisual(qrPayload, 168),
                span(cls := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-qr-title"))
              ),
              div(
                flexDirection.column,
                gap      := "8px",
                flexGrow := "1",
                minWidth := "240px",
                kvRow(state.i18n.t("confirm-iban"), iban.value),
                bic.map(b => kvRow(state.i18n.t("confirm-bic"), b.value)).getOrElse(UI.empty),
                kvRow(state.i18n.t("confirm-holder"), holder.value),
                kvRow(state.i18n.t("confirm-vs"), vs.value),
                kvRow(state.i18n.t("confirm-amount"), formatMoney(amount, cur, lang)),
                div(
                  flexDirection.column,
                  gap             := "4px",
                  padding         := "8px",
                  borderRadius    := "8px",
                  backgroundColor := surfaceAlt,
                  border          := s"1px solid ${Palette.borderDefault}",
                  span(cls      := "mp-small", fontWeight := ("700"), state.i18n.t("confirm-qr-payload")),
                  code(fontSize := "11px", color          := inkSecondary, fontFamily := monoStack, qrPayload)
                )
              )
            )

          case PaymentInstructions.InvoiceScheduled(dueDays, invoiceRef) =>
            div(
              padding         := "14px",
              borderRadius    := "12px",
              backgroundColor := emeraldSoft,
              border          := s"1px solid ${emeraldBorder}",
              color           := emeraldInk,
              div(fontWeight := ("700"), state.i18n.t("confirm-invoice-title")),
              p(
                margin   := "4px 0px 0px 0px",
                fontSize := "14px",
                state.i18n.t("confirm-invoice-desc", Map("ref" -> invoiceRef.value, "days" -> dueDays.toString))
              )
            )

          case PaymentInstructions.CardPending(_, message) =>
            div(
              padding         := "14px",
              borderRadius    := "12px",
              backgroundColor := brandSoft,
              border          := s"1px solid ${brandBorder}",
              color           := brandDark,
              div(fontWeight := ("700"), state.i18n.t("confirm-card-title")),
              p(margin       := "4px 0px 0px 0px", fontSize := "14px", message)
            )
        )
      ), // Ordered Items & Actions
      div(
        cls := "mp-card",
        h2(cls := "mp-section-title", margin := "0px", state.i18n.t("confirm-items-title")),
        div(
          flexDirection.column,
          gap := "8px",
          order.lines.toList.map { ln =>
            div(
              cls      := "mp-row-between",
              fontSize := "14px",
              span(
                s"${ln.copies.value}× ${ln.product.categoryName(lang)} · ${ln.runQuantity.value} pcs (${speedLabel(ln.speed, lang)})"
              ),
              span(fontWeight := ("700"), formatMoney(ln.lineGrossTotal, ln.price.currency, lang))
            )
          }
        ),
        div(
          flexDirection.row,
          flexWrap  := "wrap",
          gap       := "10px",
          padding   := "12px 0px 0px 0px",
          borderTop := s"1px solid ${Palette.borderDefault}",
          button(cls := "mp-btn mp-btn-primary", onClick.run(state.openBuilder()), state.i18n.t("confirm-btn-new")),
          ( // A guest follows the order through its own page (the link e-mailed with it), customers in their account.
            conf.order.accessKey match
              case Some(key) =>
                button(
                  cls := "mp-btn mp-btn-secondary",
                  onClick.run(state.navigate(AppRoute.OrderLink(key))),
                  state.i18n.t("confirm-btn-order-link")
                )
              case None =>
                button(
                  cls := "mp-btn mp-btn-secondary",
                  onClick.run(state.openAccount),
                  state.i18n.t("confirm-btn-orders")
                )
          )
        ),
        if conf.order.accessKey.isDefined then
          p(cls := "mp-muted", margin := "0px", state.i18n.t("confirm-order-link-note"))
        else UI.empty
      ),
      (conf.order.accessKey match
        case Some(key) => OrderLinkView.linkToAccountCard(state, key)
        case None      => UI.empty
      )
    )

  /** Sign-in call-to-action for guests; a "signed in as" note once the customer is logged in. */
  private def accountPrompt(state: StorefrontState): UI =
    state.authSession.render {
      case None =>
        div(
          cls             := "mp-checkout-login",
          cls             := "mp-row-between",
          flexWrap        := "wrap",
          gap             := "10px",
          padding         := "12px 14px",
          borderRadius    := "12px",
          backgroundColor := brandSoft,
          border          := s"1px solid ${brandBorder}",
          div(
            flexDirection.column,
            gap      := "2px",
            flexGrow := "1",
            minWidth := "200px",
            span(fontWeight := ("700"), fontSize := "14px", color := brandDark, state.i18n.t("checkout-login-title")),
            span(fontSize   := "13px", color     := brandDark, state.i18n.t("checkout-login-hint"))
          ),
          button(
            cls := "mp-btn mp-btn-primary mp-btn-sm",
            onClick.run(state.authModalOpen.set(true)),
            Icons(Icons.Icon.LogIn, 15),
            span(state.i18n.t("checkout-login-cta"))
          )
        )
      case Some(sess) =>
        div(
          flexDirection.row,
          alignItems      := "center",
          gap             := "8px",
          padding         := "10px 14px",
          borderRadius    := "12px",
          backgroundColor := emeraldSoft,
          border          := s"1px solid ${emeraldBorder}",
          span(
            fontSize   := "13px",
            fontWeight := ("600"),
            color      := emeraldInk,
            state.i18n.t("checkout-logged-in-as", Map("name" -> sess.displayName))
          )
        )
    }

  /** "Buying as" switch; in company mode the IČO comes first and fills the rest from ARES. */
  private def buyerBlock(state: StorefrontState, session: CheckoutSession): UI =
    session.companyModeRef.render { biz =>
      div(
        flexDirection.column,
        gap := "12px",
        div(
          flexDirection.column,
          gap := "6px",
          label(cls := "mp-label", state.i18n.t("checkout-buyer-type")),
          Controls.segmented[Boolean](
            options = List(
              false -> span(state.i18n.t("checkout-buyer-person")),
              true  -> span(state.i18n.t("checkout-buyer-company"))
            ),
            current = biz,
            onSelect = v => session.companyModeRef.set(v),
            ariaLabel = "Buyer type"
          )
        ),
        if !biz then UI.empty
        else
          div(
            cls := "mp-checkout-company",
            flexDirection.column,
            gap := "10px",
            span(cls := "mp-small", state.i18n.t("checkout-buyer-company-hint")),
            CompanyLookup.field(
              state.i18n,
              session.companyLookup,
              span(state.i18n.t("checkout-ico")),
              placeholder = "27074358",
              required = true
            ),
            div(
              cls := "mp-field-row",
              textField(state.i18n.t("checkout-company"), session.companyRef, "Print Shop Pro s.r.o."),
              textField(state.i18n.t("checkout-dic"), session.dicRef, "CZ27074358")
            )
          )
      )
    }

  private def textField(lbl: Signal[String], ref: Ref[String], ph: String): UI =
    div(
      cls := "mp-field",
      label(cls := "mp-label", lbl),
      input(cls := "mp-input", bindValue(ref), placeholder.bind(ph))
    )

  private def kvRow(lbl: Signal[String], value: String): UI =
    div(
      cls      := "mp-row-between",
      fontSize := "13px",
      span(color      := inkSecondary, lbl),
      span(fontWeight := ("700"), color := ink, value)
    )
