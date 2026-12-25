package mpbuilder.kitcatalog.pages

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

/** Fields working together; also the page `scripts/kit-browser-check.scala` tests submitting on. */
object FormPage:

  val page: CatalogPage = CatalogPage(
    "form",
    "Form",
    Icon.FileText,
    "Submitting shows the errors of all fields and focuses the first one. The action gets parsed values, never raw text.",
    content
  )

  private val TakenEmail = "eva@example.com"

  private def content(env: CatalogEnv): UI < Async =
    given i18n: AppI18n[Locale] = env.i18n
    def t(key: String)          = i18n.t(key)
    for
      name  <- FormField.text("form-name", Rule.required)
      email <- FormField.text("form-email", Rule.email)
      phone <- FormField.text("form-phone", Rule.optional(Rule.phone))
      form  <- Form.init(env.loaders)(name, email, phone)
      sent  <- Signal.initRef("")
    yield
      val submit: Unit < Async =
        form.submit(for n <- name.valid; e <- email.valid; p <- phone.valid yield (n, e, p)) { (n, e, p) =>
          Async.sleep(700.millis).andThen {
            if e == TakenEmail then email.fail(FieldIssue.App("email-taken", Map("email" -> e)))
            else sent.set(s"$n, $e, ${p.getOrElse("—")}")
          }
        }
      UI.fragment(
        block("Form", s"$TakenEmail is refused by the “server” after a moment.")(
          div.cssClass("kit-stage")(
            FormLayout.form(submit)(
              TextField(name, t("name")).required.clearable.placeholder(t("name-placeholder")).autocomplete("name").ui,
              TextField(email, t("email")).email.required.clearable.icon(Icon.Mail).autocomplete("email").ui,
              TextField(phone, t("phone")).phone.clearable.icon(Icon.Phone).autocomplete("tel").ui,
              div.cssClass("kit-row")(
                form.busy.render(busy =>
                  button
                    .id("form-save")
                    .cssClass("mp-btn mp-btn-primary")
                    .disabled(busy)(t(if busy then "saving" else "save"))
                ),
                button.notSubmit
                  .id("form-reset")
                  .cssClass("mp-btn mp-btn-secondary")
                  .onClick(form.reset.andThen(sent.set("")))(t("reset"))
              )
            )
          ),
          div
            .id("form-result")
            .aria("live", "polite")(
              sent.render(s => (if s.isEmpty then UI.empty else span(i18n.t("saved", Dict("value" -> s)))): UI)
            )
        ),
        block("Code")(
          snippet(
            """name  <- FormField.text("name", Rule.required)
              |email <- FormField.text("email", Rule.email)
              |phone <- FormField.text("phone", Rule.optional(Rule.phone))
              |form  <- Form.init(loaders)(name, email, phone)
              |
              |val submit =
              |  form.submit(for n <- name.valid; e <- email.valid; p <- phone.valid yield (n, e, p)) { (n, e, p) =>
              |    save(n, e, p) // on "already used": email.fail(FieldIssue.App("email-taken"))
              |  }
              |
              |FormLayout.form(submit)(
              |  TextField(name, t("name")).required.ui,
              |  ...
              |)""".stripMargin
          )
        )
      )
end FormPage
