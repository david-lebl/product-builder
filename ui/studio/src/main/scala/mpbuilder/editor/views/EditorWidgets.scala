package mpbuilder.editor.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.editor.EditorBridge
import mpbuilder.ui.kit.components.{Button, Icons, NumberField, SelectField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{LinkedField, Rule}
import mpbuilder.ui.kit.i18n.AppI18n

/** Small controls of the editor panels. They mount once and follow signals of the document: replacing an input while
  * it is being used would drop the focus, a half-typed number or an open colour dialog.
  */
object EditorWidgets:

  def fmt(v: Double, decimals: Int = 1): String =
    val p = math.pow(10, decimals)
    val r = math.round(v * p) / p
    if r == r.toLong.toDouble then r.toLong.toString else r.toString

  def panelSection(title: Signal[String], children: Mod[HtmlElement]*): Node =
    div(cls := "ve-section", h4(cls := "ve-section-title", child.text <-- title), children)

  def field(caption: Signal[String], control: Node): Node =
    label(cls := "ve-field", span(cls := "ve-field-label", child.text <-- caption), control)

  /** Number of the document, written when the edit is complete (blur, Enter, arrow keys): one undo step per edit. */
  def number(
      id: String,
      caption: Signal[String],
      current: Signal[Double],
      onCommit: Double => UIO[Unit],
      step: Double = 0.5,
      min: Double = -10000,
      max: Double = 10000,
      decimals: Int = 1
  ): NumberField =
    val (low, high) = (BigDecimal(min), BigDecimal(max))
    val rule        = Rule.decimal.andThen(Rule.between(low, high)).map(_.toDouble)
    val field       = NumberField
      .linked(LinkedField.onCommit(id, current, rule, (n: Double) => fmt(n, decimals))(onCommit))
      .label(caption)
      .small
      .decimal
      .step(BigDecimal(step))
      .min(low)
      .max(high)
    if min < 0 then field.signed else field

  /** Slider writing its value when released. */
  def slider(current: Signal[Double], min: Double, max: Double, step: Double, onSlide: Double => UIO[Unit]): Node =
    input(
      typ      := "range",
      cls      := "ve-range",
      minAttr  := min.toString,
      maxAttr  := max.toString,
      stepAttr := step.toString,
      value <-- current.map(_.toString).distinct,
      onChange.mapToValue.map(_.toDoubleOption).collect { case Some(v) => v }.runWith(onSlide)
    )

  /** [[slider]] with its value next to it. */
  def valueSlider(current: Signal[Double], min: Double, max: Double, step: Double, text: Double => String)(
      onSlide: Double => UIO[Unit]
  ): Node =
    div(
      cls := "ve-row ve-row-tight",
      slider(current, min, max, step, onSlide),
      span(cls := "ve-range-val", child.text <-- current.map(text))
    )

  def iconToggle(icon: Live[Icon], label: Text, active: Live[Boolean], onClick: => UIO[Unit]): Node =
    tool(label, onClick, active = Some(Live.signal(active)))(child <-- Live.signal(icon).distinct.map(Icons(_, 16)))

  def textToggle(
      text: String,
      label: String,
      active: Live[Boolean],
      onClick: => UIO[Unit],
      extraClass: String = ""
  ): Node =
    tool(label, onClick, active = Some(Live.signal(active)))(cls := extraClass, text)

  def toolButton(icon: Icon, label: String, onClick: => UIO[Unit], disabled: Live[Boolean] = false): Node =
    tool(label, onClick)(L.disabled <-- Live.signal(disabled), Icons(icon, 16))

  private def tool(label: Text, onClick: => UIO[Unit], active: Option[Signal[Boolean]] = None)(
      content: Mod[HtmlElement]*
  ): HtmlElement =
    button(
      typ := "button",
      cls := "ve-tool",
      active.map(on =>
        Seq[Mod[HtmlElement]](cls("ve-tool-active") <-- on, aria.pressed <-- on.map(_.toString).distinct)
      ),
      aria.label <-- Live.signal(label),
      dataAttr("tooltip") <-- Live.signal(label),
      L.onClick.run(onClick),
      content
    )

  /** One choice of a `ve-seg` strip. */
  def segment(label: Signal[String], active: Signal[Boolean], disabled: Live[Boolean] = false)(
      onClick: => UIO[Unit]
  ): Node =
    button(
      typ := "button",
      cls := "ve-seg-btn",
      cls("ve-seg-btn-active") <-- active,
      aria.pressed <-- active.map(_.toString).distinct,
      L.disabled <-- Live.signal(disabled),
      L.onClick.run(onClick),
      child.text <-- label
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
  def colorPicker(current: Signal[Option[DesignColor]], onPick: DesignColor => UIO[Unit]): Node =
    val hex = current.map(_.map(_.hex)).distinct
    div(
      cls := "ve-colors",
      div(
        cls := "ve-swatches",
        Swatches.map { swatch =>
          button(
            typ := "button",
            cls := "ve-swatch",
            cls("ve-swatch-active") <-- hex.map(_.contains(swatch)),
            aria.label      := swatch,
            backgroundColor := swatch,
            L.onClick.run(onPick(DesignColor.unsafe(swatch)))
          )
        }
      ),
      input(
        typ := "color",
        cls := "ve-color-input",
        value <-- hex.map(_.getOrElse("#000000")),
        onChange.mapToValue.runWith(raw => DesignColor.parse(raw).toOption.fold(ZIO.unit: UIO[Unit])(onPick))
      )
    )

  def selectBox[A](
      id: String,
      caption: Signal[String],
      options: Live[Seq[A]],
      current: Signal[A],
      onSelect: A => UIO[Unit]
  )(text: A => Text)(using CanEqual[A, A]): SelectField[A] =
    SelectField
      .controlled[A](current.map(Some(_)), chosen => ZIO.foreachDiscard(chosen)(onSelect), id, options)(text)
      .label(caption)
      .small

  /** Opens the browser's file picker (`BrowserEditor` listens for the attribute). */
  def uploadButton(text: Signal[String]): Button =
    Button(text, ZIO.unit).primary.icon(Icon.Upload).mods(dataAttr(EditorBridge.UploadAttr) := "true")

  /** Live SVG render of a page (thumbnails, template cards, review). */
  def pageArt(svg: String, extraClass: String = ""): Node =
    div(cls := (if extraClass.isEmpty then "ve-art" else s"ve-art $extraClass"), innerHtml := svg)
