package mpbuilder.editor.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.design.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.kit.components.Icons.Icon

/** Small form controls used by the editor panels (all styled by `EditorTheme.css`). */
object EditorWidgets:

  def fmt(v: Double, decimals: Int = 1): String =
    val p = math.pow(10, decimals)
    val r = math.round(v * p) / p
    if r == r.toLong.toDouble then r.toLong.toString else r.toString

  def panelSection(title: Signal[String], children: UI*): UI =
    div(cls := "ve-section", h4(cls := "ve-section-title", title), UI.fragment(children*))

  def field(label: Signal[String], control: UI): UI =
    label_(label, control)

  private def label_(label: Signal[String], control: UI): UI =
    L.label(cls := "ve-field", span(cls := "ve-field-label", label), control)

  /** Numeric input that commits on change (blur / Enter). */
  def number(
      value: Double,
      onCommit: Double => IO[Unit],
      step: Double = 0.5,
      min: Double = -10000,
      max: Double = 10000,
      decimals: Int = 1
  ): UI =
    input(
      tpe := "number",
      cls := "mp-input ve-num",
      bindValue(fmt(value, decimals)),
      stepAttr := (step).toString,
      minAttr  := (min).toString,
      maxAttr  := (max).toString,
      onChange.mapToValue.runWith(raw =>
        raw.replace(',', '.').toDoubleOption.filter(v => v >= min && v <= max) match
          case Some(v) => onCommit(v)
          case None    => IO.unit
      )
    )

  def slider(value: Double, min: Double, max: Double, step: Double, onInput: Double => IO[Unit]): UI =
    input(
      tpe      := "range",
      cls      := "ve-range",
      minAttr  := (min).toString,
      maxAttr  := (max).toString,
      stepAttr := (step).toString,
      L.value  := value.toString,
      L.onChange.mapToValue.runWith(raw => raw.toDoubleOption.fold(IO.unit: IO[Unit])(onInput))
    )

  def iconToggle(icon: Icon, label: String, active: Boolean, onClick: => IO[Unit]): UI =
    button(
      cls                 := (if active then "ve-tool ve-tool-active" else "ve-tool"),
      aria.label          := label,
      aria.pressed        := active.toString,
      dataAttr("tooltip") := label,
      L.onClick.run(onClick),
      Icons(icon, 16)
    )

  def textToggle(text: String, label: String, active: Boolean, onClick: => IO[Unit], extraClass: String = ""): UI =
    button(
      cls := (if active then "ve-tool ve-tool-active" else "ve-tool") + (if extraClass.nonEmpty then s" $extraClass"
                                                                         else ""),
      aria.label          := label,
      aria.pressed        := active.toString,
      dataAttr("tooltip") := label,
      L.onClick.run(onClick),
      text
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
  def colorPicker(current: Option[DesignColor], onPick: DesignColor => IO[Unit]): UI =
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
        tpe := "color",
        cls := "ve-color-input",
        bindValue(current.map(_.hex).getOrElse("#000000")),
        onChange.mapToValue.runWith(raw => DesignColor.parse(raw).toOption.fold(IO.unit: IO[Unit])(onPick))
      )
    )

  def selectBox[A](options: Seq[(A, String)], current: A, onSelect: A => IO[Unit])(using CanEqual[A, A]): UI =
    val indexed = options.zipWithIndex
    select(
      cls := "mp-input ve-select",
      bindValue(indexed.find(_._1._1 == current).map(_._2.toString).getOrElse("0")),
      onChange.mapToValue.runWith(raw =>
        raw.toIntOption.flatMap(i => options.lift(i)).fold(IO.unit: IO[Unit])(o => onSelect(o._1))
      ),
      indexed.map { case ((a, label), i) => option(bindValue(i.toString), selected.bind(a == current), label) }
    )

  /** Live SVG render of a page (thumbnails, template cards, review). */
  def pageArt(svg: String, extraClass: String = ""): UI =
    div(cls := (if extraClass.isEmpty then "ve-art" else s"ve-art $extraClass"), rawHtml(svg))
