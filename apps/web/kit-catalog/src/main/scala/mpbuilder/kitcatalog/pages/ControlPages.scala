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

/** Controls that work at once, without a form: for editors and for details in their place. And the icons. */
object ControlPages:

  // ── Slider ─────────────────────────────────────────────────────────────────

  private val slider = CatalogPage(
    "slider",
    "Slider",
    Icon.Sliders,
    "A number between two limits, where the effect matters more than the exact value. It changes while it is dragged.",
    sliderContent(using _)
  )

  private def sliderContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val opacity = VarRef(60)
    val zoom    = VarRef(1.5)
    val saves   = VarRef(0)
    val low = FormField("slider-error", 10, (n: Int) => Either.cond(n >= 50, n, FieldIssue.OutOfRange(Some(50), None)))
    low.blur()
    UI.fragment(
      block("Live", "The square follows the thumb; the count goes up when it is let go.")(
        grid(
          Slider(FieldPort.over("slider-opacity", opacity), t("opacity"))(0, 100)(
            _.suffix := "%",
            onChange.run(saves.update(_ + 1))
          ),
          div(
            cls := "kit-row",
            div(
              width           := "44px",
              height          := "44px",
              borderRadius    := "10px",
              backgroundColor := "var(--mp-brand)",
              styleProp[String]("opacity") <-- opacity.signal.map(n => (n / 100.0).toString)
            ),
            span(idAttr := "slider-saves", child.text <-- saves.signal.map(n => s"Let go $n×"))
          )
        )
      ),
      block("States")(
        grid(
          sample("Decimal steps, own text")(
            Slider(FieldPort.over("slider-zoom", zoom), t("zoom"))(0.25, 4.0)(
              _.step := 0.25,
              _.icon := Icon.ZoomIn,
              _.valueText(z => s"${(z * 100).round} %")
            )
          ),
          sample("Small, the same value")(
            Slider(FieldPort.over("slider-small", zoom), t("zoom"))(0.25, 4.0)(_.step := 0.25, _.small)
          ),
          sample("Error")(Slider(low, t("quantity"))(0, 100)()),
          sample("Read-only")(
            Slider(FieldPort.over("slider-readonly", opacity), t("opacity"))(0, 100)(
              _.suffix   := "%",
              _.readOnly := true
            )
          ),
          sample("Disabled")(
            Slider(FieldPort.over("slider-disabled", opacity), t("opacity"))(0, 100)(
              _.suffix   := "%",
              _.disabled := true
            )
          )
        )
      ),
      block("Code")(
        snippet(
          """Slider(FieldPort.of("opacity", layer.map(_.opacity))(editor.setOpacity), t("opacity"))(0, 100)(
            |  _.suffix := "%",
            |  onChange.run(editor.saveUndoStep)      // once, when the thumb is let go
            |)
            |Slider(zoom, t("zoom"))(0.25, 4.0)(_.step := 0.25, _.valueText(z => s"${(z * 100).round} %"))""".stripMargin
        )
      )
    )
  end sliderContent

  // ── Colour picker ──────────────────────────────────────────────────────────

  private val color = CatalogPage(
    "color-picker",
    "Color picker",
    Icon.Palette,
    "A swatch, a code, or the browser's own picker. Only whole colours leave it.",
    colorContent(using _)
  )

  private def colorContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val chosen = VarRef("#4f46e5")
    val used   = VarRef(Seq("#1e1b4b", "#f5efe6"))
    val none   = FormField.text("color-required", Rule.hexColor)
    none.blur()
    UI.fragment(
      block("Playground")(
        stage(
          ColorPicker(FieldPort.over("color", chosen), t("color"))(_.recent <-- used),
          row(
            div(
              idAttr       := "color-result",
              width        := "120px",
              height       := "44px",
              borderRadius := "10px",
              backgroundColor <-- chosen.signal
            ),
            Button("Add to recent")(
              _.small,
              onClick.run(chosen.get.flatMap(hex => used.update(all => (hex +: all).distinct.take(8))))
            )
          )
        )
      ),
      block("States")(
        grid(
          sample("Named swatches")(
            ColorPicker(FieldPort.over("color-named", VarRef("#dc2626")), t("color"))(
              _.swatches := Seq(ColorSwatch("#dc2626", t("color-red")), ColorSwatch("#0284c7", t("color-blue")))
            )
          ),
          sample("Required, nothing chosen")(ColorPicker(none, t("color"))(_.required)),
          sample("Small, code only")(
            ColorPicker(FieldPort.over("color-small", chosen), t("color"))(_.small, _.swatches := Nil)
          ),
          sample("Read-only")(
            ColorPicker(FieldPort.over("color-readonly", chosen), t("color"))(_.readOnly := true)
          ),
          sample("Disabled")(
            ColorPicker(FieldPort.over("color-disabled", chosen), t("color"))(_.disabled := true)
          )
        )
      ),
      block("Code")(
        snippet(
          """ColorPicker(FieldPort.of("text-color", style.map(_.color))(editor.setColor), t("color"))(
            |  _.swatches := brandColours.map(c => ColorSwatch(c.hex, t(c.key))),
            |  _.recent <-- design.map(_.usedColours)
            |)
            |
            |val ink = FormField.text("ink", Rule.hexColor)   // in a form""".stripMargin
        )
      )
    )
  end colorContent

  // ── Inline edit ────────────────────────────────────────────────────────────

  private val inline = CatalogPage(
    "inline-edit",
    "Inline edit",
    Icon.Pencil,
    "Click a value to change it in its place. Enter or leaving the field saves, Escape takes the old value back.",
    inlineContent(using _)
  )

  private def inlineContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val title  = VarRef("Visit cards")
    val note   = VarRef("")
    val width  = VarRef(BigDecimal("210"))
    val locked = VarRef(true)
    UI.fragment(
      block("In a heading", "It takes over the font around it.")(
        h2(fontSize := "24px", InlineEdit("inline-title", title.signal, t("name"))(title.set)())
      ),
      block("Values")(
        grid(
          sample("May be empty")(
            InlineEdit("inline-note", note.signal, t("note"), Rule.text)(note.set)(_.placeholder <-- t("note-add"))
          ),
          sample("Number, 1 to 1000")(
            InlineEdit.number("inline-width", width.signal, t("width"), Rule.decimal(Some(1), Some(1000)))(width.set)(
              _.suffix := "mm"
            )
          ),
          sample("Read-only")(
            InlineEdit("inline-readonly", title.signal, t("name"))(title.set)(_.readOnly <-- locked)
          )
        ),
        row(toggle("read-only", locked))
      ),
      block("Code")(
        snippet(
          """InlineEdit("design-name", design.map(_.name), t("name"))(editor.rename)()
            |InlineEdit("note", order.map(_.note), t("note"), Rule.text)(save)(_.placeholder <-- t("note-add"))
            |InlineEdit.number("width", size.map(_.width), t("width"), Rule.decimal(min = Some(1)))(resize)(
            |  _.suffix := "mm"
            |)""".stripMargin
        )
      )
    )
  end inlineContent

  // ── Copy button ────────────────────────────────────────────────────────────

  private val copy = CatalogPage(
    "copy-button",
    "Copy button",
    Icon.Copy,
    "Copies a text, and shows and says for a moment whether it worked.",
    copyContent(using _)
  )

  private def copyContent(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val text = VarRef("ORD-2026-0042")
    UI.fragment(
      block("Playground")(
        stage(
          TextField(FieldPort.over("copy-source", text), t("order-number"))(
            _.action(CopyButton(text.signal)(_.label <-- t("copy-number"), idAttr := "copy-icon"))
          )
        ),
        row(
          CopyButton(text.signal)(_.label <-- t("copy-number"), _.showLabel, idAttr := "copy-text"),
          CopyButton(text.signal)(_.showLabel, _.size := ButtonSize.Md),
          CopyButton(text.signal)(_.showLabel, _.disabled := true)
        )
      ),
      block("Code")(
        snippet(
          """CopyButton(order.number)(_.label <-- t("copy-number"))        // icon only; the label is its tooltip
            |CopyButton(link.signal)(_.label <-- t("copy-link"), _.showLabel)""".stripMargin
        )
      )
    )
  end copyContent

  // ── Icons ──────────────────────────────────────────────────────────────────

  private val icons = CatalogPage(
    "icons",
    "Icons",
    Icon.Star,
    "Stroke icons in the colour of the text around them. The button copies the code.",
    iconsContent(using _)
  )

  private def iconsContent(using AppI18n[Locale]): UI =
    UI.fragment(
      block("All icons")(
        div(
          cls := "kit-icons",
          Icon.values.toSeq.map { icon =>
            div(
              cls := "kit-icon",
              Icons(icon, 22),
              span(cls := "kit-icon-name", icon.toString),
              CopyButton(s"Icon.$icon")(_.label := s"Copy Icon.$icon", _.size := ButtonSize.Xs)
            )
          }
        )
      ),
      block("Sizes")(row(Seq(13, 16, 18, 24, 32).map(size => Icons(Icon.RotateCw, size))*)),
      block("Code")(snippet("Icons(Icon.Undo, 16)"))
    )

  val fields: Seq[CatalogPage]  = Seq(slider, color, inline)
  val buttons: Seq[CatalogPage] = Seq(copy)
  val others: Seq[CatalogPage]  = Seq(icons)
end ControlPages
