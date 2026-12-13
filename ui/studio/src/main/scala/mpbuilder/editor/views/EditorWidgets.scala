package mpbuilder.editor.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.kit.components.Icons.Icon

/** Small form controls used by the editor panels (all styled by `EditorTheme.css`). */
object EditorWidgets:

  def fmt(v: Double, decimals: Int = 1): String =
    val p = math.pow(10, decimals)
    val r = math.round(v * p) / p
    if r == r.toLong.toDouble then r.toLong.toString else r.toString

  def panelSection(title: Signal[String], children: Mod[HtmlElement]*): Node =
    div(cls := "ve-section", h4(cls := "ve-section-title", child.text <-- title), children)

  def field(caption: Signal[String], control: Node): Node =
    label(cls := "ve-field", span(cls := "ve-field-label", child.text <-- caption), control)

  /** Numeric input that commits on change (blur / Enter). */
  def number(
      current: Double,
      onCommit: Double => UIO[Unit],
      step: Double = 0.5,
      min: Double = -10000,
      max: Double = 10000,
      decimals: Int = 1
  ): Node =
    input(
      typ      := "number",
      cls      := "mp-input ve-num",
      value    := fmt(current, decimals),
      stepAttr := (step).toString,
      minAttr  := (min).toString,
      maxAttr  := (max).toString,
      onChange.mapToValue.runWith(raw =>
        raw.replace(',', '.').toDoubleOption.filter(v => v >= min && v <= max) match
          case Some(v) => onCommit(v)
          case None    => ZIO.unit
      )
    )

  def slider(current: Double, min: Double, max: Double, step: Double, onSlide: Double => UIO[Unit]): Node =
    input(
      typ      := "range",
      cls      := "ve-range",
      minAttr  := min.toString,
      maxAttr  := max.toString,
      stepAttr := step.toString,
      value    := current.toString,
      onChange.mapToValue.map(_.toDoubleOption).collect { case Some(v) => v }.runWith(onSlide)
    )

  def iconToggle(icon: Icon, label: String, active: Boolean, onClick: => UIO[Unit]): Node =
    button(
      cls                 := (if active then "ve-tool ve-tool-active" else "ve-tool"),
      aria.label          := label,
      aria.pressed        := active.toString,
      dataAttr("tooltip") := label,
      L.onClick.run(onClick),
      Icons(icon, 16)
    )

  def textToggle(text: String, label: String, active: Boolean, onClick: => UIO[Unit], extraClass: String = ""): Node =
    button(
      cls := ((if active then "ve-tool ve-tool-active" else "ve-tool") + (if extraClass.nonEmpty then s" $extraClass"
                                                                          else "")),
      aria.label          := label,
      aria.pressed        := active.toString,
      dataAttr("tooltip") := label,
      L.onClick.run(onClick),
      text
    )

  def toolButton(icon: Icon, label: String, onClick: => UIO[Unit], disabled: Boolean = false): Node =
    button(
      cls                 := "ve-tool",
      aria.label          := label,
      dataAttr("tooltip") := label,
      L.disabled          := disabled,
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
  def colorPicker(current: Option[DesignColor], onPick: DesignColor => UIO[Unit]): Node =
    div(
      cls := "ve-colors",
      div(
        cls := "ve-swatches",
        Swatches.map { hex =>
          val active = current.exists(_.hex == hex)
          button(
            cls             := (if active then "ve-swatch ve-swatch-active" else "ve-swatch"),
            aria.label      := hex,
            backgroundColor := hex,
            L.onClick.run(onPick(DesignColor.unsafe(hex)))
          )
        }
      ),
      input(
        typ   := "color",
        cls   := "ve-color-input",
        value := current.map(_.hex).getOrElse("#000000"),
        onChange.mapToValue.runWith(raw => DesignColor.parse(raw).toOption.fold(ZIO.unit: UIO[Unit])(onPick))
      )
    )

  def selectBox[A](options: Seq[(A, String)], current: A, onSelect: A => UIO[Unit])(using CanEqual[A, A]): Node =
    val indexed = options.zipWithIndex
    select(
      cls   := "mp-input ve-select",
      value := indexed.find(_._1._1 == current).map(_._2.toString).getOrElse("0"),
      onChange.mapToValue.runWith(raw =>
        raw.toIntOption.flatMap(i => options.lift(i)).fold(ZIO.unit: UIO[Unit])(o => onSelect(o._1))
      ),
      indexed.map { case ((a, label), i) => option(value := i.toString, selected := (a == current), label) }
    )

  /** Live SVG render of a page (thumbnails, template cards, review). */
  def pageArt(svg: String, extraClass: String = ""): Node =
    div(cls := (if extraClass.isEmpty then "ve-art" else s"ve-art $extraClass"), innerHtml := svg)
