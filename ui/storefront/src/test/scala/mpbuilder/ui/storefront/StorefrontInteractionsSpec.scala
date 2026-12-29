package mpbuilder.ui.storefront

import org.scalajs.dom
import zio.*
import mpbuilder.ordering.*
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.storefront.assistant.{AssistantController, AssistantSetup, ScriptedAssistant}
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import mpbuilder.ui.testkit.Dom

/** What clicks and keys do on the mounted storefront. */
object StorefrontInteractionsSpec extends ZSpec:

  private def withState[A](f: (StorefrontState, AppI18n[Language]) => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    for
      client <- SampleShowcaseRuntime.make().map(_.storefront)
      i18n   <- StorefrontTranslations.init(Language.En)
      state  <- StorefrontState.init(
        client,
        i18n,
        assistant = Some(AssistantSetup(ScriptedAssistant(client, typingDelay = Duration.Zero)))
      )(TestFiles.storefront(client), TestFiles.links)
      out <- f(state, i18n)
    yield out

  /** The whole storefront with one item in the cart. */
  private def withCart[A](f: (StorefrontState, Dom.Page) => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    withState { (state, _) =>
      for
        catalog <- state.catalogRef.get
        cat = catalog.categories.values.find(c => c.enabled && c.presets.nonEmpty).get
        _    <- state.addPresetToCart(cat.id, cat.presets.head.id)
        page <- Dom.mount(StorefrontApp.render(state))
        out  <- f(state, page)
      yield out
    }

  private def copies(state: StorefrontState): UIO[List[Int]] =
    state.cart.get.map(_.toList.flatMap(_.lines.map(_.copies.value)))

  "The cart" - {
    "is cleared only after a confirmation" in {
      withCart { (state, page) =>
        for
          _     <- page.clickText("button", "Clear Cart")
          asked <- copies(state)
          open  <- ZIO.succeed(page.get("[role='alertdialog']").textContent)
          _     <- page.clickText("[role='alertdialog'] button", "Keep items")
          kept  <- copies(state)
          shown <- ZIO.succeed(page.find("[role='alertdialog']").isDefined)
          _     <- page.clickText("button", "Clear Cart")
          _     <- page.clickText("[role='alertdialog'] button", "Clear Cart")
          _     <- state.settled
          after <- copies(state)
        yield
          assert(open.contains("Clear the cart?"))
          assert(asked == List(1) && kept == List(1) && !shown)
          assert(after.isEmpty && page.text.contains("Your cart is empty"))
      }
    }

    "keeps the last set of a line: the stepper stops at 1" in {
      withCart { (state, page) =>
        val fewer = "[aria-label='One set fewer']"
        for
          atOne <- ZIO.succeed(page.get(fewer).hasAttribute("disabled"))
          _     <- page.click(fewer)
          still <- copies(state)
          _     <- page.click("[aria-label='One set more']")
          two   <- copies(state)
          atTwo <- ZIO.succeed(page.get(fewer).hasAttribute("disabled"))
          _     <- page.click(fewer)
          back  <- copies(state)
        yield assert(atOne && still == List(1) && two == List(2) && !atTwo && back == List(1))
      }
    }
  }

  "The assistant" - {
    def withChat[A](f: (AssistantController, Dom.Page) => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
      withState { (state, _) =>
        val chat = state.assistant.get
        Dom.mount(StorefrontApp.render(state)).flatMap(page => chat.toggle *> f(chat, page))
      }

    val clear = "[aria-label='Clear chat']"

    "closes with Escape and gives the focus back to its launcher" in {
      withChat { (chat, page) =>
        for
          _       <- ZIO.succeed(page.get("#assistant-input").focus())
          _       <- page.press("#assistant-input", "Escape")
          open    <- chat.open.get
          focused <- ZIO.succeed(dom.document.activeElement.id)
        yield assert(!open && page.find(".mp-assistant-window").isEmpty && focused == "assistant-launcher")
      }
    }

    "closes with Escape from the page beside it, which keeps the focus" in {
      withChat { (chat, page) =>
        for
          _       <- ZIO.succeed(page.get("#catalog-search").focus())
          _       <- page.press("#catalog-search", "Escape")
          open    <- chat.open.get
          focused <- ZIO.succeed(dom.document.activeElement.id)
        yield assert(!open && focused == "catalog-search")
      }
    }

    "leaves Escape to a dialog above it" in {
      withState { (state, _) =>
        val chat = state.assistant.get
        for
          page   <- Dom.mount(StorefrontApp.render(state))
          _      <- chat.toggle *> state.cartDrawerOpen.set(true)
          _      <- page.press("[role='dialog'][aria-modal='true']", "Escape")
          drawer <- state.cartDrawerOpen.get
          open   <- chat.open.get
        yield assert(!drawer && open)
      }
    }

    "starts over with Clear chat" in {
      withChat { (chat, page) =>
        for
          empty <- ZIO.succeed(page.get(clear).hasAttribute("disabled"))
          _     <- chat.send("I want nice shiny business cards")
          sent  <- ZIO.succeed(page.text.contains("I want nice shiny business cards"))
          ready <- ZIO.succeed(!page.get(clear).hasAttribute("disabled"))
          _     <- page.click(clear)
          left  <- chat.transcript.get
          open  <- chat.open.get
        yield
          assert(empty && sent && ready)
          assert(left.isEmpty && open && page.all(".mp-assistant-msg-shopper").isEmpty)
          assert(dom.document.activeElement.id == "assistant-input")
      }
    }
  }

  "The checkout" - {
    def withCheckout[A](f: (StorefrontState, CheckoutSession, Dom.Page) => ZIO[Scope, Any, A]) =
      withCart { (state, page) =>
        state.startCartCheckout *> state.checkoutSession.get.map(_.get).flatMap(f(state, _, page))
      }

    "shows an applied free-shipping code with a Remove button, and in the summary" in {
      withCheckout { (state, sess, page) =>
        for
          _       <- page.fill("#checkout-promo", "FREESHIP")
          _       <- page.clickText("button", "Apply")
          preview <- sess.previewRef.get
          field   <- ZIO.succeed(page.find("#checkout-promo").isDefined)
          shown   <- ZIO.succeed(page.text)
          _       <- page.clickText(".mp-alert button", "Remove")
          cart    <- state.cart.get
          after   <- sess.previewRef.get
        yield
          assert(preview.exists(p => p.promoDiscountNet.value == BigDecimal(0) && p.appliedPromo.isDefined))
          assert(!field && page.find("#checkout-promo").isDefined)
          assert(shown.contains("Promo Discount (FREESHIP)") && shown.contains("Free shipping"))
          assert(cart.exists(_.appliedPromo.isEmpty) && after.exists(_.appliedPromo.isEmpty))
          assert(!page.text.contains("FREESHIP)"))
      }
    }

    "brings the promo field back when the server refuses a code it had applied" in {
      withCheckout { (_, sess, page) =>
        for
          _      <- sess.promo.load("SAVE10") *> sess.applyPromo
          hidden <- ZIO.succeed(page.find("#checkout-promo").isEmpty)
          _      <- sess.promo.load("NOPE") *> sess.refreshPreview
          issue  <- sess.promo.issue.current
        yield
          assert(hidden && page.find("#checkout-promo").isDefined)
          assert(issue.contains(FieldIssue.App("promo-error-unknown", Map("code" -> "NOPE"))))
      }
    }
  }

  "The catalog" - {
    "opens a product with Enter or Space on its card, but leaves the keys of the card's buttons alone" in {
      withState { (state, _) =>
        val card = "[data-mp-product-card]"
        for
          page    <- Dom.mount(StorefrontApp.render(state))
          el      <- ZIO.succeed(page.get(card))
          _       <- page.press(s"$card button", "Enter")
          inner   <- state.route.get
          _       <- page.press(card, "Enter")
          entered <- state.route.get
          _       <- state.openCatalog
          scrolls <- page.press(card, " ")
          spaced  <- state.route.get
        yield
          assert(el.getAttribute("role") == "button" && el.tabIndex == 0)
          assert(inner == AppRoute.Catalog)
          assert(entered.isInstanceOf[AppRoute.ProductDetail] && spaced == entered && !scrolls)
      }
    }

    "opens filtered by the group of a product's breadcrumb, whatever was searched for before" in {
      withState { (state, _) =>
        for
          listing <- state.listingsRef.get.map(_.head)
          all     <- state.listingsRef.get
          page    <- Dom.mount(StorefrontApp.render(state))
          _       <- page.fill("#catalog-search", "no such product")
          _       <- state.openProductDetail(listing.categoryId)
          _       <- ZIO.succeed(page.all("button.mp-crumb-link").last.click()) *> Dom.idle
          route   <- state.route.get
          cards   <- ZIO.succeed(page.all("[data-mp-product-card]").map(_.getAttribute("data-mp-product-card")))
        yield
          assert(route == AppRoute.Catalog)
          assert(cards.toSet == all.filter(_.group == listing.group).map(_.categoryId.value).toSet)
          assert(cards.size < all.size)
      }
    }
  }

  "A pending card payment" - {
    def html(url: Option[String], lang: Language): UIO[String] =
      StorefrontTranslations.init(lang).flatMap { i18n =>
        Dom.renderHtml(OrderCard.paymentInstructions(PaymentInstructions.CardPending(url, "Pay now"), lang)(using i18n))
      }

    "links to the payment page when there is one (EN & CS)" in {
      for
        en    <- html(Some("https://pay.example/checkout/1"), Language.En)
        cs    <- html(Some("https://pay.example/checkout/1"), Language.Cs)
        none  <- html(None, Language.En)
        blank <- html(Some(" "), Language.En)
      yield
        assert(en.contains("href=\"https://pay.example/checkout/1\"") && en.contains("Pay by card"))
        assert(cs.contains("Zaplatit kartou"))
        assert(none.contains("Pay now") && !none.contains("<a ") && !blank.contains("<a "))
    }
  }
end StorefrontInteractionsSpec
