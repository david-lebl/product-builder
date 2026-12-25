package mpbuilder.editor.views

import kyo.*
import kyo.UI.*
import mpbuilder.design.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{IconButton, Icons, NumberField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.*
import mpbuilder.ui.kit.form.{NumberBindings, Rule}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import scala.math.BigDecimal.RoundingMode

/** Small form controls used by the editor panels (all styled by `EditorTheme.css`). */
object EditorWidgets:

  def fmt(v: Double, decimals: Int = 1): String =
    val p = math.pow(10, decimals)
    val r = math.round(v * p) / p
    if r == r.toLong.toDouble then r.toLong.toString else r.toString

  def panelSection(title: Signal[String], children: UI*): UI =
    div.cssClass("ve-section")(
      h4(title).cssClass("ve-section-title"),
      UI.fragment(children*)
    )

  /** A number of `owner`, shown with `decimals` places. The up and down arrow keys change it by `step`. */
  def numberField(
      numbers: NumberBindings,
      owner: ElementId,
      id: String,
      label: Signal[String],
      value: Signal[Double],
      min: Double,
      max: Double,
      step: Double = 0.5,
      decimals: Int = 1
  )(onChange: Double => Unit < Async): NumberField =
    val shown = value.map(v => BigDecimal(v).setScale(decimals, RoundingMode.HALF_UP))
    val rule  = Rule.decimal(Some(BigDecimal(min)), Some(BigDecimal(max)))
    val field = NumberField(numbers(id, shown, rule, owner)(v => onChange(v.toDouble)), label).small
      .arrowStep(BigDecimal(step), BigDecimal(min), BigDecimal(max))
    if min < 0 then field.negative else field

  /** A labelled slider; `text` writes its value next to it. */
  def slider(
      label: Signal[String],
      value: Signal[Double],
      min: Double,
      max: Double,
      step: Double,
      text: Option[Double => String] = None
  )(onInput: Double => Unit < Async): UI =
    UI.label.cssClass("ve-field")(
      span(label).cssClass("ve-field-label"),
      value.render { v =>
        val range = rangeInput.cssClass("ve-range").min(min).max(max).step(step).value(v).onChange(onInput)
        text.fold[UI](range)(t => div.cssClass("ve-row ve-row-tight")(range, span(t(v)).cssClass("ve-range-val")))
      }
    )

  def closeButton(i18n: AppI18n[Language], onClose: => Unit < Async): IconButton =
    IconButton(Icon.Close, i18n.locale.map(KitLabels.of(_).close)).small.onClick(onClose)

  def iconToggle(icon: Icon, label: String, active: Boolean, onClick: => Unit < Async): UI =
    button
      .cssClass(if active then "ve-tool ve-tool-active" else "ve-tool")
      .aria("label", label)
      .aria("pressed", active.toString)
      .data("tooltip", label)
      .onClick(onClick)(Icons(icon, 16))

  def textToggle(text: String, label: String, active: Boolean, onClick: => Unit < Async, extraClass: String = ""): UI =
    button
      .cssClass((if active then "ve-tool ve-tool-active" else "ve-tool") + (if extraClass.nonEmpty then s" $extraClass"
                                                                            else ""))
      .aria("label", label)
      .aria("pressed", active.toString)
      .data("tooltip", label)
      .onClick(onClick)(text)

  def toolButton(icon: Icon, label: String, onClick: => Unit < Async, disabled: Boolean = false): UI =
    button
      .cssClass("ve-tool")
      .aria("label", label)
      .data("tooltip", label)
      .disabled(disabled)
      .onClick(onClick)(Icons(icon, 16))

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
  def colorPicker(current: Option[DesignColor], onPick: DesignColor => Unit < Async): UI =
    div.cssClass("ve-colors")(
      div.cssClass("ve-swatches")(
        Swatches.map { hex =>
          val active = current.exists(_.hex == hex)
          button
            .cssClass(if active then "ve-swatch ve-swatch-active" else "ve-swatch")
            .aria("label", hex)
            .style(Style.bg(Style.Color.hex(hex).getOrElse(Style.Color.white)))
            .onClick(onPick(DesignColor.unsafe(hex)))
        }*
      ),
      colorInput
        .cssClass("ve-color-input")
        .value(current.map(_.hex).getOrElse("#000000"))
        .onChange(raw => DesignColor.parse(raw).toOption.fold(Kyo.unit: Unit < Async)(onPick))
    )

  /** Live SVG render of a page (thumbnails, template cards, review). */
  def pageArt(svg: String, extraClass: String = ""): UI =
    div.cssClass(if extraClass.isEmpty then "ve-art" else s"ve-art $extraClass")(UI.rawHtml(svg))
