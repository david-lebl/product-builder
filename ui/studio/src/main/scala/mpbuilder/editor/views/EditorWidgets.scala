package mpbuilder.editor.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.IO
import mpbuilder.ui.kit.dsl.*
import mpbuilder.design.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{IconButton, Icons, KitMod, NumberField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{NumberBinding, Rule}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import scala.math.BigDecimal.RoundingMode

/** Small form controls used by the editor panels (all styled by `EditorTheme.css`). */
object EditorWidgets:

  def fmt(v: Double, decimals: Int = 1): String =
    val p = math.pow(10, decimals)
    val r = math.round(v * p) / p
    if r == r.toLong.toDouble then r.toLong.toString else r.toString

  def panelSection(title: Signal[String], children: UI*): UI =
    div(cls := "ve-section", h4(cls := "ve-section-title", title), UI.fragment(children*))

  /** A number of the design, shown with `decimals` places. The up and down arrow keys change it by `step`. Accepted
    * numbers go to `onChange` while the user types.
    */
  def numberField(
      id: String,
      label: Signal[String],
      value: Signal[Double],
      min: Double,
      max: Double,
      step: Double = 0.5,
      decimals: Int = 1
  )(onChange: Double => IO[Unit])(options: KitMod[NumberField.Options]*)(using AppI18n[?]): UI =
    val shown = value.mapDistinct(v => BigDecimal(v).setScale(decimals, RoundingMode.HALF_UP))
    val rule  = Rule.decimal(Some(BigDecimal(min)), Some(BigDecimal(max)))
    val sign  = if min < 0 then Seq[KitMod[NumberField.Options]](_.negative) else Nil
    NumberField(NumberBinding(id, shown, rule)(v => onChange(v.toDouble)), label)(
      (Seq[KitMod[NumberField.Options]](
        _.small,
        _.arrowStep(BigDecimal(step), BigDecimal(min), BigDecimal(max))
      ) ++ sign ++ options)*
    )

  /** A labelled slider; `text` writes its value next to it. */
  def slider(
      label: Signal[String],
      value: Signal[Double],
      min: Double,
      max: Double,
      step: Double,
      text: Option[Double => String] = None
  )(onInput: Double => IO[Unit]): UI =
    val range = input(
      tpe      := "range",
      cls      := "ve-range",
      minAttr  := min.toString,
      maxAttr  := max.toString,
      stepAttr := step.toString,
      L.value <-- value.map(_.toString),
      onChange.mapToValue.runWith(raw => raw.toDoubleOption.fold(IO.unit)(onInput))
    )
    L.label(
      cls := "ve-field",
      span(cls := "ve-field-label", label),
      text.fold[UI](range)(t =>
        div(cls := "ve-row ve-row-tight", range, span(cls := "ve-range-val", child.text <-- value.map(t)))
      )
    )

  def closeButton(i18n: AppI18n[Language], onClose: => IO[Unit])(place: UI*): UI =
    IconButton(Icon.Close, i18n.locale.map(KitLabels.of(_).close))(_.small, onClick.run(onClose), UI.fragment(place*))

  def iconToggle(icon: Icon, label: String, active: Signal[Boolean], onClick: => IO[Unit]): UI =
    toggle(label, active, onClick)(Icons(icon, 16))

  def textToggle(
      text: String,
      label: String,
      active: Signal[Boolean],
      onClick: => IO[Unit],
      extraClass: String = ""
  ): UI = toggle(label, active, onClick)(cls := extraClass, text)

  private def toggle(label: String, active: Signal[Boolean], onClick: => IO[Unit])(content: UI*): UI =
    button(
      cls := "ve-tool",
      cls("ve-tool-active") <-- active,
      aria.label := label,
      aria.pressed <-- active.map(_.toString),
      dataAttr("tooltip") := label,
      L.onClick.run(onClick),
      content
    )

  def toolButton(icon: Icon, label: String, onClick: => IO[Unit], disabled: Boolean = false): UI =
    button(
      cls                 := "ve-tool",
      aria.label          := label,
      dataAttr("tooltip") := label,
      L.disabled.bind(disabled),
      L.onClick.run(onClick),
      Icons(icon, 16)
    )

  val Swatches: List[String] = List(
    "#ffffff",
    "#f5efe6",
    "#e5e7eb",
    "#9ca3af",
    "#1f2937",
    "#000000",
    "#dc2626",
    "#f97316",
    "#eab308",
    "#16a34a",
    "#0d9488",
    "#0284c7",
    "#4f46e5",
    "#7c3aed",
    "#db2777",
    "#1e1b4b",
    "#166534",
    "#7f1d1d"
  )

  /** Colour picker: swatch grid + native colour input. */
  def colorPicker(current: Signal[Option[DesignColor]], onPick: DesignColor => IO[Unit]): UI =
    div(
      cls := "ve-colors",
      div(
        cls := "ve-swatches",
        Swatches.map { hex =>
          button(
            cls := "ve-swatch",
            cls("ve-swatch-active") <-- current.map(_.exists(_.hex == hex)),
            aria.label      := hex,
            backgroundColor := hex,
            L.onClick.run(onPick(DesignColor.unsafe(hex)))
          )
        }
      ),
      input(
        tpe := "color",
        cls := "ve-color-input",
        value <-- current.map(_.fold("#000000")(_.hex)),
        onChange.mapToValue.runWith(raw => DesignColor.parse(raw).toOption.fold(IO.unit)(onPick))
      )
    )

  /** Live SVG render of a page (thumbnails, template cards, review). */
  def pageArt(svg: String, extraClass: String = ""): UI =
    div(cls := (if extraClass.isEmpty then "ve-art" else s"ve-art $extraClass"), rawHtml(svg))
