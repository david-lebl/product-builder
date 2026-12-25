package mpbuilder.ui.calculator

import mpbuilder.catalog.*
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.calculator.i18n.CalculatorTranslations
import mpbuilder.ui.configurator.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

/** The configurator's inputs and the email order form, as the calculator mounts them. */
object CalculatorFormSpec extends ZSpec:

  private final case class Mounted(page: Dom.Page, ctrl: ConfiguratorController, i18n: AppI18n[Language]):
    def input(id: String): dom.HTMLInputElement = page.get(s"#t-$id").asInstanceOf[dom.HTMLInputElement]
    def quoted: UIO[Option[Int]]                =
      ctrl.settled *> ctrl.quoteStatus.get.map {
        case QuoteStatus.Ready(res) => Some(res.pricing.effectiveQuote.quantity.value)
        case _                      => None
      }

  private def mountForm(category: String, onOrder: UIO[Unit] = ZIO.unit): ZIO[Scope, Any, Mounted] =
    for
      runtime <- SampleShowcaseRuntime.make()
      i18n    <- CalculatorTranslations.init(Language.En)
      catalog <- runtime.storefront.getCatalog
      cur     <- VarRef.make(Currency.CZK)
      session <- VarRef.make[Option[mpbuilder.identity.SessionToken]](None)
      ctrl    <- ConfiguratorController.init(
        runtime.storefront,
        catalog,
        i18n,
        cur,
        session,
        Some(CategoryId.unsafe(category))
      )
      _    <- ctrl.settled
      page <- Dom.mount(ConfiguratorView.render(ctrl, ConfiguratorHost.Calculator(None, (_, _) => onOrder), "t"))
    yield Mounted(page, ctrl, i18n)

  private def blur(element: dom.Element): UIO[Unit] =
    ZIO.succeed(element.dispatchEvent(new dom.FocusEvent("blur"))) *> Dom.idle

  "Configurator form" - {
    "typing re-prices on the same input; an invalid number stays with its translated issue" in {
      for
        m <- mountForm("cat-flyers")
        native = m.input("quantity")
        width  = m.input("width")
        select = m.page.get("#t-category")
        _     <- m.page.fill("#t-quantity", "333")
        first <- m.quoted
        custom = m.page.text.contains("Custom")
        _     <- m.page.fill("#t-quantity", "")
        blank <- m.quoted
        kept  = native.value
        issue = m.page.get("#t-quantity-error").textContent
        _ <- m.i18n.setLanguage(Language.Cs)
        czech = m.page.get("#t-quantity-error").textContent
        _    <- m.page.fill("#t-width", "123,5")
        _    <- m.quoted
        size <- m.ctrl.draft.get.map(_.specs.dimensions.finishedBoundingBox)
      yield
        assert(first == Some(333) && custom)
        assert(blank == Some(333) && kept == "")
        assert(issue == "This field is required" && czech != issue && czech.nonEmpty)
        assert(native.value == "") // the new width's quote left it alone
        assert(size.width.value == BigDecimal("123.5") && width.value == "123,5")
        assert(m.input("quantity") eq native)
        assert(m.input("width") eq width)
        assert(m.page.get("#t-category") eq select)
    }

    "ordering waits for a valid number instead of taking the last one" in {
      for
        orders <- Ref.make(0)
        m      <- mountForm("cat-flyers", orders.update(_ + 1))
        _      <- m.page.fill("#t-quantity", "")
        _      <- m.quoted
        _      <- m.page.clickText("button", "Order by Email")
        held   <- orders.get
        focused = dom.document.activeElement eq m.input("quantity")
        _    <- m.page.fill("#t-quantity", "300")
        _    <- m.quoted
        _    <- m.page.clickText("button", "Order by Email")
        sent <- orders.get
      yield
        assert(held == 0)
        assert(focused)
        assert(sent == 1)
    }

    "a pill replaces what is typed, also when it confirms the current value" in {
      for
        m <- mountForm("cat-flyers")
        _ <- m.ctrl.updateSpecs(_.copy(quantity = Quantity.unsafe(250)))
        followed = m.input("quantity").value
        _ <- m.page.fill("#t-quantity", "0")
        invalid = m.page.find("#t-quantity-error").isDefined
        _ <- ZIO.succeed(
          m.page.all("button.mp-pill-active").find(_.textContent == "250").foreach(_.click())
        ) *> Dom.idle
      yield
        assert(followed == "250" && invalid)
        assert(m.input("quantity").value == "250" && m.page.find("#t-quantity-error").isEmpty)
    }

    "every category mounts, with unique ids and its own fields, and switching keeps the category select" in {
      for
        m <- mountForm("cat-flyers")
        select = m.page.get("#t-category").asInstanceOf[dom.HTMLSelectElement]
        catalog <- m.ctrl.catalogRef.get
        ids = catalog.categories.values.filter(_.enabled).map(_.id).toList
        checks <- ZIO.foreach(ids) { id =>
          for
            _ <- m.ctrl.selectCategory(id)
            _ <- m.ctrl.settled
            d <- m.ctrl.draft.get
            all = m.page.all("[id]").map(_.id)
          yield (
            id,
            all.diff(all.distinct),
            m.input("quantity").value == d.specs.quantity.value.toString,
            select.options(select.selectedIndex).textContent == catalog.categories(id).name(Language.En),
            m.page.find("#t-pages").isDefined == (catalog.categories(id).specRequirements.requiresBinding ||
              d.specs.binding.isDefined)
          )
        }
      yield
        assert(m.page.get("#t-category") eq select)
        checks.foreach { (id, duplicates, quantity, chosen, pages) =>
          assert((id, duplicates, quantity, chosen, pages) == (id, Nil, true, true, true))
        }
    }

    "a finish parameter keeps its input while the quote refreshes" in {
      for
        m       <- mountForm("cat-business-cards")
        catalog <- m.ctrl.catalogRef.get
        key     <- m.ctrl.draft.get.map(_.components.head.key)
        finish = catalog.finishes.values
          .find(_.paramSchema.isInstanceOf[FinishParamSchema.RoundCornersSchema])
          .get
        max = finish.paramSchema.asInstanceOf[FinishParamSchema.RoundCornersSchema].maxRadiusMm
        on <- m.ctrl.draft.get.map(_.components.head.finishes.exists(_.finishId == finish.id))
        _  <- ZIO.unless(on)(m.ctrl.toggleFinish(key, finish))
        _  <- m.ctrl.settled
        id     = s"${key.value}-${finish.id.value}-radius"
        native = m.input(id)
        _      <- m.page.fill(s"#t-$id", max.toString)
        _      <- m.ctrl.settled
        stored <- m.ctrl.draft.get.map(_.components.head.finishes.find(_.finishId == finish.id).flatMap(_.params))
        _      <- m.page.fill(s"#t-$id", (max + 1).toString)
        _      <- blur(native)
        after  <- m.ctrl.draft.get.map(_.components.head.finishes.find(_.finishId == finish.id).flatMap(_.params))
      yield
        assert(stored.collect { case FinishParams.RoundCorners(_, r) => r } == Some(max))
        assert(after == stored && native.value == (max + 1).toString)
        assert(m.page.find(s"#t-$id-error").isDefined)
        assert(m.input(id) eq native)
    }
  }

  "Email order" - {
    "asks for a valid recipient before opening the mail client" in {
      for
        runtime <- SampleShowcaseRuntime.make()
        i18n    <- CalculatorTranslations.init(Language.En)
        sent    <- Ref.make(List.empty[(String, String, String)])
        ui      <- CalculatorView.render(
          runtime.storefront,
          i18n,
          "one",
          onOpenMailto = (to, subject, body) => sent.update((to, subject, body) :: _)
        )
        page <- Dom.mount(ui)
        ready = ZIO.succeed(page.text.contains("Request Quote"))
        _ <- (ZIO.sleep(5.millis) *> ready).repeatUntil(identity).timeout(5.seconds)
        _ <- page.clickText("button", "Request Quote")
        native = page.get("#one-email-recipient")
        _     <- page.fill("#one-email-recipient", "orders@")
        _     <- page.clickText("button", "Open in Email Client")
        none  <- sent.get
        focus <- ZIO.succeed(dom.document.activeElement)
        issue = page.get("#one-email-recipient-error").textContent
        _ <- i18n.setLanguage(Language.Cs)
        czech = page.get("#one-email-recipient-error").textContent
        _    <- page.fill("#one-email-recipient", "print@example.com")
        _    <- page.fill("#one-email-name", "Jan")
        _    <- page.clickText("button", "Otevřít v e-mailovém klientu")
        mail <- sent.get
      yield
        assert(none.isEmpty && (focus eq native))
        assert(issue == "Enter a valid email address" && czech == "Zadejte platný e-mail")
        assert(page.get("#one-email-recipient") eq native)
        assert(mail.size == 1 && mail.head._1 == "print@example.com")
        assert(mail.head._2.startsWith("Poptávka tisku") && mail.head._3.startsWith("From: Jan\n\n"))
    }

    "each mount has its own ids" in {
      val prefixes =
        List("#calculator-root", "#calc-2", ".calc", "div.calc", "#a.b", "#a-b").map(CalculatorBoot.idPrefix)
      assert(prefixes.head == "calc-calculator-root")
      assert(prefixes.distinct == prefixes && prefixes.forall(_.matches("[A-Za-z0-9_-]+")))
    }
  }
