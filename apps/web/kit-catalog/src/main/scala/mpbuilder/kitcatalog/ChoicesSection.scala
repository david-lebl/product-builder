package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.{
  Button,
  Checkbox,
  CheckboxGroup,
  ComboBox,
  FieldSize,
  Icons,
  MultiSelect,
  RadioGroup,
  Switch
}
import mpbuilder.ui.kit.form.{Field, Rule}
import mpbuilder.ui.kit.reactive.*
import zio.*

object ChoicesSection extends CatalogSection:

  val id   = "choices"
  val icon = Icon.CheckCircle

  def demos(using I18n): Seq[HtmlElement] =
    Seq(checkbox, group, switches, radios, cards, combo, multi)

  private def paperText(using i18n: I18n): Paper => Text = p => i18n.t(s"paper-${p.key}")

  private def checkbox(using i18n: I18n): HtmlElement =
    val news  = VarRef(true)
    val terms = Field("catalog-choices-terms", false, Rule.checked)
    Demo(
      "choices-checkbox",
      """Checkbox.of(news, "news").label("Newsletter").description("Once a month")
        |val terms = Field("terms", false, Rule.checked)
        |Checkbox(terms).richLabel(span("I agree to the "), a(href := "#", "terms")).required
        |Checkbox.of(v, "x").label("Small").small   // also .disabled(), .readOnly()""",
      Some(news.signal.combineWithFn(terms.parsed)((n, t) => s"news=$n  terms=$t")),
      Some("choices-checkbox-note")
    )(
      div(
        cls := "kc-grid",
        div(
          cls := "kc-stack",
          Checkbox
            .of(news, "catalog-choices-news")
            .label(i18n.t("check-news"))
            .description(i18n.t("check-news-hint"))
            .ui,
          Checkbox.of(VarRef(false), "catalog-choices-small").label(i18n.t("check-small")).small.ui,
          Checkbox.of(VarRef(true), "catalog-choices-disabled").label(i18n.t("state-disabled")).disabled().ui
        ),
        div(
          cls := "kc-stack",
          Checkbox(terms)
            .richLabel(
              span(child.text <-- i18n.t("check-terms-before")),
              a(href := "#choices", cls := "kc-link", child.text <-- i18n.t("check-terms-link"))
            )
            .required
            .ui,
          Demo.row(Button(i18n.t("choices-validate"), terms.reveal.unit).ghost.small.ui)
        )
      )
    )

  private def group(using i18n: I18n): HtmlElement =
    val picked = VarRef(Set(Paper.Matte))
    val all    = Paper.values.toSet
    Demo(
      "choices-group",
      """CheckboxGroup.of(picked, "papers", Paper.values.toSeq)(p => i18n.t(s"paper-${p.key}")).label("Papers")
        |Checkbox.controlled(allPicked, on => picked.set(if on then all else Set.empty), "all")
        |  .label("Select all").indeterminate(somePicked)""",
      Some(picked.signal.map(_.toList.map(_.toString).sorted.mkString("{", ", ", "}"))),
      Some("choices-group-note")
    )(
      Checkbox
        .controlled(
          picked.signal.map(_ == all),
          on => picked.set(if on then all else Set.empty),
          "catalog-choices-all"
        )
        .label(i18n.t("check-all"))
        .indeterminate(picked.signal.map(s => s.nonEmpty && s != all))
        .ui,
      CheckboxGroup
        .of(picked, "catalog-choices-papers", Paper.values.toSeq)(paperText)
        .label(i18n.t("field-paper"))
        .horizontal
        .ui
    )

  private def switches(using i18n: I18n): HtmlElement =
    val notify = VarRef(true)
    val dark   = VarRef(false)
    Demo(
      "choices-switch",
      """Switch.of(notify, "notify").label("Notifications").description("By e-mail")
        |Switch.of(dark, "dark").label("Compact").small""",
      Some(notify.signal.combineWithFn(dark.signal)((n, d) => s"notify=$n  compact=$d")),
      Some("choices-switch-note")
    )(
      div(
        cls := "kc-grid",
        Switch
          .of(notify, "catalog-choices-notify")
          .label(i18n.t("switch-notify"))
          .description(i18n.t("switch-notify-hint"))
          .ui,
        Switch.of(dark, "catalog-choices-compact").label(i18n.t("switch-compact")).small.ui,
        Switch.of(VarRef(true), "catalog-choices-switch-off").label(i18n.t("state-disabled")).disabled().ui
      )
    )

  private def radios(using i18n: I18n): HtmlElement =
    val paper = VarRef(Paper.Gloss)
    val range = VarRef("week")
    val field = Field("catalog-choices-paper-required", Option.empty[Paper], Rule.chosen[Paper])
    Demo(
      "choices-radio",
      """RadioGroup.of(paper, "paper", Paper.values.toSeq)(text).label("Paper")                // vertical
        |RadioGroup.of(range, "range", Seq("day", "week", "month"))(text).horizontal
        |RadioGroup(field, Paper.values.toSeq)(text).required.disableOption(_ == Paper.Recycled)""",
      Some(paper.signal.combineWithFn(range.signal, field.parsed)((p, r, f) => s"paper=$p  range=$r  required=$f")),
      Some("choices-radio-note")
    )(
      div(
        cls := "kc-grid",
        RadioGroup.of(paper, "catalog-choices-paper", Paper.values.toSeq)(paperText).label(i18n.t("field-paper")).ui,
        RadioGroup
          .of(range, "catalog-choices-range", Seq("day", "week", "month"))(k => i18n.t(s"range-$k"))
          .label(i18n.t("btn-range"))
          .horizontal
          .ui,
        div(
          cls := "kc-stack",
          RadioGroup(field, Paper.values.toSeq)(paperText)
            .label(i18n.t("field-paper"))
            .required
            .disableOption(_ == Paper.Recycled)
            .ui,
          Demo.row(Button(i18n.t("choices-validate"), field.reveal.unit).ghost.small.ui)
        )
      )
    )

  private def cards(using i18n: I18n): HtmlElement =
    val delivery = VarRef(Delivery.Courier)
    Demo(
      "choices-cards",
      """RadioGroup.of(delivery, "delivery", Delivery.values.toSeq)(d => i18n.t(s"delivery-${d.key}"))
        |  .cards(3).icon(_.icon).describe(d => i18n.t(s"delivery-${d.key}-eta"))
        |  .trailing(d => i18n.t(s"delivery-${d.key}-price"))""",
      Some(delivery.signal.map(d => s"delivery=$d")),
      Some("choices-cards-note")
    )(
      RadioGroup
        .of(delivery, "catalog-choices-delivery", Delivery.values.toSeq)(d => i18n.t(s"delivery-${d.key}"))
        .label(i18n.t("choices-delivery"))
        .cards(3)
        .icon(_.icon)
        .describe(d => i18n.t(s"delivery-${d.key}-eta"))
        .trailing(d => i18n.t(s"delivery-${d.key}-price"))
        .ui
    )

  private def combo(using i18n: I18n): HtmlElement =
    val city  = Field("catalog-choices-city", Option.empty[City], Rule.chosen[City])
    val other = VarRef(Samples.cities.head)
    Demo(
      "choices-combo",
      """ComboBox(city, cities)(_.name).label("City").required.clearable
        |  .groupBy(c => i18n.t(s"region-${c.region.key}")).meta(c => i18n.t(s"region-${c.region.key}"))
        |  .searchPlaceholder(i18n.t("combo-search")).noResults(i18n.t("combo-none"))
        |  .hint(i18n.t("combo-hint")).resultCount((shown, total) => i18n.t("combo-count", Map(...)))""",
      Some(city.parsed.combineWithFn(other.signal)((c, o) => s"city=${c.map(_.name)}  other=${o.name}")),
      Some("choices-combo-note")
    )(
      div(
        cls := "kc-grid",
        ComboBox(city, Samples.cities)(_.name)
          .label(i18n.t("field-city"))
          .required
          .clearable
          .groupBy(c => i18n.t(s"region-${c.region.key}"))
          .leading(_ => Icons(Icon.Building, 16))
          .placeholder(i18n.t("combo-empty"))
          .searchPlaceholder(i18n.t("combo-search"))
          .noResults(i18n.t("combo-none"))
          .hint(i18n.t("combo-hint"))
          .resultCount((shown, total) => i18n.t("combo-count", Map("shown" -> shown, "total" -> total)))
          .ui,
        ComboBox
          .of(other, "catalog-choices-city-small", Samples.cities)(_.name)
          .label(i18n.t("choices-combo-small"))
          .small
          .meta(c => i18n.t(s"region-${c.region.key}"))
          .ui
      )
    )

  private def multi(using i18n: I18n): HtmlElement =
    val tags = Field("catalog-choices-tags", Set(ProductLabel.Offset), Rule.someChosen[ProductLabel])
    Demo(
      "choices-multi",
      """MultiSelect(tags, ProductLabel.values.toSeq)(t => i18n.t(s"tag-${t.key}")).label("Tags").required
        |  .groupBy(...)   // Rule.someChosen makes it required""",
      Some(tags.parsed.map(_.fold(_.toString, set => set.toList.map(_.toString).sorted.mkString("{", ", ", "}")))),
      Some("choices-multi-note")
    )(
      MultiSelect(tags, ProductLabel.values.toSeq)(t => i18n.t(s"tag-${t.key}"))
        .label(i18n.t("choices-tags"))
        .required
        .placeholder(i18n.t("choices-tags-ph"))
        .searchPlaceholder(i18n.t("combo-search"))
        .noResults(i18n.t("combo-none"))
        .ui
    )
