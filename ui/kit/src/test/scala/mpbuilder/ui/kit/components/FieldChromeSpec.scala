package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.KitI18n
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import zio.*

object FieldChromeSpec extends ZSpec:

  private def view(field: Field[String, ?], settings: FieldSettings)(using AppI18n[?]): HtmlElement =
    FieldChrome.render(field.id, settings, field.visibleIssue)(
      input(FieldChrome.control(field.id, settings, field.visibleIssue))
    )

  "FieldChrome" - {
    "ties label, helper and issue to the control, and re-translates them in place" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val email                   = Field("email", "", Rule.required.andThen(Rule.email))
      val settings                = FieldSettings(
        label = Some(i18n.t("email")),
        required = Val(true),
        helper = Some(i18n.t("hint")),
        tooltip = Some(i18n.t("hint"))
      )
      for
        page <- Dom.mount(view(email, settings))
        control = page.get("input")
        quiet   = (control.getAttribute("aria-invalid"), control.getAttribute("aria-describedby"))
        _ <- email.set("x") *> email.touch
        invalid = (control.getAttribute("aria-invalid"), control.getAttribute("aria-describedby"))
        english = page.get("#email-error").textContent
        _ <- i18n.setLanguage("cs")
        czech = (page.get("label").textContent, page.get("#email-error").textContent)
        _ <- email.reject(FieldIssue.App("err-taken", Map("email" -> "x")))
      yield
        assert(page.get("label").getAttribute("for") == "email")
        assert(control.getAttribute("aria-required") == "true")
        assert(quiet == ("false", "email-helper"))
        assert(invalid == ("true", "email-error"))
        assert(page.get("#email-helper").hasAttribute("hidden"))
        assert(english == "Enter a valid email address")
        assert(czech == ("E-mail*", "Zadejte platný e-mail"))
        assert(page.get("#email-error").textContent == "x je už registrovaný")
        assert(page.get("#email-tooltip").textContent == "Nikomu ho nedáme")
        assert(page.get(".mp-help-btn").getAttribute("aria-describedby") == "email-tooltip")
        assert(page.get("input") eq control)
    }

    "keeps the helper beside the issue when asked to" in {
      given AppI18n[String] = KitI18n.make()
      val email             = Field("email", "", Rule.required)
      for
        page <- Dom.mount(view(email, FieldSettings(helper = Some(Val("Hint")), keepHelperOnIssue = true)))
        _    <- email.touch
      yield
        assert(!page.get("#email-helper").hasAttribute("hidden"))
        assert(page.get("input").getAttribute("aria-describedby") == "email-error email-helper")
    }
  }

  "FormLayout" - {
    "shows a form's own issue as an alert while there is one" in {
      given AppI18n[String] = KitI18n.make()
      val form              = Form()
      for
        page <- Dom.mount(div(FormLayout.issue(form.issue)))
        before = page.find("[role=alert]")
        _ <- form.reject(FieldIssue.App("err-taken", Map("email" -> "a@b.cz")))
        shown = page.get("[role=alert]").textContent
        _ <- form.reset
      yield
        assert(before.isEmpty)
        assert(shown == "a@b.cz is already registered")
        assert(page.find("[role=alert]").isEmpty)
    }
  }
