package mpbuilder.kitcatalog.pages

import kyo.*
import kyo.UI.*
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.{badge, BadgeTone}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

/** Fields where the user picks instead of typing. */
object ChoicePages:

  val all: Seq[CatalogPage] = Seq(choices, checkbox, chip, combo, multi)

  private enum Paper(val key: String) derives CanEqual:
    case Matte    extends Paper("paper-matte")
    case Gloss    extends Paper("paper-gloss")
    case Recycled extends Paper("paper-recycled")

  // ── Choice group ───────────────────────────────────────────────────────────

  private def choices = CatalogPage(
    "choice-group",
    "Choice group",
    Icon.Check,
    "Radio buttons or checkboxes in four looks. All options are visible, so keep it to about seven.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      def name(p: Paper)          = i18n.t(p.key)
      for
        paper    <- Signal.initRef(Paper.Matte)
        required <- FormField.init("ch-required", Option.empty[Paper], Rule.chosen[Paper])
        _        <- required.reveal
        several  <- Signal.initRef(Set(Paper.Matte))
        quantity <- Signal.initRef(100)
        open     <- Signal.initRef(true)
        form     <- Form.init(env.loaders)()
      yield
        def group(id: String) =
          ChoiceGroup(FieldPort.over(id, paper), i18n.t("paper"))(Paper.values.toSeq)(name)
        UI.fragment(
          block("Looks", "All four show the same value. Arrow keys move the choice, as in any group of radio buttons.")(
            grid(
              sample("List")(group("ch-list").ui),
              sample("Pills")(group("ch-pills").pills.ui),
              sample("Segmented")(group("ch-segmented").segmented.ui),
              sample("Segmented, small, full width")(group("ch-small").segmented.small.fullWidth.ui)
            ),
            sample("Cards")(
              ChoiceGroup
                .of(FieldPort.over("ch-cards", paper), i18n.t("paper"))(
                  Seq(
                    ChoiceItem(Paper.Matte, name(Paper.Matte))
                      .badge(badge("+0 Kč", BadgeTone.Neutral))
                      .details(span("90 g/m²")),
                    ChoiceItem(Paper.Gloss, name(Paper.Gloss))
                      .badge(badge("+120 Kč", BadgeTone.Amber))
                      .details(span("130 g/m²")),
                    ChoiceItem(Paper.Recycled, name(Paper.Recycled)).disabled(true).details(span("Sold out"))
                  )
                )
                .cards
                .ui
            )
          ),
          block("Several values")(
            grid(
              sample("Checkbox list")(
                CheckboxGroup(FieldPort.over("ch-many", several), i18n.t("paper"))(Paper.values.toSeq)(name).ui
              ),
              sample("Checkbox pills with counts")(
                CheckboxGroup
                  .of(FieldPort.over("ch-many-pills", several), i18n.t("paper"))(
                    Paper.values.toSeq.map(p => ChoiceItem(p, name(p)).icon(Icon.Layers).count(p.ordinal * 3 + 2))
                  )
                  .pills
                  .ui
              )
            )
          ),
          block("States")(
            grid(
              sample("Required, not chosen")(
                ChoiceGroup
                  .optional(required, i18n.t("paper"))(Paper.values.toSeq.map(p => ChoiceItem(p, name(p))))
                  .required
                  .ui
              ),
              sample("In a form")(
                UI.when(open)(FormLayout.form(form.submit(Kyo.unit)(_ => Kyo.unit))(group("ch-form").segmented.ui))
              ),
              sample("Refuses every change")(
                ChoiceGroup(FieldPort.of("ch-refused", paper, (_: Paper) => Kyo.unit), i18n.t("paper"))(
                  Paper.values.toSeq
                )(name).pills.ui
              ),
              sample("Disabled")(group("ch-off").pills.disabled(true).ui),
              sample("A value outside the options")(
                div.cssClass("kit-row")(
                  ChoiceGroup(FieldPort.over("ch-quantity", quantity), i18n.t("quantity"))(Seq(50, 100, 250))(
                    _.toString
                  ).pills.small
                    .otherwise("Custom")
                    .ui,
                  Button("77").small.onClick(quantity.set(77)).ui
                )
              )
            )
          ),
          block("Code")(
            snippet(
              """ChoiceGroup(session.paper, t("paper"))(Paper.values.toSeq)(p => t(p.key)).pills.ui
                |
                |ChoiceGroup.of(FieldPort.over("speed", speed), t("speed"))(
                |  tiers.map(s => ChoiceItem(s, name(s)).badge(surcharge(s)).details(span(note(s))))
                |).cards.ui
                |
                |CheckboxGroup(session.roles, t("roles"))(Role.values.toSeq)(_.toString).ui""".stripMargin
            )
          )
        )
  )

  // ── Checkbox and switch ────────────────────────────────────────────────────

  private def checkbox = CatalogPage(
    "checkbox",
    "Checkbox and switch",
    Icon.CheckCircle,
    "One yes or no. Use the switch for settings that apply at once, the checkbox in forms.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        plain  <- Signal.initRef(false)
        terms  <- FormField.init("cb-terms", false, Rule.accepted)
        _      <- terms.reveal
        locked <- Signal.initRef(true)
        fold   <- Signal.initRef(true)
        folds  <- Signal.initRef(1)
      yield UI.fragment(
        block("Checkbox")(
          grid(
            sample("With help")(
              Checkbox(FieldPort.over("cb-plain", plain), i18n.t("newsletter")).help(i18n.t("newsletter-help")).ui
            ),
            sample("Required")(Checkbox(terms, i18n.t("terms")).required.ui),
            sample("Disabled")(Checkbox(FieldPort.over("cb-off", locked), i18n.t("newsletter")).disabled(true).ui),
            sample("As a card with more choices")(
              div.cssClass("kit-row")(
                Checkbox(FieldPort.over("cb-card", fold), i18n.t("folding")).card(
                  ChoiceGroup(FieldPort.over("cb-folds", folds), i18n.t("quantity"))(Seq(1, 2, 3))(
                    _.toString
                  ).pills.small.ui
                )
              )
            )
          )
        ),
        block("Switch")(
          grid(
            sample("The same value as the first checkbox")(
              Switch(FieldPort.over("cb-switch", plain), i18n.t("newsletter")).ui
            ),
            sample("Disabled")(Switch(FieldPort.over("cb-switch-off", locked), i18n.t("newsletter")).disabled(true).ui)
          )
        ),
        block("Code")(
          snippet(
            """terms <- FormField.init("terms", false, Rule.accepted)
              |
              |Checkbox(terms, t("terms")).required.ui
              |Checkbox(folding, t("folding")).card(foldChoices)     // opens while ticked
              |Switch(FieldPort.over("notify", notify), t("notify")).ui""".stripMargin
          )
        )
      )
  )

  // ── Chip, tag and card button ──────────────────────────────────────────────

  private def chip = CatalogPage(
    "chip",
    "Chip, tag and card button",
    Icon.Tag,
    "Small buttons for suggestions and filters, tags for chosen values, and cards that run an action.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        recent <- Signal.initRef(true)
        tags   <- Signal.initRef(Seq(Paper.Matte, Paper.Gloss))
        used   <- Signal.initRef("–")
      yield UI.fragment(
        block("Chips")(
          div.cssClass("kit-row")(
            Chip("SUMMER10").onClick(used.set("SUMMER10")).ui,
            Chip("WELCOME").small.onClick(used.set("WELCOME")).ui,
            Chip(i18n.t("favourite")).icon(Icon.Star).count(4).pressed(recent).onClick(recent.updateAndGet(!_).unit).ui,
            Chip(i18n.t("favourite")).disabled(true).ui
          ),
          span(used.map(u => s"Used: $u"))
        ),
        block("Tags")(
          tags.render(all =>
            div.cssClass("kit-row")(
              UI.fragment(all.map(p => RemovableTag(p.toString)(tags.updateAndGet(_.filterNot(_ == p)).unit))*)
            )
          )
        ),
        block("Card buttons", "To choose between cards use a choice group instead.")(
          div.cssClass("kit-row")(
            CardButton(span("Jana Nováková"), span("jana@example.com").cssClass("kit-note"))(used.set("Jana")),
            CardButton(span("Petr Malý"), span("petr@example.com").cssClass("kit-note"))(used.set("Petr"))
          )
        ),
        block("Code")(
          snippet(
            """Chip("SUMMER10").small.onClick(promo.edit("SUMMER10")).ui
              |Chip(t("only-open")).pressed(onlyOpen).onClick(toggle).ui
              |RemovableTag(tag.name)(remove(tag))
              |CardButton(span(account.name), span(account.email))(signInAs(account))""".stripMargin
          )
        )
      )
  )

  // ── Combo box ──────────────────────────────────────────────────────────────

  private val materials: Seq[ComboBox.Item[Int]] =
    Seq("Coated" -> Seq("Křídový lesk", "Křídový mat"), "Natural" -> Seq("Ofset", "Kraft", "Recyklovaný"))
      .flatMap((group, names) => names.flatMap(n => Seq(90, 130, 300).map(g => (group, s"$n $g g/m²"))))
      .zipWithIndex
      .map { case ((group, name), i) => ComboBox.Item(i, name, group = Some(group)) }

  private def combo = CatalogPage(
    "combo-box",
    "Combo box",
    Icon.Search,
    "One option from a long list, found by typing. Words can be in any order and without accents.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        value    <- Signal.initRef(Option.empty[Int])
        handle   <- ComboBox.Handle.make
        required <- FormField.init("combo-error", Option.empty[Int], Rule.chosen[Int])
        _        <- required.reveal
        handle2  <- ComboBox.Handle.make
        fixed    <- Signal.initRef(Option(3))
        handle3  <- ComboBox.Handle.make
        sent     <- Signal.initRef(0)
        form     <- Form.init(env.loaders)()
      yield UI.fragment(
        block("In a form", "Arrows, Page Up and Page Down move, Enter chooses without submitting, Escape closes.")(
          FormLayout.form(form.submit(sent.updateAndGet(_ + 1).unit)(_ => Kyo.unit))(
            ComboBox(FieldPort.over("combo-main", value), handle, i18n.t("paper"))(materials)
              .placeholder(i18n.t("paper-choose"))
              .searchHint("Kraft 300…")
              .ui,
            Button(i18n.t("save")).primary.submit.ui
          ),
          div.id("combo-result")(
            value.combineLatest(sent).map((v, n) => s"${v.fold("–")(materials(_).label)}, submitted $n×")
          )
        ),
        block("States")(
          grid(
            sample("Required")(ComboBox(required, handle2, i18n.t("paper"))(materials).required.ui),
            sample("Disabled")(
              ComboBox(FieldPort.over("combo-off", fixed), handle3, i18n.t("paper"))(materials).disabled(true).ui
            )
          )
        ),
        block("Code")(
          snippet(
            """// created once, with the field
              |picker <- ComboBox.Handle.make
              |
              |ComboBox(session.material, picker, t("material"))(
              |  materials.map(m => ComboBox.Item(m.id, m.name, group = Some(m.family), keywords = m.code))
              |).ui""".stripMargin
          )
        )
      )
  )

  // ── Multi-select ───────────────────────────────────────────────────────────

  private def multi = CatalogPage(
    "multi-select",
    "Multi-select",
    Icon.Filter,
    "Any number of values from a long list. For up to about seven use a checkbox group.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        chosen  <- Signal.initRef(Set("Kraft"))
        handle  <- MultiSelect.Handle.make
        handle2 <- MultiSelect.Handle.make
      yield
        val names = Seq("Ofset", "Kraft", "Křída lesk", "Křída mat", "Karton", "Samolepka", "Fólie", "Plátno")
        UI.fragment(
          block("States")(
            div.cssClass("kit-stage")(
              MultiSelect(FieldPort.over("multi-main", chosen), handle, i18n.t("paper"))(names)(identity).ui,
              div.id("multi-result")(chosen.map(c => names.filter(c.contains).mkString(", ")))
            ),
            sample("Disabled")(
              MultiSelect(FieldPort.over("multi-off", chosen), handle2, i18n.t("paper"))(names)(identity)
                .disabled(true)
                .ui
            )
          ),
          block("Code")(
            snippet(
              """picker <- MultiSelect.Handle.make
                |
                |MultiSelect(session.tags, picker, t("tags"))(allTags)(_.name).ui""".stripMargin
            )
          )
        )
  )
end ChoicePages
