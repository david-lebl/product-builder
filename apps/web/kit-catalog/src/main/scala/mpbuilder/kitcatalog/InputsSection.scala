package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.{FieldSize, NumberField, SelectField, TextArea, TextField}
import mpbuilder.ui.kit.form.{Field, FieldIssue, Rule}
import mpbuilder.ui.kit.reactive.*

object InputsSection extends CatalogSection:

  val id   = "inputs"
  val icon = Icon.Pencil

  def demos(using I18n): Seq[HtmlElement] =
    Seq(textField, presets, addons, sizes, states, numbers, textAreas, selects)

  private def textField(using i18n: I18n): HtmlElement =
    val name = Field("catalog-inputs-name", "", Rule.required.andThen(Rule.minLength(2)))
    Demo(
      "inputs-text",
      """val name = Field("name", "", Rule.required.andThen(Rule.minLength(2)))
        |TextField(name).label(i18n.t("name")).required
        |  .helper(i18n.t("name-help")).placeholder("Jana Nováková").ui""",
      Some(name.parsed.map(_.toString)),
      Some("inputs-text-note")
    )(
      TextField(name)
        .label(i18n.t("field-name"))
        .required
        .tooltip(i18n.t("field-name-tip"))
        .helper(i18n.t("field-name-help"))
        .placeholder(i18n.t("field-name-ph"))
        .ui
    )

  private def presets(using i18n: I18n): HtmlElement =
    val email    = Field("catalog-inputs-email", "", Rule.required.andThen(Rule.email))
    val password = Field("catalog-inputs-password", "", Rule.required.andThen(Rule.minLength(8)))
    val phone    = Field("catalog-inputs-phone", "", Rule.phone.optional)
    val query    = VarRef("")
    Demo(
      "inputs-presets",
      """TextField.email(email).label("E-mail").required
        |TextField.password(password).autoComplete("new-password")
        |TextField.phone(phone)            // filters the keys, optional
        |TextField.search(query, "search") // clearable, role=searchbox""",
      Some(email.parsed.combineWithFn(phone.parsed, query.signal)((e, p, q) => s"email=$e  phone=$p  query=\"$q\"")),
      Some("inputs-presets-note")
    )(
      div(
        cls := "kc-grid",
        TextField.email(email).label(i18n.t("field-email")).required.ui,
        TextField.password(password).label(i18n.t("field-password")).autoComplete("new-password").required.ui,
        TextField.phone(phone).label(i18n.t("field-phone")).helper(i18n.t("field-optional")).ui,
        TextField
          .search(query, "catalog-inputs-search")
          .label(i18n.t("field-search"))
          .placeholder(i18n.t("field-search"))
          .ui
      )
    )

  private def addons(using i18n: I18n): HtmlElement =
    val site   = VarRef("example")
    val city   = VarRef("Praha")
    val slogan = VarRef("Print what you imagine")
    val digits = VarRef("")
    Demo(
      "inputs-addons",
      """TextField.of(site, "site").icon(Icon.Globe).prefix("https://").suffix(".cz")
        |TextField.of(city, "city").clearable.iconEnd(Icon.Pencil)
        |TextField.of(slogan, "slogan").maxLength(40).counter(30)  // counter over 30 turns red""",
      Some(
        site.signal.combineWithFn(city.signal, slogan.signal)((a, b, c) =>
          s"site=\"$a\"  city=\"$b\"  slogan=${c.length} chars"
        )
      ),
      None
    )(
      div(
        cls := "kc-grid",
        TextField
          .of(site, "catalog-inputs-site")
          .label(i18n.t("field-site"))
          .icon(Icon.Globe)
          .prefix("https://")
          .suffix(".cz")
          .ui,
        TextField.of(city, "catalog-inputs-city").label(i18n.t("field-city")).clearable.iconEnd(Icon.Pencil).ui,
        TextField.of(slogan, "catalog-inputs-slogan").label(i18n.t("field-slogan")).maxLength(40).counter(30).ui,
        TextField
          .of(digits, "catalog-inputs-token")
          .label(i18n.t("field-filter"))
          .inputFilter(mpbuilder.ui.kit.components.InputFilter.Digits)
          .helper(i18n.t("field-filter-help"))
          .ui
      )
    )

  private def sizes(using i18n: I18n): HtmlElement =
    val value = VarRef("")
    Demo(
      "inputs-sizes",
      """TextField.of(value, "a").small   // 32 px
        |TextField.of(value, "b")         // 40 px
        |TextField.of(value, "c").large   // 48 px""",
      Some(value.signal.map(v => s"\"$v\"")),
      None
    )(
      div(
        cls := "kc-stack",
        TextField
          .of(value, "catalog-inputs-sm")
          .small
          .ariaLabel(i18n.t("size-small"))
          .placeholder(i18n.t("size-small"))
          .icon(Icon.Search)
          .ui,
        TextField
          .of(value, "catalog-inputs-md")
          .ariaLabel(i18n.t("size-medium"))
          .placeholder(i18n.t("size-medium"))
          .icon(Icon.Search)
          .ui,
        TextField
          .of(value, "catalog-inputs-lg")
          .large
          .ariaLabel(i18n.t("size-large"))
          .placeholder(i18n.t("size-large"))
          .icon(Icon.Search)
          .ui
      )
    )

  private def states(using i18n: I18n): HtmlElement =
    val disabled = VarRef("Locked")
    val readOnly = VarRef("Read only")
    val invalid  = VarRef("???")
    val custom   = VarRef("abc")
    Demo(
      "inputs-states",
      """TextField.of(v, "a").disabled()
        |TextField.of(v, "b").readOnly()
        |TextField.of(v, "c").issue(Some(FieldIssue.InvalidEmail))
        |TextField.of(v, "d").issue(Some(FieldIssue.App("my-key"))).helper("…").keepHelperOnIssue""",
      None,
      Some("inputs-states-note")
    )(
      div(
        cls := "kc-grid",
        TextField.of(disabled, "catalog-inputs-disabled").label(i18n.t("state-disabled")).disabled().ui,
        TextField.of(readOnly, "catalog-inputs-readonly").label(i18n.t("state-readonly")).readOnly().ui,
        TextField
          .of(invalid, "catalog-inputs-invalid")
          .label(i18n.t("state-invalid"))
          .issue(Some(FieldIssue.InvalidEmail))
          .ui,
        TextField
          .of(custom, "catalog-inputs-custom")
          .label(i18n.t("state-custom"))
          .issue(Some(FieldIssue.App("state-custom-issue")))
          .helper(i18n.t("state-custom-help"))
          .keepHelperOnIssue
          .ui
      )
    )

  private def numbers(using i18n: I18n): HtmlElement =
    val qty    = Field("catalog-inputs-qty", "100", Rule.int.andThen(Rule.between(1, 1000)))
    val width  = Field("catalog-inputs-width", "210,5", Rule.decimal.andThen(Rule.min(BigDecimal(0))))
    val offset = Field("catalog-inputs-offset", "-5", Rule.int)
    Demo(
      "inputs-numbers",
      """val qty = Field("qty", "100", Rule.int.andThen(Rule.between(1, 1000)))
        |NumberField(qty).stepper.min(BigDecimal(1)).max(BigDecimal(1000)).step(BigDecimal(10)).suffix("pcs")
        |NumberField(width).decimal.step(BigDecimal("0.5")).suffix("mm")   // 12,5 and 12.5 both work
        |NumberField(offset).signed""",
      Some(qty.parsed.combineWithFn(width.parsed, offset.parsed)((q, w, o) => s"qty=$q  width=$w  offset=$o")),
      Some("inputs-numbers-note")
    )(
      div(
        cls := "kc-grid",
        NumberField(qty)
          .label(i18n.t("field-quantity"))
          .stepper
          .min(BigDecimal(1))
          .max(BigDecimal(1000))
          .step(BigDecimal(10))
          .suffix(i18n.t("unit-pcs"))
          .ui,
        NumberField(width).label(i18n.t("field-width")).decimal.step(BigDecimal("0.5")).suffix("mm").ui,
        NumberField(offset).label(i18n.t("field-offset")).signed.suffix("mm").ui
      )
    )

  private def textAreas(using i18n: I18n): HtmlElement =
    val note = Field("catalog-inputs-note", "", Rule.trimmed.andThen(Rule.maxLength(120)))
    val free = VarRef("")
    Demo(
      "inputs-textarea",
      """TextArea(note).label("Note").counter(120).rows(3)   // the rule enforces the 120
        |TextArea.of(free, "free").autoResize.rows(2)""",
      Some(note.parsed.map(_.toString)),
      None
    )(
      div(
        cls := "kc-grid",
        TextArea(note).label(i18n.t("field-note")).counter(120).rows(3).helper(i18n.t("field-note-help")).ui,
        TextArea.of(free, "catalog-inputs-free").label(i18n.t("field-autosize")).autoResize.rows(2).ui
      )
    )

  private def selects(using i18n: I18n): HtmlElement =
    val paper    = Field("catalog-inputs-paper", Option.empty[Paper], Rule.chosen[Paper])
    val format   = VarRef("A4")
    val optional = Field("catalog-inputs-optional-paper", Option.empty[Paper], Rule.chosen[Paper])
    val locked   = Field("catalog-inputs-paper-locked", Option(Paper.Matte), Rule.chosen[Paper])
    val formats  = Seq("A3", "A4", "A5", "DL", "Letter", "Legal")
    Demo(
      "inputs-select",
      """val paper = Field("paper", Option.empty[Paper], Rule.chosen[Paper])
        |SelectField(paper, Paper.values.toSeq)(p => i18n.t(s"paper-${p.key}")).required
        |SelectField.of(format, "format", formats)(f => f)
        |  .groupBy(f => i18n.t(if f.startsWith("L") then "group-us" else "group-iso"))""",
      Some(paper.parsed.combineWithFn(format.signal)((p, f) => s"paper=$p  format=$f")),
      Some("inputs-select-note")
    )(
      div(
        cls := "kc-grid",
        SelectField(paper, Paper.values.toSeq)(p => i18n.t(s"paper-${p.key}")).label(i18n.t("field-paper")).required.ui,
        SelectField
          .of(format, "catalog-inputs-format", formats)(f => f)
          .label(i18n.t("field-format"))
          .groupBy(f => i18n.t(if f.startsWith("L") then "format-group-us" else "format-group-iso"))
          .ui,
        SelectField(optional, Paper.values.toSeq)(p => i18n.t(s"paper-${p.key}"))
          .label(i18n.t("field-optional-paper"))
          .clearable
          .ui,
        SelectField(locked, Paper.values.toSeq)(p => i18n.t(s"paper-${p.key}"))
          .label(i18n.t("state-disabled"))
          .disabled()
          .small
          .ui
      )
    )
