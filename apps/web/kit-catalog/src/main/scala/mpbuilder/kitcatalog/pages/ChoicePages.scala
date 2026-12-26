package mpbuilder.kitcatalog.pages

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.state.Ref

/** Boxes, switches, radios and filters. */
object ChoicePages:

  private enum Delivery(val key: String, val icon: Icon, val price: String) derives CanEqual:
    case Courier extends Delivery("courier", Icon.Truck, "99 Kč")
    case Pickup  extends Delivery("pickup", Icon.Store, "0 Kč")
    case Box     extends Delivery("box", Icon.Package, "69 Kč")

  private val ways = Delivery.values.toSeq

  private def refused[Raw](field: FormField[Raw, ?]): FormField[Raw, ?] =
    field.blur()
    field

  // ── Checkbox and switch ────────────────────────────────────────────────────

  private val checkbox = CatalogPage(
    "checkbox",
    "Checkbox & switch",
    Icon.CheckCircle,
    "A checkbox is a value of a form. A switch turns something on or off at once. Text, help and error tick it too.",
    i18n => checkboxContent(using i18n)
  )

  private def checkboxContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val terms   = FormField("chk-terms", false, Rule.ticked)
    val parts   = Ref.make(Set(1))
    val express = Ref.make(false)
    UI.fragment(
      block("Checkbox")(
        grid(
          sample("Required, with a link")(
            Checkbox(terms, t("terms-agree"))(
              _.required,
              _.action(a(idAttr := "chk-link", href := "#/checkbox", t("terms")))
            )
          ),
          sample("Help text")(
            Checkbox(FormField("chk-help", true, Rule.any[Boolean]), t("same-address"))(
              _.help <-- t("same-address-help")
            )
          ),
          sample("Error")(Checkbox(refused(FormField("chk-error", false, Rule.ticked)), t("terms-agree"))(_.required)),
          sample("Disabled")(
            Checkbox(FormField("chk-off", true, Rule.any[Boolean]), t("same-address"))(_.disabled := true)
          ),
          sample("Partly")(
            div(
              gap := "8px",
              Checkbox(
                FieldPort.of("chk-all", parts.signal.map(_.size == 2))(on =>
                  parts.set(if on then Set(1, 2) else Set())
                ),
                t("all")
              )(_.indeterminate <-- parts.signal.map(_.nonEmpty)),
              CheckboxGroup(FieldPort.over("chk-parts", parts), t("all"))(Seq(1, 2), n => s"$n")(
                _.hideLabel,
                _.horizontal,
                _.small
              )
            )
          )
        )
      ),
      block("Switch")(
        grid(
          sample("Applies at once")(
            Switch(FieldPort.over("switch-on", express), t("express"))(_.help <-- t("express-help"))
          ),
          sample("Small")(Switch(FormField("switch-sm", true, Rule.any[Boolean]), t("express"))(_.small)),
          sample("Read-only")(
            Switch(FormField("switch-fixed", true, Rule.any[Boolean]), t("express"))(_.readOnly := true)
          )
        )
      ),
      block("Code")(
        snippet(
          """val terms = FormField("terms", false, Rule.ticked)
            |
            |Checkbox(terms, t("terms-agree"))(_.required, _.action(a(href := "/terms", t("terms"))))
            |Switch(FieldPort.of("active", item.map(_.active))(setActive), t("active"))()""".stripMargin
        )
      )
    )
  end checkboxContent

  // ── Radio group ────────────────────────────────────────────────────────────

  private val radio = CatalogPage(
    "radio-group",
    "Radio group",
    Icon.Layers,
    "One choice of a few, all visible. Tab stops once, the arrow keys move the choice; four looks of the same component.",
    i18n => radioContent(using i18n)
  )

  private def radioContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    def name(d: Delivery) = t(d.key)
    val way               = FormField("radio-cards", Delivery.Courier, Rule.any[Delivery])
    val maybe             = FormField("radio-list", Option.empty[Delivery], Rule.chosen[Delivery])
    val count             = FormField("radio-pills", 50, Rule.any[Int])
    def same(id: String)  = FieldPort.of(id, way.raw)(d => IO(way.edit(d)))
    UI.fragment(
      block("Cards")(
        RadioGroup(way, t("delivery"))(ways, name)(
          _.cards(3),
          _.leading(d => Icons(d.icon, 18)),
          _.describe(d => t(s"${d.key}-note")),
          _.trailing(d => span(fontWeight := "700", d.price)),
          _.optionDisabled(_ == Delivery.Box)
        )
      ),
      block("Looks", "The same value in each of them.")(
        grid(
          sample("Segmented")(RadioGroup(same("radio-seg"), t("delivery"))(ways, name)(_.segmented)),
          sample("Icons only, small")(
            RadioGroup(same("radio-icons"), t("delivery"))(ways, name)(
              _.segmented,
              _.hideText,
              _.hideLabel,
              _.small,
              _.leading(d => Icons(d.icon, 15))
            )
          ),
          sample("Pills")(RadioGroup(count, t("quantity"))(Seq(25, 50, 100, 250, 500, 1000), _.toString)(_.pills)),
          sample("Small pills")(
            RadioGroup(FormField("radio-pills-sm", 50, Rule.any[Int]), t("quantity"))(Seq(25, 50, 100), _.toString)(
              _.pills,
              _.small
            )
          ),
          sample("List, must be chosen")(RadioGroup.optional(maybe, t("delivery"))(ways, name)(_.required)),
          sample("Error")(
            RadioGroup.optional(
              refused(FormField("radio-error", Option.empty[Delivery], Rule.chosen[Delivery])),
              t("delivery")
            )(ways, name)(_.required, _.horizontal)
          ),
          sample("Disabled")(RadioGroup(same("radio-off"), t("delivery"))(ways, name)(_.disabled := true)),
          sample("Several choices")(
            CheckboxGroup(FormField("radio-many", Set(Delivery.Courier), Rule.someChosen[Delivery]), t("delivery"))(
              ways,
              name
            )(_.cards(1), _.small, _.trailing(d => span(d.price)))
          )
        )
      ),
      block("Code")(
        snippet(
          """RadioGroup(session.delivery, t("delivery"))(methods, _.name)(
            |  _.cards(3),
            |  _.describe(_.eta),
            |  _.trailing(m => price(m)),
            |  _.optionDisabled(_.isSoldOut)
            |)
            |RadioGroup(quantity, t("quantity"))(Seq(25, 50, 100), _.toString)(_.pills)
            |CheckboxGroup(form.roles, t("roles"))(Role.values.toSeq, r => t(r.key))(_.horizontal)""".stripMargin
        )
      )
    )
  end radioContent

  // ── Filters ────────────────────────────────────────────────────────────────

  private val filters = CatalogPage(
    "filter-pills",
    "Filter pills",
    Icon.Filter,
    "Buttons that filter what the page shows. For a value that is submitted, use a radio group.",
    i18n => filterContent(using i18n)
  )

  private def filterContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val one  = Ref.make(Option.empty[Delivery])
    val many = Ref.make(Set(Delivery.Pickup))
    UI.fragment(
      block("States")(
        grid(
          sample("None or one")(
            FilterPills.optional(FieldPort.over("pills-one", one), t("delivery"), empty = Some(t("all")))(
              ways,
              d => t(d.key)
            )(_.count(d => 12 - d.ordinal * 4))
          ),
          sample("Any number, small, with icons")(
            FilterPills.many(FieldPort.over("pills-many", many), t("delivery"))(ways, d => t(d.key))(
              _.small,
              _.leading(d => Icons(d.icon, 13))
            )
          )
        )
      ),
      block("Code")(
        snippet(
          """FilterPills.optional(FieldPort.over("category", category), t("category"), empty = Some(t("all")))(
            |  categories, _.name
            |)(_.count(c => counts.map(_(c.id))))""".stripMargin
        )
      )
    )
  end filterContent

  val all: Seq[CatalogPage] = Seq(checkbox, radio, filters)
end ChoicePages
