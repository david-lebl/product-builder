package mpbuilder.kitcatalog.pages

import kyo.*
import kyo.UI.*
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

/** The fields that share label, help, messages and states with `TextField`; their pages show what is their own. */
object FieldPages:

  val all: Seq[CatalogPage] = Seq(password, search, textArea, number, select)

  // ── Password ───────────────────────────────────────────────────────────────

  private def password = CatalogPage(
    "password-field",
    "Password field",
    Icon.Lock,
    "A password with a button that shows it. The browser offers the saved password, or a new one with newPassword.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        current <- FormField.text("pw-current", Rule.required)
        fresh   <- FormField.text("pw-new", Rule.required.to(Rule.minLength(12)))
        error   <- FormField.text("pw-error", Rule.required.to(Rule.minLength(12)), "tiskarna")
        _       <- error.reveal
        off     <- FormField.text("pw-disabled", Rule.text, "tiskarna")
        inside  <- FormField.text("pw-region", Rule.text)
        open    <- Signal.initRef(true)
      yield UI.fragment(
        block("States")(
          grid(
            sample("Sign in")(PasswordField(current, i18n.t("password")).required.ui),
            sample("New password")(
              PasswordField(fresh, i18n.t("password-new")).newPassword.required.help(i18n.t("password-help")).ui
            ),
            sample("Error")(PasswordField(error, i18n.t("password")).ui),
            sample("Disabled")(PasswordField(off, i18n.t("password")).disabled(true).ui),
            sample("Inside a region, as in a dialog")(UI.when(open)(PasswordField(inside, i18n.t("password")).ui))
          )
        ),
        block("Code")(
          snippet(
            """password <- FormField.text("password", Rule.required.to(Rule.minLength(12)))
              |
              |PasswordField(password, t("password")).newPassword.required.ui""".stripMargin
          )
        )
      )
  )

  // ── Search ─────────────────────────────────────────────────────────────────

  private def search = CatalogPage(
    "search-field",
    "Search field",
    Icon.Search,
    "Escape or the cross clears it. The label is for screen readers; the placeholder shows what can be searched.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        query <- Signal.initRef("")
        small <- Signal.initRef("ORD-2026")
      yield UI.fragment(
        block("States")(
          grid(
            sample("Medium")(
              SearchField(FieldPort.over("search-md", query), i18n.t("search")).placeholder("ORD-2026…").ui
            ),
            sample("Small, for toolbars")(SearchField(FieldPort.over("search-sm", small), i18n.t("search")).small.ui)
          ),
          div.id("search-result")(query.map(q => s"Query: “$q”"))
        ),
        block("Code")(
          snippet(
            """// no validation, so the field works on the page's own signal
              |SearchField(FieldPort.over("order-search", query), t("search")).placeholder("ORD-2026…").small.ui""".stripMargin
          )
        )
      )
  )

  // ── Text area ──────────────────────────────────────────────────────────────

  private def textArea = CatalogPage(
    "text-area",
    "Text area",
    Icon.Message,
    "Text of several lines. The user can make it higher.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        note  <- FormField.text("area-note", Rule.text.to(Rule.maxLength(80)))
        error <- FormField.text("area-error", Rule.required)
        _     <- error.reveal
        ro    <- FormField.text("area-readonly", Rule.text, "Deliver to the back door.\nRing twice.")
      yield UI.fragment(
        block("States")(
          grid(
            sample("With counter")(
              TextArea(note, i18n.t("note")).counter(80).help(i18n.t("note-help")).placeholder("…").ui
            ),
            sample("Error, 5 rows")(TextArea(error, i18n.t("note")).rows(5).required.ui),
            sample("Read-only")(TextArea(ro, i18n.t("note")).readOnly(true).ui)
          )
        ),
        block("Code")(
          snippet(
            """note <- FormField.text("note", Rule.text.to(Rule.maxLength(80)))
              |
              |TextArea(note, t("note")).rows(4).counter(80).ui""".stripMargin
          )
        )
      )
  )

  // ── Number ─────────────────────────────────────────────────────────────────

  private def number = CatalogPage(
    "number-field",
    "Number field",
    Icon.Ruler,
    "Holds the typed text and accepts a decimal comma and a dot. The rule turns it into a number.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        width <- FormField.text("num-width", Rule.decimal(Some(1), Some(1000)), "210")
        qty   <- FormField.text("num-qty", Rule.int(Some(50)), "100")
        price <- FormField.text("num-price", Rule.decimal(Some(0)), "1250,50")
        shift <- FormField.text("num-signed", Rule.int(), "-5")
        error <- FormField.text("num-error", Rule.decimal(Some(1), Some(1000)), "1500")
        _     <- error.reveal
        ro    <- FormField.text("num-readonly", Rule.int(), "250")
      yield UI.fragment(
        block("States")(
          grid(
            sample("Decimal, steps of 0.5")(
              NumberField(width, i18n.t("width")).step(BigDecimal("0.5"), min = 1, max = 1000).suffix("mm").ui
            ),
            sample("Whole, steps of 50")(NumberField(qty, i18n.t("quantity")).whole.step(50, min = 50).ui),
            sample("Decimal comma")(NumberField(price, i18n.t("price")).suffix("Kč").ui),
            sample("Negative")(NumberField(shift, i18n.t("adjustment")).negative.step(5).suffix("%").ui),
            sample("Out of range")(NumberField(error, i18n.t("width")).suffix("mm").ui),
            sample("Read-only")(NumberField(ro, i18n.t("quantity")).step(50).readOnly(true).ui)
          )
        ),
        block("Code")(
          snippet(
            """width <- FormField.text("width", Rule.decimal(min = Some(1), max = Some(1000)), "210")
              |
              |NumberField(width, t("width")).step(BigDecimal("0.5"), min = 1, max = 1000).suffix("mm").ui
              |
              |width.valid // BigDecimal""".stripMargin
          )
        )
      )
  )

  // ── Select ─────────────────────────────────────────────────────────────────

  private enum Paper derives CanEqual:
    case Matte, Gloss, Recycled

  private def select = CatalogPage(
    "select-field",
    "Select field",
    Icon.ChevronDown,
    "A native select with typed values, for up to about ten options. Use ComboBox for more.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      def name(p: Paper)          = i18n.t(s"paper-${p.toString.toLowerCase}")
      val papers                  = Paper.values.toSeq
      def none                    = Option.empty[Paper]
      for
        always <- FormField.init("sel-always", Paper.Gloss, Rule.any[Paper])
        maybe  <- FormField.init("sel-optional", none, Rule.chosen[Paper])
        error  <- FormField.init("sel-error", none, Rule.chosen[Paper])
        _      <- error.reveal
        ro     <- FormField.init("sel-readonly", Paper.Recycled, Rule.any[Paper])
        off    <- FormField.init("sel-disabled", Paper.Matte, Rule.any[Paper])
      yield UI.fragment(
        block("States")(
          grid(
            sample("Always a value")(SelectField(always, i18n.t("paper"))(papers)(name).ui),
            sample("Must be chosen")(SelectField.optional(maybe, i18n.t("paper"))(papers)(name).required.ui),
            sample("Error")(SelectField.optional(error, i18n.t("paper"))(papers)(name).required.icon(Icon.Layers).ui),
            sample("Read-only")(SelectField(ro, i18n.t("paper"))(papers)(name).readOnly(true).ui),
            sample("Disabled")(SelectField(off, i18n.t("paper"))(papers)(name).disabled(true).ui),
            sample("Small")(SelectField(always.copyFor("sel-small"), i18n.t("paper"))(papers)(name).small.ui)
          ),
          div.cssClass("kit-row")(
            Button(i18n.t("reset")).id("sel-reset").onClick(maybe.reset).ui
          )
        ),
        block("Code")(
          snippet(
            """paper <- FormField.init("paper", Option.empty[Paper], Rule.chosen[Paper])
              |
              |SelectField.optional(paper, t("paper"))(Paper.values.toSeq)(p => t(p.key)).required.ui""".stripMargin
          )
        )
      )
  )

  extension [A](field: FormField[A, ?])
    /** The same value in a second control. */
    private def copyFor(id: String): FieldPort[A] = FieldPort.of(id, field.raw, field.edit)
end FieldPages
