package mpbuilder.kitcatalog.pages

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Fields working together; also the page `scripts/kit-browser-check.scala` tests submitting on. */
object FormPage:

  val page: CatalogPage = CatalogPage(
    "form",
    "Form",
    Icon.FileText,
    "Submitting shows the errors of all fields and focuses the first one. The action gets parsed values, never raw text.",
    content(using _)
  )

  private val TakenEmail = "eva@example.com"

  private def content(using AppI18n[Locale]): UI =
    UI.fragment(short, long, code)

  private def short(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val name  = FormField.text("form-name", Rule.required)
    val email = FormField.text("form-email", Rule.email)
    val phone = FormField.text("form-phone", Rule.optional(Rule.phone))
    val form  = Form(name, email, phone)
    val sent  = VarRef("")

    val submit = form.submit(
      for
        n <- name.valid
        e <- email.valid
        p <- phone.valid
      yield (n, e, p)
    ) { (n, e, p) =>
      ZIO.sleep(700.millis) *> {
        if e == TakenEmail then email.fail(FieldIssue.App("email-taken", Map("email" -> e)))
        else sent.set(s"$n, $e, ${p.getOrElse("—")}")
      }
    }
    block("Form", s"$TakenEmail is refused by the “server” after a moment.")(
      stage(
        FormLayout.form(submit)(
          TextField(name, t("name"))(
            _.required,
            _.clearable,
            _.placeholder <-- t("name-placeholder"),
            autoComplete := "name"
          ),
          TextField(email, t("email"))(
            _.email,
            _.required,
            _.clearable,
            _.icon := Icon.Mail,
            autoComplete := "email"
          ),
          TextField(phone, t("phone"))(_.phone, _.clearable, _.icon := Icon.Phone, autoComplete := "tel"),
          FormLayout.actions(
            Button(t("save"))(_.primary, _.submit, _.busy <-- form.busy, idAttr := "form-save"),
            Button(t("reset"))(idAttr := "form-reset", onClick.run(form.reset *> sent.set("")))
          )
        )
      ),
      div(
        idAttr    := "form-result",
        aria.live := "polite",
        child.text <-- sent.signal.flatMapSwitch(s => if s.isEmpty then Val("") else t("saved", Map("value" -> s)))
      )
    )
  end short

  private def long(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val name    = FormField.text("long-name", Rule.required)
    val email   = FormField.text("long-email", Rule.email)
    val street  = FormField.text("long-street", Rule.required)
    val postal  = FormField.text("long-code", Rule.required)
    val city    = FormField.text("long-city", Rule.required)
    val form    = Form(name, email, street, postal, city)
    val stored  = VarRef(0)
    val command =
      for
        n <- name.valid
        e <- email.valid
        s <- street.valid
        p <- postal.valid
        c <- city.valid
      yield (n, e, s, p, c)

    block(
      "Sections, rows and error summary",
      "For long forms: the summary lists what to correct; a click moves there."
    )(
      div(
        cls := "kit-stage-wide",
        FormLayout.form(form.submit(command)(_ => stored.update(_ + 1)))(
          ErrorSummary(form)(
            name   -> t("name"),
            email  -> t("email"),
            street -> t("street"),
            postal -> t("postal-code"),
            city   -> t("city")
          ),
          FormLayout.section(t("section-contact"))(
            FormLayout.row(
              TextField(name, t("name"))(_.required, autoComplete            := "name"),
              TextField(email, t("email"))(_.email, _.required, autoComplete := "email")
            )
          ),
          FormLayout.section(t("section-address"), t("section-address-note"))(
            TextField(street, t("street"))(_.required, autoComplete := "street-address"),
            FormLayout.row(
              FormLayout.cell(1)(TextField(postal, t("postal-code"))(_.required, _.mask := "999 99")),
              FormLayout.cell(3)(TextField(city, t("city"))(_.required))
            )
          ),
          FormLayout.actions(
            Button(t("save"))(_.primary, _.submit, _.busy <-- form.busy, idAttr := "long-save"),
            Button(t("reset"))(onClick.run(form.reset))
          )
        )
      ),
      div(idAttr := "long-result", child.text <-- stored.signal.map(n => s"Submitted $n×"))
    )
  end long

  private def code: UI = block("Code")(
    snippet(
      """val name  = FormField.text("name", Rule.required)
        |val email = FormField.text("email", Rule.email)
        |val phone = FormField.text("phone", Rule.optional(Rule.phone))
        |val form  = Form(name, email, phone)
        |
        |val submit = form.submit(
        |  for
        |    n <- name.valid
        |    e <- email.valid
        |    p <- phone.valid
        |  yield Contact(n, e, p)
        |) { contact =>
        |  save(contact) // on "already used": email.fail(FieldIssue.App("email-taken"))
        |}
        |
        |FormLayout.form(submit)(
        |  ErrorSummary(form)(name -> t("name"), email -> t("email"), phone -> t("phone")),
        |  FormLayout.section(t("contact"))(
        |    TextField(name, t("name"))(_.required),
        |    FormLayout.row(
        |      FormLayout.cell(2)(TextField(email, t("email"))(_.email, _.required)),
        |      FormLayout.cell(1)(TextField(phone, t("phone"))(_.phone))
        |    )
        |  ),
        |  FormLayout.actions(Button(t("save"))(_.primary, _.submit, _.busy <-- form.busy))
        |)""".stripMargin
    )
  )
end FormPage
