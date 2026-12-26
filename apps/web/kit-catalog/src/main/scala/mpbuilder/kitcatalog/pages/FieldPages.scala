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

/** The fields that share label, help, messages and states with `TextField`; their pages show what is their own. */
object FieldPages:

  /** A field whose issue shows from the start. */
  private def refused[Raw](field: FormField[Raw, ?]): FormField[Raw, ?] =
    field.blur()
    field

  // ── Password ───────────────────────────────────────────────────────────────

  private val password = CatalogPage(
    "password-field",
    "Password field",
    Icon.Lock,
    "A password with a button that shows it. The browser offers the saved password, or a new one with newPassword.",
    i18n => passwordContent(using i18n)
  )

  private def passwordContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val strong = Rule.required.to(Rule.minLength(12))
    // The region is rendered again with every letter: the hardest case for a field.
    val inside = FormField.text("pw-region", Rule.text)
    val open   = VarRef(true)
    UI.fragment(
      block("States")(
        grid(
          sample("Sign in")(PasswordField(FormField.text("pw-current", Rule.required), t("password"))(_.required)),
          sample("New password")(
            PasswordField(FormField.text("pw-new", strong), t("password-new"))(
              _.newPassword,
              _.required,
              _.help <-- t("password-help")
            )
          ),
          sample("Error")(PasswordField(refused(FormField.text("pw-error", strong, "tiskarna")), t("password"))()),
          sample("Disabled")(
            PasswordField(FormField.text("pw-disabled", Rule.text, "tiskarna"), t("password"))(_.disabled := true)
          ),
          sample("Inside a region, as in a dialog")(
            UI.when(open.signal)(PasswordField(inside, t("password"))())
          )
        )
      ),
      block("Code")(
        snippet(
          """val password = FormField.text("password", Rule.required.to(Rule.minLength(12)))
            |
            |PasswordField(password, t("password"))(_.newPassword, _.required)""".stripMargin
        )
      )
    )
  end passwordContent

  // ── Search ─────────────────────────────────────────────────────────────────

  private val search = CatalogPage(
    "search-field",
    "Search field",
    Icon.Search,
    "Escape or the cross clears it. The label is for screen readers; the placeholder shows what can be searched.",
    i18n => searchContent(using i18n)
  )

  private def searchContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val query = VarRef("")
    val small = VarRef("ORD-2026")
    UI.fragment(
      block("States")(
        grid(
          sample("Medium")(
            SearchField(FieldPort.over("search-md", query), t("search"))(_.placeholder := "ORD-2026…")
          ),
          sample("Small, for toolbars")(SearchField(FieldPort.over("search-sm", small), t("search"))(_.small))
        ),
        div(idAttr := "search-result", child.text <-- query.signal.map(q => s"Query: “$q”"))
      ),
      block("Code")(
        snippet(
          """// no validation, so the field works on the page's own VarRef
            |SearchField(FieldPort.over("order-search", query), t("search"))(_.placeholder := "ORD-2026…", _.small)
            |
            |// a search that waits for Enter
            |SearchField(port, t("search"))(onKeyDown.filter(_.key == "Enter").run(search))""".stripMargin
        )
      )
    )
  end searchContent

  // ── Text area ──────────────────────────────────────────────────────────────

  private val area = CatalogPage(
    "text-area",
    "Text area",
    Icon.Message,
    "Text of several lines. The user can make it higher.",
    i18n => areaContent(using i18n)
  )

  private def areaContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    UI.fragment(
      block("States")(
        grid(
          sample("With counter")(
            TextArea(FormField.text("area-note", Rule.text.to(Rule.maxLength(80))), t("note"))(
              _.counter := 80,
              _.help <-- t("note-help"),
              _.placeholder := "…"
            )
          ),
          sample("Error, 5 rows")(
            TextArea(refused(FormField.text("area-error", Rule.required)), t("note"))(_.rows := 5, _.required)
          ),
          sample("Read-only")(
            TextArea(
              FormField.text("area-readonly", Rule.text, "Deliver to the back door.\nRing twice."),
              t("note")
            )(_.readOnly := true)
          ),
          sample("Code")(
            TextArea(FormField.text("area-code", Rule.text, "{ \"sides\": 2 }"), t("note"))(_.code)
          )
        )
      ),
      block("Code")(
        snippet(
          """val note = FormField.text("note", Rule.text.to(Rule.maxLength(80)))
            |
            |TextArea(note, t("note"))(_.rows := 4, _.counter := 80)""".stripMargin
        )
      )
    )
  end areaContent

  // ── Number ─────────────────────────────────────────────────────────────────

  private val number = CatalogPage(
    "number-field",
    "Number field",
    Icon.Ruler,
    "Holds the typed text and accepts a decimal comma and a dot. The rule turns it into a number.",
    i18n => numberContent(using i18n)
  )

  private def numberContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val size  = Rule.decimal(Some(1), Some(1000))
    val owned = VarRef(BigDecimal(100))
    val bound = NumberBinding("num-bound", owned.signal, size)(owned.set)
    UI.fragment(
      block("States")(
        grid(
          sample("Decimal, steps of 0.5")(
            NumberField(FormField.text("num-width", size, "210"), t("width"))(
              _.step(0.5, min = 1, max = 1000),
              _.suffix := "mm"
            )
          ),
          sample("Whole, steps of 50")(
            NumberField(FormField.text("num-qty", Rule.int(Some(50)), "100"), t("quantity"))(
              _.whole,
              _.step(50, min = 50)
            )
          ),
          sample("Decimal comma")(
            NumberField(FormField.text("num-price", Rule.decimal(Some(0)), "1250,50"), t("price"))(_.suffix := "Kč")
          ),
          sample("Negative")(
            NumberField(FormField.text("num-signed", Rule.int(), "-5"), t("adjustment"))(
              _.negative,
              _.step(5),
              _.suffix := "%"
            )
          ),
          sample("Out of range")(
            NumberField(refused(FormField.text("num-error", size, "1500")), t("width"))(_.suffix := "mm")
          ),
          sample("Read-only")(
            NumberField(FormField.text("num-readonly", Rule.int(), "250"), t("quantity"))(
              _.step(50),
              _.readOnly := true
            )
          )
        )
      ),
      block(
        "Without a submit",
        "NumberBinding passes each accepted number on at once. A refused text stays in the field and never leaves it."
      )(
        stage(NumberField(bound, t("width"))(_.arrowStep(1, min = 1, max = 1000), _.suffix := "mm")),
        div(idAttr := "num-owned", child.text <-- owned.signal.map(n => s"Width: $n")),
        row(Button("A4")(idAttr := "num-preset", onClick.run(owned.set(BigDecimal(210)))))
      ),
      block("Code")(
        snippet(
          """val width = FormField.text("width", Rule.decimal(min = Some(1), max = Some(1000)), "210")
            |
            |NumberField(width, t("width"))(_.step(0.5, min = 1, max = 1000), _.suffix := "mm")
            |
            |width.valid // IO[FormInvalid, BigDecimal]
            |
            |// a number another controller owns
            |val bound = NumberBinding("width", size.map(_.width), Rule.decimal(min = Some(1)))(ctrl.resize)""".stripMargin
        )
      )
    )
  end numberContent

  // ── Select ─────────────────────────────────────────────────────────────────

  private enum Paper derives CanEqual:
    case Matte, Gloss, Recycled

  private val select = CatalogPage(
    "select-field",
    "Select field",
    Icon.ChevronDown,
    "A native select with typed values, for up to about ten options. Use ComboBox for more.",
    i18n => selectContent(using i18n)
  )

  private def selectContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    def name(p: Paper): Signal[String] = t(s"paper-${p.toString.toLowerCase}")
    val papers                         = Paper.values.toSeq
    val always                         = FormField("sel-always", Paper.Gloss, Rule.any[Paper])
    val maybe                          = FormField("sel-optional", Option.empty[Paper], Rule.chosen[Paper])
    val error                          = FormField("sel-error", Option.empty[Paper], Rule.chosen[Paper])
    error.blur()
    UI.fragment(
      block("States")(
        grid(
          sample("Always a value")(SelectField(always, t("paper"))(papers, name)()),
          sample("Must be chosen")(SelectField.optional(maybe, t("paper"))(papers, name)(_.required)),
          sample("Error")(
            SelectField.optional(error, t("paper"))(papers, name)(_.required, _.icon := Icon.Layers)
          ),
          sample("Read-only")(
            SelectField(FormField("sel-readonly", Paper.Recycled, Rule.any[Paper]), t("paper"))(papers, name)(
              _.readOnly := true
            )
          ),
          sample("Disabled")(
            SelectField(FormField("sel-disabled", Paper.Matte, Rule.any[Paper]), t("paper"))(papers, name)(
              _.disabled := true
            )
          ),
          sample("Small, the same value as the first")(
            SelectField(
              FieldPort.of("sel-small", always.raw)(p => ZIO.succeed(always.edit(p))),
              t("paper")
            )(papers, name)(_.small)
          )
        ),
        row(Button(t("reset"))(idAttr := "sel-reset", onClick.run(maybe.reset)))
      ),
      block("Code")(
        snippet(
          """val paper = FormField("paper", Option.empty[Paper], Rule.chosen[Paper])
            |
            |SelectField.optional(paper, t("paper"))(Paper.values.toSeq, p => t(p.key))(_.required)""".stripMargin
        )
      )
    )
  end selectContent

  val all: Seq[CatalogPage] = Seq(password, search, area, number, select)
end FieldPages
