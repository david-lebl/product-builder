package mpbuilder.kitcatalog

import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.i18n.{AppI18n, Ftl, Locale}
import mpbuilder.ui.kit.theme.ThemeController
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object KitCatalogSpec extends ZSpec:

  private val Miss = AppI18n.MissOpen.toString

  private def app: URIO[Scope, (I18n, Dom.Page)] =
    val i18n = CatalogTranslations.make(Lang.En)
    for
      theme <- ThemeController.make()
      page  <- Dom.mount(CatalogApp.view(i18n, theme, i18n.setLanguage))
    yield (i18n, page)

  private def until(condition: => Boolean): UIO[Unit] =
    ZIO.succeed(condition).flatMap(done => if done then ZIO.unit else ZIO.sleep(25.millis) *> until(condition))

  private def focusedId: String = Option(dom.document.activeElement).map(_.id).getOrElse("")

  "the catalog" - {
    "lists every registered section once, in the navigation and on the page" in {
      for (_, page) <- app
      yield
        val ids = Sections.all.map(_.id)
        assert(ids.distinct == ids)
        assert(page.all("a.kc-nav-link").map(_.getAttribute("href")) == ids.map(id => s"#$id"))
        ids.foreach { id =>
          assert(page.find(s"section#$id").isDefined, s"section $id")
          assert(page.all(s"section#$id .kc-demo").nonEmpty, s"demos of $id")
        }
    }

    "every demo shows a title and its code" in {
      for (_, page) <- app
      yield page.all(".kc-demo").foreach { demo =>
        assert(demo.querySelector(".kc-demo-title").textContent.nonEmpty)
        assert(demo.querySelector(".kc-demo-code code").textContent.nonEmpty)
      }
    }

    "has EN and CS bundles with the same keys" in {
      val keys = CatalogTranslations.bundles.view.mapValues(Ftl.parse(_).keySet).toMap
      ZIO.succeed {
        assert(
          (keys(Locale("en")) -- keys(Locale("cs"))).isEmpty,
          s"missing in cs: ${keys(Locale("en")) -- keys(Locale("cs"))}"
        )
        assert(
          (keys(Locale("cs")) -- keys(Locale("en"))).isEmpty,
          s"missing in en: ${keys(Locale("cs")) -- keys(Locale("en"))}"
        )
      }
    }

    "has no missing translation in either language, in text or attributes" in {
      for
        (_, page) <- app
        english = page.html
        _ <- page.clickText(".mp-seg-btn", "CS")
        czech = page.html
        _ <- page.clickText(".mp-seg-btn", "EN")
      yield
        assert(!english.contains(Miss))
        assert(!czech.contains(Miss))
        assert(czech.contains("Vstupy"))
        assert(page.text.contains("Inputs"))
    }

    "switches the theme in the document" in {
      for (_, page) <- app
      yield assert(page.all(".kc-theme .mp-seg-btn").size == 3)
    }
  }

  "the form demo" - {
    "reveals every issue on submit and focuses the first invalid field" in {
      for
        (_, page) <- app
        _         <- page.click("button[type=submit]")
      yield
        assert(page.get("#catalog-forms-name-error").textContent.nonEmpty)
        assert(page.get("#catalog-forms-email-error").textContent.nonEmpty)
        assert(page.find("#catalog-forms-quantity-error").isEmpty)
        assert(focusedId == "catalog-forms-name")
    }

    "keeps the same input while typing and re-translates its issue" in {
      for
        (_, page) <- app
        before = page.get("#catalog-forms-email")
        _ <- page.fill("#catalog-forms-email", "jana")
        _ <- ZIO.succeed(page.get("#catalog-forms-email").dispatchEvent(new dom.FocusEvent("blur"))) *> Dom.idle
        english = page.get("#catalog-forms-email-error").textContent
        _ <- page.clickText(".mp-seg-btn", "CS")
        czech = page.get("#catalog-forms-email-error").textContent
        _ <- page.clickText(".mp-seg-btn", "EN")
      yield
        assert(page.get("#catalog-forms-email") eq before)
        assert(english != czech)
        assert(!czech.contains(Miss))
    }

    "shows a rule across fields as the issue of the whole form" in {
      for
        (_, page) <- app
        _         <- fillValid(page)
        _         <- page.click(".kc-demo-live .mp-form-actions button:nth-child(2)")
        _         <- page.click("button[type=submit]")
      yield
        assert(page.get(".mp-form-issue").textContent.contains("500"))
        assert(page.find(".kc-success").isEmpty)
    }

    "rejects a taken e-mail from the server, then accepts another one" in {
      for
        (_, page) <- app
        _         <- fillValid(page)
        _         <- page.click(".kc-demo-live .mp-form-actions button:nth-child(1)")
        // not `page.click`: that waits for the simulated server, and the button is busy only until then
        busy <- ZIO.succeed {
          page.get("button[type=submit]").click(); page.get("button[type=submit]").hasAttribute("disabled")
        }
        _ <- until(page.find("#catalog-forms-email-error").exists(_.textContent.contains("taken@example.com")))
        _ <- page.fill("#catalog-forms-email", "jana@example.com")
        _ <- page.click("button[type=submit]")
        _ <- until(page.find(".kc-success").isDefined)
      yield
        assert(busy)
        assert(page.get(".kc-success").textContent.contains("jana@example.com"))
        assert(page.find("#catalog-forms-email-error").isEmpty)
    }

    "builds a fresh form when the validate mode changes" in {
      for
        (_, page) <- app
        _         <- page.fill("#catalog-forms-name", "J")
        _         <- page.clickText(".kc-demo-live .mp-seg-btn", "Live")
        _         <- page.fill("#catalog-forms-name", "J")
      yield assert(page.get("#catalog-forms-name-error").textContent.nonEmpty)
    }
  }

  "the choices" - {
    "tick every paper through the indeterminate select-all box" in {
      for
        (_, page) <- app
        partly = page.get("#catalog-choices-all").asInstanceOf[dom.HTMLInputElement].indeterminate
        _ <- page.click("#catalog-choices-all")
        ticked = page.all("input[name=catalog-choices-papers]").map(_.asInstanceOf[dom.HTMLInputElement].checked)
      yield
        assert(partly)
        assert(ticked == List(true, true, true, true))
        assert(!page.get("#catalog-choices-all").asInstanceOf[dom.HTMLInputElement].indeterminate)
    }

    "pick a delivery card" in {
      for
        (_, page) <- app
        _         <- page.click("input[name=catalog-choices-delivery][type=radio]:not(:checked)")
      yield assert(page.get("#choices .kc-demo-state").textContent.nonEmpty)
    }
  }

  "the overlays" - {
    "open a dialog and close it with Escape, giving back the scroll lock" in {
      for
        (_, page) <- app
        _         <- page.clickText("#overlays button", "Lg")
        opened = page.find("#catalog-overlays-dialog-lg").isDefined
        locked = dom.document.body.style.overflow
        _ <- ZIO.succeed(
          dom.document.dispatchEvent(
            new dom.KeyboardEvent("keydown", new dom.KeyboardEventInit { key = "Escape"; bubbles = true })
          )
        ) *> Dom.idle
      yield
        assert(opened)
        assert(locked == "hidden")
        assert(page.find("#catalog-overlays-dialog-lg").isEmpty)
        assert(dom.document.body.style.overflow == "")
    }

    "validate the dialog form, then save it and toast" in {
      for
        (_, page) <- app
        _         <- page.clickText("#overlays button", "Invite a colleague")
        _         <- page.clickText("#catalog-overlays-form button", "Send invitation")
        issues  = page.all("#catalog-overlays-form .mp-field-error").size
        focused = focusedId
        _ <- page.fill("#catalog-overlays-name", "Jana")
        _ <- page.fill("#catalog-overlays-email", "jana@example.com")
        _ <- page.clickText("#catalog-overlays-form button", "Send invitation")
      yield
        assert(issues == 2)
        assert(focused == "catalog-overlays-name")
        assert(page.find("#catalog-overlays-form").isEmpty)
        assert(page.get(".mp-toast-stack").textContent.contains("Invitation sent to Jana."))
    }
  }

  "the feedback" - {
    "dismisses an alert and shows it again" in {
      for
        (_, page) <- app
        _         <- page.clickText("#feedback button", "Show it again")
        before = page.text.contains("Delivery delays")
        _ <- page.click("#feedback .mp-alert-warning .mp-icon-btn")
        gone = !page.get("#feedback").textContent.contains("Delivery delays")
        _ <- page.clickText("#feedback button", "Show it again")
      yield
        assert(before)
        assert(gone)
        assert(page.get("#feedback").textContent.contains("Delivery delays"))
    }

    "shows a toast and runs its action, which dismisses it" in {
      for
        (_, page) <- app
        _         <- page.clickText("#feedback button", "Toast with an action")
        shown = page.get(".mp-toast-stack").textContent.contains("Order deleted.")
        _ <- page.click(".mp-toast-action")
      yield
        assert(shown)
        assert(page.all("#feedback .kc-demo-state").exists(_.textContent.contains("restored")))
        assert(!page.get(".mp-toast-stack").textContent.contains("Order deleted."))
    }
  }

  "the icon gallery" - {
    "filters by name and names the chosen call" in {
      for
        (_, page) <- app
        all = page.all(".kc-icon-tile").size
        _ <- page.fill("#catalog-icons-search", "cart")
        _ <- page.click(".kc-icon-tile")
      yield
        assert(all > 50)
        assert(page.all(".kc-icon-tile").map(_.textContent) == List("Cart"))
        assert(page.get("#icons .kc-demo-state").textContent.contains("Icons(Icon.Cart)"))
    }
  }

  private def fillValid(page: Dom.Page): UIO[Unit] =
    page.fill("#catalog-forms-name", "Jana") *>
      page.fill("#catalog-forms-email", "jana@example.com") *>
      ZIO.succeed(page.get("#catalog-forms-paper").asInstanceOf[dom.HTMLSelectElement].value = "0") *>
      page.fill("#catalog-forms-paper", "0")
