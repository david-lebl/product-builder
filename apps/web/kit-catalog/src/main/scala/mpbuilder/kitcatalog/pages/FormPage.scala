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

      contact <- FormField.text("long-name", Rule.required)
      mail    <- FormField.text("long-email", Rule.email)
      street  <- FormField.text("long-street", Rule.required)
      code    <- FormField.text("long-code", Rule.required)
      city    <- FormField.text("long-city", Rule.required)
      long    <- Form.init(env.loaders)(contact, mail, street, code, city)
      stored  <- Signal.initRef(0)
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
        block(
          "Sections, rows and error summary",
          "For long forms: the summary lists what to correct; a click moves there."
        )(
          div.cssClass("kit-stage-wide")(
            FormLayout.form(
              long.submit(
                for _ <- contact.valid; _ <- mail.valid; _ <- street.valid; _ <- code.valid; _ <- city.valid yield ()
              )(_ => stored.updateAndGet(_ + 1).unit)
            )(
              ErrorSummary(long)(
                contact -> t("name"),
                mail    -> t("email"),
                street  -> t("street"),
                code    -> t("postal-code"),
                city    -> t("city")
              ),
              FormLayout.section(t("section-contact"))(
                FormLayout.row(
                  TextField(contact, t("name")).required.autocomplete("name").ui,
                  TextField(mail, t("email")).email.required.autocomplete("email").ui
                )
              ),
              FormLayout.section(t("section-address"), t("section-address-note"))(
                TextField(street, t("street")).required.autocomplete("street-address").ui,
                FormLayout.row(
                  FormLayout.cell(1)(TextField(code, t("postal-code")).required.mask("999 99").ui),
                  FormLayout.cell(3)(TextField(city, t("city")).required.ui)
                )
              ),
              FormLayout.actions(
                button.id("long-save").cssClass("mp-btn mp-btn-primary")(t("save")),
                button.notSubmit
                  .cssClass("mp-btn mp-btn-secondary")
                  .onClick(long.reset)(t("reset"))
              )
            )
          ),
          div.id("long-result")(stored.map(n => s"Submitted $n×"))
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
              |  ErrorSummary(form)(name -> t("name"), email -> t("email"), phone -> t("phone")),
              |  FormLayout.section(t("contact"))(
              |    TextField(name, t("name")).required.ui,
              |    FormLayout.row(
              |      FormLayout.cell(2)(TextField(email, t("email")).email.required.ui),
              |      FormLayout.cell(1)(TextField(phone, t("phone")).phone.ui)
              |    )
              |  ),
              |  FormLayout.actions(...)
              |)""".stripMargin
          )
        )
      )
end FormPage
