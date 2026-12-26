package mpbuilder.kitcatalog.pages

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}

/** One or several choices of many. */
object ComboBoxPage:

  private case class Country(name: String, region: String, capital: String, code: String) derives CanEqual

  private val countries: Seq[Country] = Seq(
    (
      "Central Europe",
      "Czechia:Prague:CZ,Slovakia:Bratislava:SK,Poland:Warsaw:PL,Hungary:Budapest:HU,Austria:Vienna:AT"
    ),
    (
      "Western Europe",
      "France:Paris:FR,Belgium:Brussels:BE,Netherlands:Amsterdam:NL,Germany:Berlin:DE,Ireland:Dublin:IE"
    ),
    (
      "Northern Europe",
      "Sweden:Stockholm:SE,Norway:Oslo:NO,Finland:Helsinki:FI,Denmark:Copenhagen:DK,Iceland:Reykjavík:IS"
    ),
    (
      "Southern Europe",
      "Spain:Madrid:ES,Portugal:Lisbon:PT,Italy:Rome:IT,Greece:Athens:GR,Malta:Valletta:MT,Croatia:Zagreb:HR"
    )
  ).flatMap { (region, all) =>
    all.split(",").toSeq.map(_.split(":")).map(c => Country(c(0), region, c(1), c(2)))
  }

  val page: CatalogPage = CatalogPage(
    "combo-box",
    "Combo box",
    Icon.Search,
    "One choice, or several, of many. Type to search: case and accents do not matter, and it also finds the second line.",
    i18n => content(using i18n)
  )

  private def badge(c: Country): UI = span(c.code)

  private def content(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val rich  = FormField("combo-rich", countries.head, Rule.any[Country])
    val maybe = FormField("combo-optional", Option.empty[Country], Rule.chosen[Country])
    val wrong = FormField("combo-error", Option.empty[Country], Rule.chosen[Country])
    val many  = FormField("multi", Set(countries(1), countries(5)), Rule.any[Set[Country]])
    wrong.blur()
    UI.fragment(
      block("One choice")(
        grid(
          sample("Groups, second line, end")(
            ComboBox(rich, t("country"))(countries, _.name)(_.groupBy(_.region), _.meta(_.capital), _.trailing(badge))
          ),
          sample("Must be chosen, can be emptied")(
            ComboBox.optional(maybe, t("country"))(countries, _.name)(_.required, _.help <-- t("country-help"))
          ),
          sample("Error")(ComboBox.optional(wrong, t("country"))(countries, _.name)(_.required)),
          sample("Small")(
            ComboBox(FormField("combo-small", countries.head, Rule.any[Country]), t("country"))(countries, _.name)(
              _.small,
              _.hideLabel
            )
          ),
          sample("Read-only")(
            ComboBox(FormField("combo-fixed", countries.head, Rule.any[Country]), t("country"))(countries, _.name)(
              _.readOnly := true
            )
          ),
          sample("Disabled")(
            ComboBox(FormField("combo-off", countries.head, Rule.any[Country]), t("country"))(countries, _.name)(
              _.disabled := true
            )
          )
        )
      ),
      block("Several choices", "Backspace in the empty field removes the last one.")(
        grid(
          sample("Chips")(MultiSelect(many, t("countries"))(countries, _.name)(_.groupBy(_.region), _.trailing(badge))),
          sample("Read-only")(
            MultiSelect(FormField("multi-fixed", countries.take(2).toSet, Rule.any[Set[Country]]), t("countries"))(
              countries,
              _.name
            )(_.readOnly := true)
          )
        )
      ),
      block("Code")(
        snippet(
          """ComboBox(draft.material, t("material"))(materials, _.name)(
            |  _.groupBy(_.family), _.meta(_.surface), _.trailing(m => span(m.weight)), _.search(findMaterial)
            |)
            |ComboBox.optional(form.customer, t("customer"))(customers, _.name)(_.required)
            |MultiSelect(filter.customers, t("customers"))(customers, _.name)()""".stripMargin
        )
      )
    )
  end content
end ComboBoxPage
