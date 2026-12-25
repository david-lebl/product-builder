package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import mpbuilder.ui.kit.components.Badges.BadgeTone
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.{Badges, Button, Controls, FormLayout, NumberField, SelectField, TextArea, TextField}
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form, Rule, ValidateMode}
import mpbuilder.ui.kit.reactive.*
import zio.*

/** A real multi-field form: parsed fields, the three validation modes, focus on the first invalid field, a busy
  * submit, a cross-field rule and a server rejection.
  */
object FormsSection extends CatalogSection:

  val id   = "forms"
  val icon = Icon.CheckCircle

  /** The command the form builds once every field is valid. */
  private final case class Order(name: String, email: String, quantity: Int, paper: Paper, note: String)

  private val TakenEmail = "taken@example.com"

  def demos(using I18n): Seq[HtmlElement] = Seq(orderForm)

  private def orderForm(using i18n: I18n): HtmlElement =
    val mode = VarRef(ValidateMode.OnBlur)
    Demo(
      "forms-order",
      """val email = Field("email", "", Rule.required.andThen(Rule.email), ValidateMode.OnBlur)
        |val form  = Form(name, email, quantity, paper, note)
        |form.submit(
        |  for
        |    n <- name.result; e <- email.result; q <- quantity.result; p <- paper.result; t <- note.result
        |    _ <- Either.cond(q <= 500 || t.nonEmpty, (), FieldIssue.App("bulk-needs-note"))   // cross-field
        |  yield Order(n, e, q, p, t)
        |)(order => server.send(order).catchAll(issue => email.reject(issue)))""",
      None,
      Some("forms-order-note")
    )(
      div(
        cls := "kc-stack",
        div(
          cls := "kc-row",
          span(cls := "kc-labelled-label", child.text <-- i18n.t("forms-mode")),
          child <-- mode.signal.combineWithFn(i18n.locale)((current, _) => modeSwitch(current, mode))
        ),
        // Switching the mode builds a new form: a field's mode is fixed when it is created.
        child <-- mode.signal.distinct.map(form)
      )
    )

  private def modeSwitch(current: ValidateMode, mode: VarRef[ValidateMode])(using i18n: I18n): Node =
    Controls.segmented[ValidateMode](
      ValidateMode.values.toSeq.map(m => m -> span(m.toString)),
      current,
      mode.set,
      ariaLabel = i18n.nowSync("forms-mode")
    )

  private def form(mode: ValidateMode)(using i18n: I18n): HtmlElement =
    val name     = Field("catalog-forms-name", "", Rule.required.andThen(Rule.minLength(2)), mode)
    val email    = Field("catalog-forms-email", "", Rule.required.andThen(Rule.email), mode)
    val quantity = Field("catalog-forms-quantity", "100", Rule.int.andThen(Rule.between(1, 1000)), mode)
    val paper    = Field("catalog-forms-paper", Option.empty[Paper], Rule.chosen[Paper], mode)
    val note     = Field("catalog-forms-note", "", Rule.trimmed.andThen(Rule.maxLength(120)), mode)
    val form     = Form(name, email, quantity, paper, note)
    val sent     = VarRef(Option.empty[Order])

    // The simulated server: slow, and knows one e-mail address that is already registered.
    def send(order: Order): UIO[Unit] =
      ZIO.sleep(900.millis) *>
        (if order.email.equalsIgnoreCase(TakenEmail) then
           email.reject(FieldIssue.App("forms-err-taken", Map("email" -> order.email))) *> email.focus
         else sent.set(Some(order)))

    def command: Either[FieldIssue, Order] =
      for
        n <- name.result
        e <- email.result
        q <- quantity.result
        p <- paper.result
        t <- note.result
        _ <- Either.cond(q <= 500 || t.nonEmpty, (), FieldIssue.App("forms-err-bulk-note"): FieldIssue)
      yield Order(n, e, q, p, t)

    val validCount = Signal.combineSeq(Seq(name, email, quantity, paper, note).map(_.isValid)).map(_.count(identity))

    FormLayout.form(sent.set(None) *> form.submit(command)(send))(
      FormLayout.grid(2)(
        TextField(name).label(i18n.t("field-name")).required.placeholder(i18n.t("field-name-ph")).ui,
        TextField.email(email).label(i18n.t("field-email")).required.helper(i18n.t("forms-email-help")).ui,
        NumberField(quantity)
          .label(i18n.t("field-quantity"))
          .required
          .stepper
          .min(BigDecimal(1))
          .max(BigDecimal(1000))
          .step(BigDecimal(50))
          .suffix(i18n.t("unit-pcs"))
          .ui,
        SelectField(paper, Paper.values.toSeq)(p => i18n.t(s"paper-${p.key}")).label(i18n.t("field-paper")).required.ui,
        TextArea(note).label(i18n.t("field-note")).counter(120).rows(2).ui.amend(FormLayout.fullRow)
      ),
      FormLayout.issue(form.issue),
      child.maybe <-- sent.signal.map(_.map(success)),
      FormLayout.actions(
        Button(i18n.t("forms-try-taken"), email.set(TakenEmail)).ghost.small.ui,
        Button(i18n.t("forms-try-bulk"), quantity.set("600")).ghost.small.ui,
        Button(i18n.t("forms-reset"), form.reset *> sent.set(None)).ghost.ui,
        Button.submit(i18n.t("forms-submit")).primary.icon(Icon.Check).loading(form.busy).ui
      ),
      Demo.stateLine(
        validCount.combineWithFn(form.busy)((valid, busy) => s"valid=$valid/5  busy=$busy  mode=$mode")
      )
    )

  private def success(order: Order)(using i18n: I18n): HtmlElement =
    div(
      cls  := "kc-success",
      role := "status",
      Badges.badge("OK", BadgeTone.Emerald),
      span(
        child.text <-- i18n.t(
          "forms-success",
          Map(
            "quantity" -> order.quantity,
            "paper"    -> i18n.nowSync(s"paper-${order.paper.key}"),
            "email"    -> order.email
          )
        )
      )
    )
