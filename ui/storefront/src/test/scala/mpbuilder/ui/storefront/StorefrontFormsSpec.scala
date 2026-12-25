package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.storefront.assistant.{AssistantSetup, ScriptedAssistant}
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

/** The storefront's forms as a shopper meets them: inputs keep their DOM node whatever changes around them, a refused
  * form names its first problem and focuses it, and visible issues follow the language.
  */
object StorefrontFormsSpec extends ZSpec:

  private final case class Shop(state: StorefrontState, page: Dom.Page, i18n: AppI18n[Language])

  private def shop(route: AppRoute, signedIn: Boolean = false): ZIO[Scope, Any, Shop] =
    for
      runtime <- SampleShowcaseRuntime.make()
      client = runtime.storefront
      i18n  <- StorefrontTranslations.init(Language.En)
      state <- StorefrontState.init(
        client,
        i18n,
        initialRoute = route,
        demoOtpCode = runtime.otpInbox.codeFor(_),
        assistant = Some(AssistantSetup(ScriptedAssistant(client, typingDelay = Duration.Zero), false))
      )(TestFiles.storefront(client), TestFiles.links)
      _    <- signIn(state, client).when(signedIn)
      _    <- state.settled
      page <- Dom.mount(StorefrontApp.render(state))
    yield Shop(state, page, i18n)

  private def signIn(state: StorefrontState, client: StorefrontFacade): IO[StorefrontError, Unit] =
    state.sessionToken
      .flatMap(
        client.loginWithPassword(_, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
      )
      .flatMap(state.completeAuth)

  /** A guest's checkout of one configured product. */
  private def checkout: ZIO[Scope, Any, (Shop, CheckoutSession)] =
    for
      shop    <- shop(AppRoute.Builder())
      draft   <- shop.state.configurator.draft.get
      _       <- shop.state.addDraftToCart(draft)
      _       <- shop.state.startCartCheckout
      _       <- shop.state.settled
      _       <- Dom.idle
      session <- shop.state.checkoutSession.get.someOrFail("Expected an open checkout")
    yield (shop, session)

  private def focused: String = dom.document.activeElement.id

  private val placeOrder = ".mp-split-aside .mp-btn-primary"

  "Storefront forms" - {

    "checkout inputs survive typing, re-pricing, sections opening and a language switch" in {
      for
        (shop, session) <- checkout
        page   = shop.page
        ids    = List("#checkout-full-name", "#checkout-billing-city", "#checkout-promo", "#checkout-note")
        before = ids.map(page.get)
        _ <- page.fill("#checkout-full-name", "Anna Nová")
        _ <- page.fill("#checkout-note", "Ring twice")
        _ <- session.companyMode.set(true)
        _ <- session.sameShipping.set(false)
        _ <- session.refreshPreview(shop.state)
        _ <- shop.i18n.setLanguage(Language.Cs)
        _ <- Dom.idle
      yield
        assert(ids.map(page.get).zip(before).forall((now, then_) => now eq then_))
        assert(session.fullName.raw.now() == "Anna Nová" && session.note.raw.now() == "Ring twice")
        assert(page.find("#checkout-ico").isDefined && page.find("#checkout-shipping-street").isDefined)
    }

    "an incomplete checkout focuses the first missing field and re-translates what it says" in {
      for
        (shop, session) <- checkout
        page = shop.page
        _ <- page.click(placeOrder)
        first  = focused
        en     = page.get("#checkout-full-name-error").textContent
        banner = page.text
        _ <- shop.i18n.setLanguage(Language.Cs)
        _ <- Dom.idle
        cs = page.get("#checkout-full-name-error").textContent
        _ <- page.fill("#checkout-full-name", "Anna Nová")
        _ <- page.fill("#checkout-email", "not-an-email")
        _ <- page.click(placeOrder)
        second = focused
      yield
        assert(first == "checkout-full-name" && second == "checkout-email")
        assert(banner.contains("Please complete all required contact and address fields."))
        assert(en.nonEmpty && cs.nonEmpty && en != cs && !cs.contains("‹"))
        assert(page.find("#checkout-full-name-error").isEmpty)
        assert(session.confirmation.now().isEmpty)
    }

    "a complete guest checkout places the order from what was typed" in {
      for
        (shop, session) <- checkout
        page = shop.page
        _ <- page.fill("#checkout-full-name", "Anna Nová")
        _ <- page.fill("#checkout-email", "anna@example.com")
        _ <- page.fill("#checkout-billing-street", "Dlouhá 1")
        _ <- page.fill("#checkout-billing-city", "Praha")
        _ <- page.fill("#checkout-billing-postal", "11000")
        _ <- page.click(placeOrder)
        _ <- shop.state.settled
        _ <- Dom.idle
      yield
        val placed = session.confirmation.now()
        assert(placed.exists(_.order.customer.fullName.value == "Anna Nová"))
        assert(placed.exists(_.order.billingAddress.city.value == "Praha"))
        assert(page.text.contains("Thank you for your order!"))
    }

    "sign-in keeps what was typed, focuses an invalid e-mail and re-translates a refusal" in {
      for
        shop <- shop(AppRoute.Catalog)
        page = shop.page
        _ <- shop.state.authModalOpen.set(true)
        _ <- page.clickText(".mp-modal button", "Email & Password")
        email = page.get("#auth-email")
        _ <- page.fill("#auth-email", "nobody")
        _ <- page.click(".mp-modal button[type=submit]")
        invalid = focused
        _ <- page.fill("#auth-email", "nobody@example.com")
        _ <- page.click(".mp-modal button[type=submit]")
        _ <- Dom.idle
        en = page.get(".mp-modal").textContent
        _ <- shop.i18n.setLanguage(Language.Cs)
        _ <- Dom.idle
      yield
        assert(invalid == "auth-email")
        assert(en.contains("The e-mail or password is not correct."))
        assert(page.get(".mp-modal").textContent.contains("E-mail nebo heslo nesouhlasí."))
        assert(page.get("#auth-email") eq email)
        assert(shop.state.currentCustomer.unsafeCurrent.isEmpty)
    }

    "passwordless sign-in asks for the code, rejects a wrong one on its field and accepts the right one" in {
      for
        shop <- shop(AppRoute.Catalog)
        page = shop.page
        _ <- shop.state.authModalOpen.set(true)
        _ <- page.click(".mp-modal button[type=submit]")
        _ <- Dom.idle
        opened = focused
        _ <- page.fill("#auth-otp-code", "12")
        _ <- page.click(".mp-modal button[type=submit]")
        short = page.get("#auth-otp-code-error").textContent
        sent <- ZIO.succeed(page.text)
        code <- ZIO
          .succeed("Generated code: \\D*(\\d{6})".r.findFirstMatchIn(sent).map(_.group(1)))
          .someOrFail("No demo code")
        _ <- page.fill("#auth-otp-code", if code == "000000" then "000001" else "000000")
        _ <- page.click(".mp-modal button[type=submit]")
        _ <- Dom.idle
        wrong = page.get("#auth-otp-code-error").textContent
        _ <- page.fill("#auth-otp-code", code)
        _ <- page.click(".mp-modal button[type=submit]")
        _ <- shop.state.settled
        _ <- Dom.idle
      yield
        assert(opened == "auth-otp-code")
        assert(short.contains("Enter the 6-digit code."))
        assert(wrong.contains("The code is not correct. Attempts left:"))
        assert(shop.state.currentCustomer.unsafeCurrent.isDefined)
        assert(page.find(".mp-modal").isEmpty)
    }

    "the address editor keeps its inputs, wants complete addresses and saves them" in {
      for
        shop <- shop(AppRoute.Account, signedIn = true)
        page = shop.page
        _ <- page.clickText("button", "Edit Addresses")
        street = page.get("#account-billing-street")
        _ <- page.fill("#account-billing-street", "Nová 7")
        _ <- page.clickText("button", "+ Add Delivery Address")
        added  = page.all("[id^=account-delivery-][id$=-street]").last.id
        prefix = added.stripSuffix("street")
        _ <- page.fill(s"#$added", "Krátká 3")
        _ <- page.click(".mp-form button[type=submit]")
        invalid = focused
        en      = page.get(s"#${prefix}city-error").textContent
        _ <- shop.i18n.setLanguage(Language.Cs)
        _ <- shop.state.refreshOrders *> shop.state.settled *> Dom.idle
        cs   = page.get(s"#${prefix}city-error").textContent
        same = page.get("#account-billing-street") eq street
        _     <- page.fill(s"#${prefix}city", "Brno")
        _     <- page.fill(s"#${prefix}postal", "60200")
        _     <- page.click(".mp-form button[type=submit]")
        _     <- shop.state.settled
        _     <- Dom.idle
        saved <- shop.state.currentCustomer.current.someOrFail("Expected a customer")
      yield
        assert(invalid == s"${prefix}city")
        assert(en != cs && !cs.contains("‹"))
        assert(same)
        assert(saved.billingAddress.street.value == "Nová 7")
        assert(saved.shippingAddresses.lastOption.exists(_.street.value == "Krátká 3"))
        assert(page.find("#account-billing-street").isEmpty)
    }

    "a production note being written survives a refresh of the order" in {
      for
        shop  <- shop(AppRoute.Builder(), signedIn = true)
        draft <- shop.state.configurator.draft.get
        _     <- shop.state.addDraftToCart(draft)
        _     <- shop.state.startCartCheckout
        _     <- shop.state.settled
        open  <- shop.state.checkoutSession.get.someOrFail("Expected an open checkout")
        _     <- open.submitOrder(shop.state)
        order <- open.confirmation.get.someOrFail("Expected a placed order").map(_.order)
        _     <- shop.state.openAccount
        _     <- shop.state.settled
        _     <- Dom.idle
        page = shop.page
        id   = s"production-note-order-${order.id.value}-${order.lines.head.lineId.value}"
        _ <- page.click(".mp-production-note-add")
        note = page.get(s"[id='$id']")
        _ <- page.fill(s"[id='$id']", "Matte side out")
        _ <- shop.state.orders.update(
          _.map(o => if o.id == order.id then o.copy(placedAt = o.placedAt.plusSeconds(60)) else o)
        )
        _ <- Dom.idle
      yield
        assert(page.get(s"[id='$id']") eq note)
        assert(note.asInstanceOf[dom.HTMLTextAreaElement].value == "Matte side out")
    }

    "the quick-start quantity is re-priced when it is committed and keeps its input" in {
      for
        shop     <- shop(AppRoute.Catalog)
        catalog  <- shop.state.catalogRef.get
        listings <- shop.state.listingsRef.get
        product  <- ZIO
          .succeed(listings.flatMap(l => catalog.categories.get(l.categoryId)).find(_.presets.nonEmpty))
          .someOrFail("Expected a product with presets")
        _ <- shop.state.openProductDetail(product.id)
        _ <- shop.state.settled
        _ <- Dom.idle
        page  = shop.page
        input = page.get("#preset-quantity")
        _ <- page.fill("#preset-quantity", "0")
        refused = page.find("#preset-quantity-error").isDefined
        none   <- shop.state.presetQuantities.get
        _      <- page.fill("#preset-quantity", "123")
        _      <- shop.state.settled
        _      <- shop.i18n.setLanguage(Language.Cs)
        _      <- Dom.idle
        picked <- shop.state.presetQuantities.get
      yield
        assert(refused && none.isEmpty)
        assert(picked.values.map(_.value).toList == List(123))
        assert(page.get("#preset-quantity") eq input)
        assert(input.asInstanceOf[dom.HTMLInputElement].value == "123")
        assert(page.text.contains("123 ks"))
    }

    "the cart explains a refused promo code in the shopper's language and keeps what was typed" in {
      for
        shop  <- shop(AppRoute.Builder())
        draft <- shop.state.configurator.draft.get
        _     <- shop.state.addDraftToCart(draft)
        _     <- Dom.idle
        page  = shop.page
        input = page.get("#cart-promo")
        _ <- page.fill("#cart-promo", "NOPE")
        _ <- page.clickText(".mp-promo-row button", "Apply")
        _ <- Dom.idle
        en   = page.get(".mp-drawer").textContent
        more = page.get("[aria-label='One copy more']")
        _    <- page.click("[aria-label='One copy more']")
        _    <- shop.i18n.setLanguage(Language.Cs)
        _    <- page.fill("#cart-promo", "NOPE")
        _    <- page.clickText(".mp-promo-row button", "Použít")
        _    <- Dom.idle
        cart <- shop.state.cart.get
      yield
        assert(en.contains("We don't know the promo code"))
        assert(page.get(".mp-drawer").textContent.contains("neznáme"))
        assert(page.get("#cart-promo") eq input)
        assert(page.get("[aria-label='Přidat jednu sadu']") eq more)
        assert(cart.exists(_.lines.head.copies.value == 2))
    }

    "the catalog search and the assistant's message box survive filtering, answers and a language switch" in {
      for
        shop <- shop(AppRoute.Catalog)
        page   = shop.page
        search = page.get("#catalog-search")
        _ <- page.click(".mp-assistant-launcher")
        message = page.get("#assistant-message")
        _ <- page.fill("#catalog-search", "zzzz")
        empty = page.text.contains("Clear")
        _ <- page.fill("#assistant-message", "I want shiny business cards")
        _ <- shop.i18n.setLanguage(Language.Cs)
        _ <- page.click(".mp-assistant-send")
        _ <- shop.state.settled
        _ <- Dom.idle
      yield
        assert(empty)
        assert(page.get("#catalog-search") eq search)
        assert(page.get("#assistant-message") eq message)
        assert(search.asInstanceOf[dom.HTMLInputElement].value == "zzzz")
        assert(page.get(".mp-assistant-send").getAttribute("aria-label") == "Odeslat")
    }
  }
