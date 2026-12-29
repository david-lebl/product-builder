package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort, Rule}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*

/** A colour offered by a [[ColorPicker]]. Screen readers say the name: "Red" is more help than a code. */
final case class ColorSwatch(hex: String, name: Live[String])

object ColorSwatch:
  def apply(hex: String): ColorSwatch = ColorSwatch(hex, hex)

/** A colour: one of the swatches, a code, or the browser's own picker, which changes the value while the user drags in
  * it.
  *
  * {{{
  * ColorPicker(FieldPort.of("text-color", style.map(_.color))(editor.setColor), t("color"))(
  *   _.swatches := brandColours.map(c => ColorSwatch(c.hex, t(c.key))),
  *   _.recent <-- design.map(_.usedColours)
  * )
  * }}}
  *
  * The value is `#1a2b3c`, or empty when there is none. The port gets only whole colours: a code that is not finished
  * stays in the field, with an error once the user leaves, and the port keeps the last colour.
  */
object ColorPicker:

  /** Greys and one strong tone of each hue. */
  val DefaultSwatches: Seq[ColorSwatch] = Seq(
    "#000000",
    "#374151",
    "#9ca3af",
    "#e5e7eb",
    "#ffffff",
    "#dc2626",
    "#f97316",
    "#eab308",
    "#16a34a",
    "#0d9488",
    "#0284c7",
    "#4f46e5",
    "#7c3aed",
    "#db2777"
  ).map(ColorSwatch(_))

  final case class Options private[ColorPicker] (
      private[ColorPicker] val field: FieldConfig = FieldConfig(),
      private[ColorPicker] val offered: Signal[Seq[ColorSwatch]] = Val(DefaultSwatches),
      private[ColorPicker] val used: Signal[Seq[String]] = Val(Nil)
  ) extends FieldOptions[Options]:
    protected def withField(change: FieldConfig => FieldConfig): Options = copy(field = change(field))

    /** In place of [[DefaultSwatches]]; none with `Nil`. */
    def swatches: LiveSetting[Seq[ColorSwatch], Options] = LiveSetting(v => copy(offered = v))

    /** A second row, for colours used lately or elsewhere in the document. */
    def recent: LiveSetting[Seq[String], Options] = LiveSetting(v => copy(used = v))
  end Options

  /** A typed code, for as long as the value is one of `standsFor`. */
  final private case class Draft(text: String, standsFor: Set[String]) derives CanEqual

  private var pickers = 0

  private def parse(text: String): Option[String] = Rule.hexColor(text).toOption

  private val codeFormat = InputFormat.filter("hex")(c => c == '#' || Character.digit(c, 16) >= 0)

  def apply(port: FieldPort[String], label: Live[String])(mods: KitMod[Options]*)(using
      i18n: AppI18n[?]
  ): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val c          = o.field
    val name       = label.signal
    val locked     = FieldChrome.editable(c).map(!_)
    val current    = port.raw.map(parse).distinct
    val draft      = VarRef(Option.empty[Draft])
    val isLeft     = VarRef(false)
    val code       = port.raw
      .combineLatest(draft)
      .map((raw, typed) => typed.filter(_.standsFor(raw)).fold(raw)(_.text))
      .distinct
    val unfinished = code
      .combineLatest(port.raw)
      .combineLatest(isLeft)
      .map { case ((text, raw), left) =>
        Option.when(left && text != raw && parse(text).isEmpty)(FieldIssue.InvalidColor)
      }
    pickers += 1
    val radios = s"${port.id}-$pickers"

    def typed(text: String): Unit =
      val before = port.raw.peek()
      parse(text) match
        case Some(hex) =>
          isLeft.unsafeSet(false)
          // The text stands for the value before and after the change, so the change does not replace it.
          draft.unsafeSet(Some(Draft(text, Set(before, hex))))
          port.edit(hex)
          draft.unsafeSet(Some(Draft(text, Set(port.raw.peek()))))
        case None => draft.unsafeSet(Some(Draft(text, Set(before))))

    def pick(hex: String): Unit =
      draft.unsafeSet(None)
      isLeft.unsafeSet(false)
      port.edit(hex)

    def leave(): Unit =
      val isWhole = parse(code.peek()).isDefined
      if isWhole then draft.unsafeSet(None)
      isLeft.unsafeSet(!isWhole)
      port.blur()

    // What the shell needs: its errors are those of the code and of the field.
    val group = FieldPort.of(
      port.id,
      port.raw,
      unfinished.combineLatest(port.issue).map((own, given_) => own.orElse(given_)),
      () => leave()
    )(hex => zio.ZIO.succeed(port.edit(hex)))

    val well = input(
      typ := "color",
      cls := "mp-color-well",
      cls("mp-color-well-none") <-- current.map(_.isEmpty),
      aria.label <-- FieldChrome.named(name)(_.openColorPicker(_)),
      disabled <-- locked,
      controlled(value <-- current.map(_.getOrElse("#000000")), onInput.mapToValue --> (pick(_)))
    )

    val text = input(
      typ              := "text",
      idAttr           := s"${port.id}-code",
      cls              := "mp-input-native mp-input-number",
      autoComplete     := "off",
      spellCheck       := false,
      maxLength        := 7,
      aria.describedBy := FieldChrome.messageId(port.id),
      aria.label <-- FieldChrome.named(name)(_.colorCode(_)),
      ariaAttr("invalid") <-- group.issue.map(_.isDefined.toString),
      placeholder <-- c.placeholder.map(own => if own.isEmpty then "#RRGGBB" else own),
      disabled <-- c.disabled,
      readOnly <-- c.readOnly,
      controlled(
        value <-- code,
        onInput.map { ev =>
          codeFormat.applyTo(ev.target)
          ev
        }.mapToValue --> (typed(_))
      ),
      extra
    )

    /** Native radios: one stop for Tab, and the arrow keys move the choice. */
    def swatches(part: String, caption: KitLabels => String, isNamed: Boolean, all: Signal[Seq[ColorSwatch]]): UI =
      val title = i18n.locale.map(l => caption(KitLabels.of(l)))
      val edits = VarRef(0)
      val valid = all.map(_.flatMap(s => parse(s.hex).map(hex => s.copy(hex = hex))).distinctBy(_.hex))
      div(
        cls := "mp-color-part",
        hidden <-- valid.map(_.isEmpty),
        if isNamed then span(cls := "mp-color-caption", aria.hidden := true, child.text <-- title) else UI.empty,
        div(
          cls  := "mp-color-grid",
          role := "radiogroup",
          aria.label <-- title,
          children <-- valid.split(_.hex) { (hex, _, swatch) =>
            val spoken = swatch.flatMapSwitch(_.name.signal)
            input(
              cls             := "mp-color-swatch",
              nameAttr        := s"$radios-$part",
              backgroundColor := hex,
              aria.label <-- spoken,
              title_ <-- spoken,
              disabled <-- locked,
              ChoiceGroup.toggle("radio", current.map(_.contains(hex)), _ => pick(hex), edits = edits)
            )
          }
        )
      )
    end swatches

    FieldChrome.groupShell(group, name, c, "group") {
      div(
        cls := "mp-color",
        div(
          cls := "mp-input-box",
          cls := (if c.size == FieldSize.Sm then "mp-input-box-sm" else ""),
          well,
          c.leading,
          text,
          FieldChrome.spinner(c),
          c.trailing
        ),
        swatches("offered", _.swatches, isNamed = false, o.offered),
        swatches("recent", _.recentColors, isNamed = true, o.used.map(_.map(ColorSwatch(_))))
      )
    }
  end apply

  private val title_ = com.raquo.laminar.api.L.title
end ColorPicker
