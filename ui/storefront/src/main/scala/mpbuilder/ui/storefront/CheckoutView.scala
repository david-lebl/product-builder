package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.customers.{CompanyLookupError, CzechBusinessIds, Ico, RegisteredCompany}
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Controls, EmailField, FormLayout, Icons, PhoneField, QrCodeVisual, TextArea, TextField}
import mpbuilder.ui.kit.i18n.KitLabels
import mpbuilder.ui.kit.validation.{FieldModel, Validator}
import mpbuilder.ui.shared.components.CompanyLookup
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.configurator.CartLineReturn
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Effectfully initialized reactive state for a single Checkout session (FromCart or QuickSingleLine). */
final class CheckoutSession(
    val source: CheckoutSource,
    val fullNameRef: VarRef[String],
    val emailRef: VarRef[String],
    val phoneRef: VarRef[String],
    /** "Buying as a company": shows the company block (IČO first, ARES autofill) and sends its fields. */
    val companyModeRef: VarRef[Boolean],
    val companyLookup: CompanyLookup.Controller,
    val companyRef: VarRef[String],
    val icoRef: VarRef[String],
    val dicRef: VarRef[String],
    val billStreetRef: VarRef[String],
    val billCityRef: VarRef[String],
    val billPostalRef: VarRef[String],
    val billCountryRef: VarRef[String],
    val sameShipRef: VarRef[Boolean],
    val shipStreetRef: VarRef[String],
    val shipCityRef: VarRef[String],
    val shipPostalRef: VarRef[String],
    val shipCountryRef: VarRef[String],
    val savedShipRef: VarRef[List[SavedShippingAddress]],
    val optionsRef: VarRef[Option[CheckoutOptionsView]],
    val selectedDeliv: VarRef[Option[DeliveryOptionQuote]],
    val selectedPay: VarRef[PaymentMethod],
    val promoOverride: VarRef[String],
    val noteRef: VarRef[String],
    val previewRef: VarRef[Option[CheckoutPreview]],
    val errorRef: VarRef[Option[String]],
    val submittingRef: VarRef[Boolean],
    val confirmationRef: VarRef[Option[CheckoutConfirmation]],
    val dockExpanded: VarRef[Boolean],
    labelsSig: Signal[KitLabels]
):

  private val reqValidator   = labelsSig.map(Validator.required)
  private val emailValidator = labelsSig.map(l => Validator.required(l) & Validator.email(l))

  val fullNameField: FieldModel[String]    = FieldModel.over(fullNameRef, reqValidator)
  val emailField: FieldModel[String]       = FieldModel.over(emailRef, emailValidator)
  val companyField: FieldModel[String]     = FieldModel.over(companyRef, reqValidator)
  val billStreetField: FieldModel[String]  = FieldModel.over(billStreetRef, reqValidator)
  val billCityField: FieldModel[String]    = FieldModel.over(billCityRef, reqValidator)
  val billPostalField: FieldModel[String]  = FieldModel.over(billPostalRef, reqValidator)
  val billCountryField: FieldModel[String] = FieldModel.over(billCountryRef, reqValidator)
  val shipStreetField: FieldModel[String]  = FieldModel.over(shipStreetRef, reqValidator)
  val shipCityField: FieldModel[String]    = FieldModel.over(shipCityRef, reqValidator)
  val shipPostalField: FieldModel[String]  = FieldModel.over(shipPostalRef, reqValidator)
  val shipCountryField: FieldModel[String] = FieldModel.over(shipCountryRef, reqValidator)

  def toggleDock: UIO[Unit]   = dockExpanded.updateAndGet(!_).unit
  def collapseDock: UIO[Unit] = dockExpanded.set(false)

  private def buildAddress(st: String, ci: String, po: String, co: String): Either[String, Address] =
    for
      s <- NonEmptyString(st.trim).toEither.left.map(_.mkString(", "))
      c <- NonEmptyString(ci.trim).toEither.left.map(_.mkString(", "))
      p <- NonEmptyString(po.trim).toEither.left.map(_.mkString(", "))
      k <- NonEmptyString(co.trim.toUpperCase).toEither.left.map(_.mkString(", "))
    yield Address(s, c, p, k)

  private def buildDeliveryChoice(opt: DeliveryOptionQuote): UIO[Either[String, DeliveryOptionChoice]] =
    if opt.isPickup then ZIO.succeed(Right(DeliveryOptionChoice.ShopPickup(opt.id)))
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
  def applyPrefill(prefill: CheckoutPrefill): UIO[Unit] =
    def put(ref: VarRef[String], v: Option[String]): UIO[Unit] =
      v.filter(_.trim.nonEmpty).map(ref.set).getOrElse(ZIO.unit)
    val cust    = prefill.customer
    val bill    = prefill.billingAddress
    val ship    = prefill.shippingAddresses.headOption.filterNot(a => bill.contains(a))
    val default = cust.flatMap(_.defaultShippingAddress)
    for
      _ <- savedShipRef.set(prefill.shippingAddresses.map(a => SavedShippingAddress(a, default.contains(a))))
      _ <- put(fullNameRef, cust.map(c => s"${c.contact.firstName.value} ${c.contact.lastName.value}"))
      _ <- put(emailRef, cust.map(_.contact.email.value))
      _ <- put(phoneRef, cust.flatMap(_.contact.phone).map(_.value))
      _ <- ZIO.foreachDiscard(cust.flatMap(_.company).toList)(_ => companyModeRef.set(true))
      _ <- put(companyRef, cust.flatMap(_.company).map(_.legalName.value))
      _ <- put(icoRef, cust.flatMap(_.company).map(_.registrationNumber.value))
      _ <- put(dicRef, cust.flatMap(_.company).flatMap(_.vatId).map(_.value))
      _ <- put(billStreetRef, bill.map(_.street.value))
      _ <- put(billCityRef, bill.map(_.city.value))
      _ <- put(billPostalRef, bill.map(_.postalCode.value))
      _ <- put(billCountryRef, bill.map(_.countryCode.value))
      _ <- ship match
        case Some(a) => selectSavedShipping(a)
        case None    => ZIO.unit
    yield ()

  /** One-click pick of a saved delivery address: ships separately from billing and fills the shipping fields. */
  def selectSavedShipping(a: Address): UIO[Unit] =
    for
      _ <- sameShipRef.set(false)
      _ <- shipStreetRef.set(a.street.value)
      _ <- shipCityRef.set(a.city.value)
      _ <- shipPostalRef.set(a.postalCode.value)
      _ <- shipCountryRef.set(a.countryCode.value)
    yield ()

  /** Switches to a one-off shipping address typed by hand (blank fields, country kept). */
  def selectNewShipping: UIO[Unit] =
    for
      _ <- sameShipRef.set(false)
      _ <- shipStreetRef.set("")
      _ <- shipCityRef.set("")
      _ <- shipPostalRef.set("")
    yield ()

  /** Called after the customer signs in on the checkout page: pulls the account prefill and re-prices for the account. */
  def applyAccountPrefill(state: StorefrontState): UIO[Unit] =
    for
      cur <- state.currency.get
      tok <- state.sessionToken
      res <- (state.client.getCheckoutOptions(tok, source, cur, None)).either
      _   <- res match
        case Right(opts) => applyPrefill(opts.prefill)
        case _           => ZIO.unit
      _ <- refreshPreview(state)
    yield ()

  /** Keeps the delivery / payment selections valid after the available options change (e.g. sign-in / sign-out). */
  private def reconcileSelections(opts: CheckoutOptionsView): UIO[Unit] =
    for
      del <- selectedDeliv.get
      _   <- selectedDeliv.set(
        del
          .flatMap(d => opts.deliveryOptions.find(o => o.id == d.id && o.available))
          .orElse(opts.deliveryOptions.find(_.available))
      )
      pay <- selectedPay.get
      _   <-
        if opts.paymentOptions.exists(o => o.method == pay && o.available) then ZIO.unit
        else opts.paymentOptions.find(_.available).map(o => selectedPay.set(o.method)).getOrElse(ZIO.unit)
    yield ()

  def refreshPreview(state: StorefrontState): UIO[Unit] =
    for
      cNow    <- state.currency.get
      tNow    <- state.sessionToken
      promo   <- promoOverride.get.map(s => Option(s.trim).filter(_.nonEmpty))
      optsRes <- (state.client.getCheckoutOptions(tNow, source, cNow, promo)).either
      _       <- optsRes.toOption match
        case Some(o) => optionsRef.set(Some(o)) *> reconcileSelections(o)
        case None    => ZIO.unit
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
      prevRes <- (
        state.client.previewCheckout(tNow, source, cNow, choiceOpt, promo)
      ).either
      _ <- prevRes match
        case Right(prev) => previewRef.set(Some(prev)) *> errorRef.set(None)
        case Left(err)   => errorRef.set(Some(err.message))
    yield ()

  /** Applies the typed promo code. Cart checkouts also persist it on the cart (or remove it when the field is
    * cleared) so the cart drawer stays in sync; quick checkouts only use it as a per-order override.
    */
  def applyPromo(state: StorefrontState): UIO[Unit] =
    source match
      case CheckoutSource.FromCart =>
        for
          code <- promoOverride.get.map(_.trim)
          _    <- if code.isEmpty then state.removeCartPromo else state.applyCartPromo(code)
          _    <- refreshPreview(state)
        yield ()
      case _ => refreshPreview(state)

  def submitOrder(state: StorefrontState): UIO[Unit] =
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
      same <- sameShipRef.get

      _ <- ZIO.foreachDiscard(
        List(fullNameField, emailField, billStreetField, billCityField, billPostalField, billCountryField)
      )(_.validate)
      _ <- if biz then companyField.validate else ZIO.unit
      _ <-
        if delO.exists(!_.isPickup) && !same then
          ZIO.foreachDiscard(List(shipStreetField, shipCityField, shipPostalField, shipCountryField))(_.validate)
        else ZIO.unit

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
          case Left(msg)                                  => ZIO.succeed(Left(msg))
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
        case Left(msg)                       => errorRef.set(Some(msg)) *> collapseDock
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
          (state.client.submitCheckout(tok, cmd)).either.flatMap {
            case Right(conf) =>
              for
                _ <- collapseDock
                _ <- confirmationRef.set(Some(conf))
                _ <- state.onOrderPlaced(source)
              yield ()
            case Left(err) => errorRef.set(Some(err.message)) *> collapseDock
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
    state.sessionToken.flatMap { tok =>
      state.client.lookupCompany(tok, query).mapError {
        case StorefrontError.CompanyLookupFailure(err) => err
        case other                                     => CompanyLookupError.RegistryUnavailable(other.message)
      }
    }

  def init(state: StorefrontState, source: CheckoutSource): UIO[CheckoutSession] =
    for
      cur            <- state.currency.get
      tok            <- state.sessionToken
      initialOptsRes <- (state.client.getCheckoutOptions(tok, source, cur, None)).either
      initOpts     = initialOptsRes.toOption
      initDelivOpt = initOpts.flatMap(_.deliveryOptions.find(_.available))
      initPayOpt   = initOpts
        .flatMap(_.paymentOptions.find(_.available))
        .map(_.method)
        .getOrElse(PaymentMethod.BankTransferQR)

      fullNameRef    <- VarRef.make("")
      emailRef       <- VarRef.make("")
      phoneRef       <- VarRef.make("")
      companyModeRef <- VarRef.make(false)
      companyRef     <- VarRef.make("")
      icoRef         <- VarRef.make("")
      dicRef         <- VarRef.make("")
      billStreetRef  <- VarRef.make("")
      billCityRef    <- VarRef.make("")
      billPostalRef  <- VarRef.make("")
      billCountryRef <- VarRef.make("CZ")
      // A registry hit fills the company and its registered seat as the billing address (all still editable).
      companyLookup = CompanyLookup.Controller.over(
        icoRef,
        registryLookup(state),
        (c: RegisteredCompany) =>
          for
            _ <- companyRef.set(c.legalName.value)
            _ <- dicRef.set(c.vatId.map(_.value).getOrElse(""))
            _ <- ZIO.foreachDiscard(c.address.toList) { a =>
              ((billStreetRef
                .set(a.street.value) *> billCityRef.set(a.city.value)) *> billPostalRef.set(
                a.postalCode.value
              )) *> billCountryRef.set(a.countryCode.value)
            }
          yield ()
      )

      sameShipRef    <- VarRef.make(true)
      shipStreetRef  <- VarRef.make("")
      shipCityRef    <- VarRef.make("")
      shipPostalRef  <- VarRef.make("")
      shipCountryRef <- VarRef.make("CZ")
      savedShipRef   <- VarRef.make[List[SavedShippingAddress]](Nil)

      optionsRef    <- VarRef.make[Option[CheckoutOptionsView]](initOpts)
      selectedDeliv <- VarRef.make[Option[DeliveryOptionQuote]](initDelivOpt)
      selectedPay   <- VarRef.make[PaymentMethod](initPayOpt)
      cartPromo     <- source match
        case CheckoutSource.FromCart => state.cart.get.map(_.flatMap(_.appliedPromoCode).getOrElse(""))
        case _                       => ZIO.succeed("")
      promoOverride   <- VarRef.make(cartPromo)
      noteRef         <- VarRef.make("")
      previewRef      <- VarRef.make[Option[CheckoutPreview]](None)
      errorRef        <- VarRef.make[Option[String]](None)
      submittingRef   <- VarRef.make(false)
      confirmationRef <- VarRef.make[Option[CheckoutConfirmation]](None)
      dockExpanded    <- VarRef.make(false)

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
        dockExpanded,
        state.i18n.locale.map(KitLabels.of)
      )
      _ <- initOpts.map(o => session.applyPrefill(o.prefill)).getOrElse(ZIO.unit)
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
  ): Node =
    val fields =
      session.shipStreetRef
        .combineLatest(session.shipCityRef)
        .combineLatest(session.shipPostalRef)
        .combineLatest(session.shipCountryRef)
    div(
      flexDirection.column,
      gap := "8px",
      span(labelStyle, child.text <-- state.i18n.t("checkout-ship-to")),
      child <-- fields.map({ case (((street, city), postal), country) =>
        val choice     = ShippingChoice.of(sameShip, saved, street, city, postal, country)
        val titleStyle = Seq(fontWeight := "700", fontSize := "14px", color := ink)
        def card(active: Boolean, onPick: UIO[Unit], title: Node, desc: Node) =
          button(
            cls := (if active then "mp-option-card-active mp-ship-choice" else "mp-option-card mp-ship-choice"),
            onClick.run(onPick *> session.refreshPreview(state)),
            title,
            desc
          )
        val billingCard = card(
          choice == ShippingChoice.SameAsBilling,
          session.sameShipRef.set(true),
          span(titleStyle, child.text <-- state.i18n.t("checkout-ship-same-billing")),
          div(smallText, child.text <-- state.i18n.t("checkout-ship-same-billing-desc"))
        )
        val savedCards = saved.zipWithIndex.map { case (s, idx) =>
          card(
            choice == ShippingChoice.Saved(idx),
            session.selectSavedShipping(s.address),
            div(
              rowBetween,
              span(titleStyle, s.address.street.value),
              if s.isDefault then reactiveBadge(state.i18n.t("account-default-badge"), BadgeTone.Emerald) else emptyNode
            ),
            div(smallText, s"${s.address.postalCode.value} ${s.address.city.value}, ${s.address.countryCode.value}")
          )
        }
        val newCard = card(
          choice == ShippingChoice.Other,
          session.selectNewShipping,
          span(titleStyle, child.text <-- state.i18n.t("checkout-ship-new")),
          div(smallText, child.text <-- state.i18n.t("checkout-ship-new-desc"))
        )
        val cards: Seq[Node] =
          (billingCard :: savedCards ::: List(newCard)).map(c => c: Node)
        div(cls := "mp-option-grid", cards)
      })
    )

  def render(state: StorefrontState, session: CheckoutSession): Node =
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

    div(
      display.contents,
      child <-- combined.map({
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
                  rowBetween,
                  h1(
                    margin     := "0",
                    fontSize   := "26px",
                    fontWeight := "800",
                    color      := ink,
                    child.text <-- state.i18n.t("checkout-title")
                  ),
                  button(
                    cls := "mp-btn mp-btn-ghost mp-btn-sm",
                    onClick.run(state.openCatalog),
                    "← ",
                    child.text <-- state.i18n.t("checkout-back-catalog")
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
                    fontWeight      := "600",
                    child.text <-- state.i18n.t("checkout-quick-banner")
                  )
                else emptyNode,
                errOpt.map(msg => alertBanner(BadgeTone.Rose, span("Error"), List(msg))).getOrElse(emptyNode),

                div(
                  cls := "mp-split-layout", // Left form steps
                  div(
                    cls := "mp-split-main", // Step 1: Contact & Billing
                    div(
                      cls := "mp-card",
                      h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("checkout-step-contact")),
                      accountPrompt(state),
                      buyerBlock(state, session),
                      FormLayout.row(
                        TextField.bound(
                          session.fullNameField,
                          label = Some(span(child.text <-- state.i18n.t("checkout-full-name"))),
                          placeholder = Val("Jan Novák"),
                          required = true,
                          autoComplete = Some("name"),
                          locale = state.i18n.locale
                        ),
                        EmailField.bound(
                          session.emailField,
                          label = Some(span(child.text <-- state.i18n.t("checkout-email"))),
                          placeholder = Val("jan@example.com"),
                          required = true,
                          locale = state.i18n.locale
                        ),
                        PhoneField.of(
                          session.phoneRef,
                          label = Some(span(child.text <-- state.i18n.t("checkout-phone"))),
                          placeholder = Val("+420 601 234 567"),
                          locale = state.i18n.locale
                        )
                      ),
                      FormLayout.row(
                        TextField.bound(
                          session.billStreetField,
                          label = Some(span(child.text <-- state.i18n.t("checkout-street"))),
                          placeholder = Val("Vodičkova 12"),
                          required = true,
                          autoComplete = Some("street-address"),
                          locale = state.i18n.locale
                        ),
                        TextField.bound(
                          session.billCityField,
                          label = Some(span(child.text <-- state.i18n.t("checkout-city"))),
                          placeholder = Val("Praha"),
                          required = true,
                          autoComplete = Some("address-level2"),
                          locale = state.i18n.locale
                        ),
                        TextField.bound(
                          session.billPostalField,
                          label = Some(span(child.text <-- state.i18n.t("checkout-postal"))),
                          placeholder = Val("11000"),
                          required = true,
                          autoComplete = Some("postal-code"),
                          locale = state.i18n.locale
                        ),
                        TextField.bound(
                          session.billCountryField,
                          label = Some(span(child.text <-- state.i18n.t("checkout-country"))),
                          placeholder = Val("CZ"),
                          required = true,
                          autoComplete = Some("country"),
                          locale = state.i18n.locale
                        )
                      )
                    ),

                    // Step 2: Delivery Method
                    div(
                      cls := "mp-card",
                      h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("checkout-step-delivery")),
                      optsOpt match
                        case None       => span(mutedText, "Loading delivery options...")
                        case Some(opts) =>
                          div(
                            cls := "mp-option-grid",
                            opts.deliveryOptions.map { dOpt =>
                              val isSel = delOpt.exists(_.id == dOpt.id)
                              button(
                                cls      := (if isSel then "mp-option-card-active" else "mp-option-card"),
                                disabled := !dOpt.available,
                                onClick.run(session.selectedDeliv.set(Some(dOpt)) *> session.refreshPreview(state)),
                                div(
                                  rowBetween,
                                  span(fontWeight := "700", fontSize := "14px", color := ink, dOpt.name(lang)),
                                  if dOpt.freeShippingApplied || dOpt.feeGross.value == BigDecimal(0) then
                                    reactiveBadge(state.i18n.t("checkout-free-badge"), BadgeTone.Emerald)
                                  else badge(formatMoney(dOpt.feeGross, dOpt.currency, lang), BadgeTone.Neutral)
                                ),
                                div(smallText, dOpt.description(lang)),
                                dOpt.unavailableReason
                                  .map(r => div(fontSize := "12px", color := roseInk, r))
                                  .getOrElse(emptyNode)
                              )
                            }
                          ),
                      if delOpt.exists(!_.isPickup) then
                        div(
                          flexDirection.column,
                          gap       := "10px",
                          padding   := "10px 0 0 0",
                          borderTop := s"1px solid ${Palette.edge}",
                          child <-- session.savedShipRef.map({ saved =>
                            if saved.isEmpty then
                              div(
                                flexDirection.row,
                                alignItems := "center",
                                gap        := "8px",
                                input(
                                  typ := "checkbox",
                                  checked <-- session.sameShipRef.signal,
                                  onChange.mapToChecked --> session.sameShipRef.writer
                                ),
                                span(
                                  fontSize := "13px",
                                  color    := inkSecondary,
                                  child.text <-- state.i18n.t("checkout-same-shipping")
                                )
                              )
                            else savedShippingPicker(state, session, saved, sameShip)
                          }),
                          if !sameShip then
                            div(
                              flexDirection.column,
                              gap := "8px",
                              span(labelStyle, child.text <-- state.i18n.t("checkout-shipping-title")),
                              FormLayout.row(
                                TextField.bound(
                                  session.shipStreetField,
                                  label = Some(span(child.text <-- state.i18n.t("checkout-street"))),
                                  placeholder = Val("Doručovací 5"),
                                  required = true,
                                  autoComplete = Some("shipping street-address"),
                                  locale = state.i18n.locale
                                ),
                                TextField.bound(
                                  session.shipCityField,
                                  label = Some(span(child.text <-- state.i18n.t("checkout-city"))),
                                  placeholder = Val("Brno"),
                                  required = true,
                                  autoComplete = Some("shipping address-level2"),
                                  locale = state.i18n.locale
                                ),
                                TextField.bound(
                                  session.shipPostalField,
                                  label = Some(span(child.text <-- state.i18n.t("checkout-postal"))),
                                  placeholder = Val("60200"),
                                  required = true,
                                  autoComplete = Some("shipping postal-code"),
                                  locale = state.i18n.locale
                                ),
                                TextField.bound(
                                  session.shipCountryField,
                                  label = Some(span(child.text <-- state.i18n.t("checkout-country"))),
                                  placeholder = Val("CZ"),
                                  required = true,
                                  autoComplete = Some("shipping country"),
                                  locale = state.i18n.locale
                                )
                              )
                            )
                          else emptyNode
                        )
                      else emptyNode
                    ),

                    // Step 3: Payment Method
                    div(
                      cls := "mp-card",
                      h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("checkout-step-payment")),
                      optsOpt match
                        case None       => span(mutedText, "Loading payment options...")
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
                                cls      := (if isSel then "mp-option-card-active" else "mp-option-card"),
                                disabled := !pOpt.available,
                                onClick.run(session.selectedPay.set(pOpt.method)),
                                div(
                                  rowBetween,
                                  span(
                                    fontWeight := "700",
                                    fontSize   := "14px",
                                    color      := ink,
                                    child.text <-- state.i18n.t(titleKey)
                                  ),
                                  if pOpt.method == PaymentMethod.InvoiceOnAccount && pOpt.available then
                                    opts.prefill.invoiceDueDays
                                      .map(d => badge(s"Net $d", BadgeTone.Emerald))
                                      .getOrElse(emptyNode)
                                  else emptyNode
                                ),
                                div(smallText, child.text <-- state.i18n.t(descKey)),
                                pOpt.unavailableReason
                                  .map(r => div(fontSize := "12px", color := roseInk, r))
                                  .getOrElse(emptyNode)
                              )
                            }
                          )
                    ),

                    // Step 4: Promo Override & Order Note
                    div(
                      cls := "mp-card",
                      h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("checkout-step-note")),
                      div(
                        flexDirection.row,
                        gap        := "8px",
                        alignItems := "flex-end",
                        div(
                          flexGrow := 1.0,
                          minWidth := "0",
                          TextField.of(
                            ref = session.promoOverride,
                            label = Some(span(child.text <-- state.i18n.t("cart-promo-label"))),
                            placeholder = Val("SAVE10, FREESHIP..."),
                            clearable = true,
                            onEnter = Some(session.applyPromo(state)),
                            locale = state.i18n.locale
                          )
                        ),
                        button(
                          cls := "mp-btn mp-btn-secondary",
                          onClick.run(session.applyPromo(state)),
                          child.text <-- state.i18n.t("cart-promo-apply")
                        )
                      ),
                      TextArea.of(
                        ref = session.noteRef,
                        placeholder = Val("Delivery instructions or PO reference..."),
                        minHeight = Some("76px"),
                        locale = state.i18n.locale
                      )
                    )
                  ),

                  // Right Summary Sidebar (desktop; hidden <= 960px where the sticky bottom dock takes over)
                  div(
                    cls := "mp-split-aside mp-dock-aside",
                    div(
                      cls := "mp-card",
                      h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("checkout-summary-title")),
                      renderOrderSummary(state, session, prevOpt, lang),
                      prevOpt match
                        case Some(_) =>
                          button(
                            cls      := "mp-btn mp-btn-primary mp-btn-lg",
                            disabled := submitting,
                            onClick.run(session.submitOrder(state)),
                            child.text <-- (if submitting then state.i18n.t("checkout-placing")
                                            else state.i18n.t("checkout-place-order"))
                          )
                        case None => emptyNode
                    )
                  )
                ),

                // Mobile / tablet: sticky bottom checkout dock (hidden on desktop)
                renderCheckoutDock(state, session, prevOpt, errOpt, submitting, lang)
              )
      })
    )

  private def renderOrderSummary(
      state: StorefrontState,
      session: CheckoutSession,
      prevOpt: Option[CheckoutPreview],
      lang: Language
  ): Node =
    prevOpt match
      case None =>
        span(mutedText, child.text <-- state.i18n.t("cfg-quote-calculating"))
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
                  rowBetween,
                  fontSize := "13px",
                  span(
                    color := inkSecondary,
                    s"${ln.copies.value}× ${ln.product.categoryName(lang)} (${ln.runQuantity.value} pcs)"
                  ),
                  span(fontWeight := "600", formatMoney(ln.lineNetTotal, pCur, lang))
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
                  else emptyNode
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
            border          := s"1px solid ${Palette.edge}",
            div(
              rowBetween,
              fontSize := "13px",
              span(color := inkSecondary, child.text <-- state.i18n.t("cart-subtotal-net")),
              span(formatMoney(prev.itemsNetTotal, pCur, lang))
            ),
            if prev.promoDiscountNet.value > BigDecimal(0) then
              div(
                rowBetween,
                fontSize := "13px",
                span(color := emeraldInk, child.text <-- state.i18n.t("cart-promo-discount")),
                span(color := emeraldInk, fontWeight := "700", s"−${formatMoney(prev.promoDiscountNet, pCur, lang)}")
              )
            else emptyNode,
            div(
              rowBetween,
              fontSize := "13px",
              span(color := inkSecondary, child.text <-- state.i18n.t("checkout-shipping")),
              span(formatMoney(prev.shippingNet, pCur, lang))
            ),
            div(
              rowBetween,
              fontSize := "13px",
              span(color := inkSecondary, child.text <-- state.i18n.t("cart-tax")),
              span(formatMoney(prev.taxTotal, pCur, lang))
            ),
            div(
              rowBetween,
              padding   := "8px 0 0 0",
              borderTop := s"1px solid ${Palette.edge}",
              span(fontWeight := "700", child.text <-- state.i18n.t("cart-total-gross")),
              span(fontSize := "22px", fontWeight := "800", color := ink, formatMoney(prev.grandTotalGross, pCur, lang))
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
  ): Node =
    div(
      display.contents,
      child <-- session.dockExpanded.map({ expanded =>
        div(
          display.contents,
          if expanded then div(cls := "mp-dock-backdrop", aria.hidden := true, onClick.run(session.collapseDock))
          else emptyNode,
          div(
            cls        := (if expanded then "mp-dock mp-dock-open" else "mp-dock"),
            role       := "region",
            aria.label := (if lang == Language.Cs then "Shrnutí objednávky" else "Order Summary"),
            if expanded then
              div(
                cls := "mp-dock-sheet",
                div(cls := "mp-dock-grabber"),
                div(
                  rowBetween,
                  gap := "10px",
                  h2(
                    sectionTitle,
                    margin   := "0",
                    fontSize := "16px",
                    child.text <-- state.i18n.t("checkout-summary-title")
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
            else emptyNode,
            errOpt
              .map { msg =>
                div(cls := "mp-dock-error", role := "alert", Icons(Icons.Icon.AlertTriangle, 15), span(msg))
              }
              .getOrElse(emptyNode),
            div(
              cls := "mp-dock-bar",
              button(
                cls           := "mp-dock-toggle",
                aria.expanded := expanded,
                aria.label    := (if lang == Language.Cs then "Zobrazit shrnutí objednávky" else "Show order summary"),
                onClick.run(session.toggleDock),
                renderDockTotal(state, prevOpt, lang),
                span(
                  cls := "mp-dock-chevron",
                  Icons(if expanded then Icons.Icon.ChevronDown else Icons.Icon.ChevronUp, 18)
                )
              ),
              button(
                cls      := "mp-btn mp-btn-primary mp-dock-cta",
                disabled := (submitting || prevOpt.isEmpty),
                onClick.run(session.submitOrder(state)),
                child.text <-- (if submitting then state.i18n.t("checkout-placing")
                                else state.i18n.t("checkout-place-order"))
              )
            )
          )
        )
      })
    )

  private def renderDockTotal(state: StorefrontState, prevOpt: Option[CheckoutPreview], lang: Language): Node =
    div(
      cls := "mp-num",
      flexDirection.column,
      gap        := "1px",
      minWidth   := "0",
      flexGrow   := 1.0,
      alignItems := "flex-start",
      prevOpt match
        case None =>
          div(
            display.contents,
            span(cls := "mp-dock-label", child.text <-- state.i18n.t("cart-total-gross")),
            span(
              cls      := "mp-dock-price",
              color    := inkMuted,
              fontSize := "15px",
              child.text <-- state.i18n.t("cfg-quote-calculating")
            )
          )
        case Some(prev) =>
          val itemCount = prev.lines.map(_.copies.value).sum
          val itemsKey  = pluralKey("checkout-dock-items", itemCount, lang)
          div(
            display.contents,
            span(cls := "mp-dock-label", child.text <-- state.i18n.t("cart-total-gross")),
            span(cls := "mp-dock-price", formatMoney(prev.grandTotalGross, prev.currency, lang)),
            div(
              cls := "mp-dock-sub",
              flexDirection.row,
              alignItems := "center",
              gap        := "5px",
              span(child.text <-- state.i18n.t(itemsKey, Map("count" -> itemCount.toString))),
              if prev.shippingNet.value == BigDecimal(0) then
                div(
                  display.contents,
                  span("·"),
                  span(color := emeraldInk, child.text <-- state.i18n.t("checkout-dock-free-shipping"))
                )
              else emptyNode
            )
          )
    )

  private def renderConfirmation(
      state: StorefrontState,
      conf: CheckoutConfirmation,
      lang: Language
  ): Node =
    val order = conf.order
    div(
      flexDirection.column,
      gap      := "20px",
      maxWidth := "820px",
      margin   := "0 auto",
      width    := "100%",
      div(
        cls := "mp-card",
        gap := "16px",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "10px",
          reactiveBadge(state.i18n.t("confirm-badge"), BadgeTone.Emerald),
          span(fontWeight := "800", fontSize := "15px", color := ink, order.orderNumber.value)
        ),
        h1(
          margin     := "0",
          fontSize   := "26px",
          fontWeight := "800",
          color      := ink,
          child.text <-- state.i18n.t("confirm-title")
        ),
        div(
          cls := "mp-field-row",
          div(
            cls := "mp-field",
            span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-order-number")),
            span(fontWeight            := "700", fontSize := "15px", order.orderNumber.value)
          ),
          div(
            cls := "mp-field",
            span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-status")),
            span(fontWeight            := "700", fontSize := "15px", orderStatusLabel(order.status, lang))
          ),
          div(
            cls := "mp-field",
            span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-amount")),
            span(
              fontWeight := "800",
              fontSize   := "18px",
              color      := brand,
              formatMoney(order.totals.grandTotalGross, order.totals.currency, lang)
            )
          )
        )
      ),

      // Payment Instructions Card
      div(
        cls := "mp-card",
        h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("confirm-payment-title")),
        conf.paymentInstructions match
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
                span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-qr-title"))
              ),
              div(
                flexDirection.column,
                gap      := "8px",
                flexGrow := 1.0,
                minWidth := "240px",
                kvRow(state.i18n.t("confirm-iban"), iban.value),
                bic.map(b => kvRow(state.i18n.t("confirm-bic"), b.value)).getOrElse(emptyNode),
                kvRow(state.i18n.t("confirm-holder"), holder.value),
                kvRow(state.i18n.t("confirm-vs"), vs.value),
                kvRow(state.i18n.t("confirm-amount"), formatMoney(amount, cur, lang)),
                div(
                  flexDirection.column,
                  gap             := "4px",
                  padding         := "8px",
                  borderRadius    := "8px",
                  backgroundColor := surfaceAlt,
                  border          := s"1px solid ${Palette.edge}",
                  span(smallText, fontWeight := "700", child.text <-- state.i18n.t("confirm-qr-payload")),
                  code(fontSize              := "11px", color := inkSecondary, fontFamily := "monospace", qrPayload)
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
              div(fontWeight := "700", child.text <-- state.i18n.t("confirm-invoice-title")),
              p(
                margin   := "4px 0 0 0",
                fontSize := "14px",
                child.text <-- state.i18n
                  .t("confirm-invoice-desc", Map("ref" -> invoiceRef.value, "days" -> dueDays.toString))
              )
            )

          case PaymentInstructions.CardPending(_, message) =>
            div(
              padding         := "14px",
              borderRadius    := "12px",
              backgroundColor := brandSoft,
              border          := s"1px solid ${brandBorder}",
              color           := brandDark,
              div(fontWeight := "700", child.text <-- state.i18n.t("confirm-card-title")),
              p(margin       := "4px 0 0 0", fontSize := "14px", message)
            )
      ),

      // Ordered Items & Actions
      div(
        cls := "mp-card",
        h2(sectionTitle, margin := "0", child.text <-- state.i18n.t("confirm-items-title")),
        div(
          flexDirection.column,
          gap := "8px",
          order.lines.toList.map { ln =>
            div(
              rowBetween,
              fontSize := "14px",
              span(
                s"${ln.copies.value}× ${ln.product.categoryName(lang)} · ${ln.runQuantity.value} pcs (${speedLabel(ln.speed, lang)})"
              ),
              span(fontWeight := "700", formatMoney(ln.lineGrossTotal, ln.price.currency, lang))
            )
          }
        ),
        div(
          flexDirection.row,
          flexWrap  := "wrap",
          gap       := "10px",
          padding   := "12px 0 0 0",
          borderTop := s"1px solid ${Palette.edge}",
          button(
            cls := "mp-btn mp-btn-primary",
            onClick.run(state.openBuilder()),
            child.text <-- state.i18n.t("confirm-btn-new")
          ),
          // A guest follows the order through its own page (the link e-mailed with it), customers in their account.
          conf.order.accessKey match
            case Some(key) =>
              button(
                cls := "mp-btn mp-btn-secondary",
                onClick.run(state.navigate(AppRoute.OrderLink(key))),
                child.text <-- state.i18n.t("confirm-btn-order-link")
              )
            case None =>
              button(
                cls := "mp-btn mp-btn-secondary",
                onClick.run(state.openAccount),
                child.text <-- state.i18n.t("confirm-btn-orders")
              )
        ),
        if conf.order.accessKey.isDefined then
          p(mutedText, margin := "0", child.text <-- state.i18n.t("confirm-order-link-note"))
        else emptyNode
      ),
      conf.order.accessKey match
        case Some(key) => OrderLinkView.linkToAccountCard(state, key)
        case None      => emptyNode
    )

  /** Sign-in call-to-action for guests; a "signed in as" note once the customer is logged in. */
  private def accountPrompt(state: StorefrontState): Node =
    div(
      display.contents,
      child <-- state.authSession.map({
        case None =>
          div(
            cls := "mp-checkout-login",
            rowBetween,
            flexWrap        := "wrap",
            gap             := "10px",
            padding         := "12px 14px",
            borderRadius    := "12px",
            backgroundColor := brandSoft,
            border          := s"1px solid ${brandBorder}",
            div(
              flexDirection.column,
              gap      := "2px",
              flexGrow := 1.0,
              minWidth := "200px",
              span(
                fontWeight := "700",
                fontSize   := "14px",
                color      := brandDark,
                child.text <-- state.i18n.t("checkout-login-title")
              ),
              span(fontSize := "13px", color := brandDark, child.text <-- state.i18n.t("checkout-login-hint"))
            ),
            button(
              cls := "mp-btn mp-btn-primary mp-btn-sm",
              onClick.run(state.authModalOpen.set(true)),
              Icons(Icons.Icon.LogIn, 15),
              span(child.text <-- state.i18n.t("checkout-login-cta"))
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
              fontWeight := "600",
              color      := emeraldInk,
              child.text <-- state.i18n.t("checkout-logged-in-as", Map("name" -> sess.displayName))
            )
          )
      })
    )

  /** "Buying as" switch; in company mode the IČO comes first and fills the rest from ARES. */
  private def buyerBlock(state: StorefrontState, session: CheckoutSession): Node =
    div(
      display.contents,
      child <-- session.companyModeRef.map({ biz =>
        div(
          flexDirection.column,
          gap := "12px",
          div(
            flexDirection.column,
            gap := "6px",
            label(labelStyle, child.text <-- state.i18n.t("checkout-buyer-type")),
            Controls.segmented[Boolean](
              options = List(
                false -> span(child.text <-- state.i18n.t("checkout-buyer-person")),
                true  -> span(child.text <-- state.i18n.t("checkout-buyer-company"))
              ),
              current = biz,
              onSelect = v => session.companyModeRef.set(v),
              ariaLabel = "Buyer type"
            )
          ),
          if !biz then emptyNode
          else
            div(
              cls := "mp-checkout-company",
              flexDirection.column,
              gap := "10px",
              span(smallText, child.text <-- state.i18n.t("checkout-buyer-company-hint")),
              CompanyLookup.field(
                state.i18n,
                session.companyLookup,
                span(child.text <-- state.i18n.t("checkout-ico")),
                placeholder = "27074358",
                required = true
              ),
              FormLayout.row(
                TextField.bound(
                  session.companyField,
                  label = Some(span(child.text <-- state.i18n.t("checkout-company"))),
                  placeholder = Val("Print Shop Pro s.r.o."),
                  required = true,
                  locale = state.i18n.locale
                ),
                TextField.of(
                  ref = session.dicRef,
                  label = Some(span(child.text <-- state.i18n.t("checkout-dic"))),
                  placeholder = Val("CZ27074358"),
                  clearable = true,
                  locale = state.i18n.locale
                )
              )
            )
        )
      })
    )

  private def kvRow(lbl: Signal[String], valueText: String): Node =
    div(
      rowBetween,
      fontSize := "13px",
      span(color      := inkSecondary, child.text <-- lbl),
      span(fontWeight := "700", color := ink, valueText)
    )
