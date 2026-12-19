package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.validation.{FieldMessage, FieldTone}
import zio.*

/** Numeric input fields (`int` and `decimal`) built on `<input type="text">` + [[InputFilter]] (never `<input
  * type="number">`), so caret positioning, [[FocusKeeper]], and Czech `,` / `.` decimals work seamlessly.
  *
  * Features:
  *   - Optional `−` / `+` stepper buttons (`stepButtons = true`) + ArrowUp / ArrowDown keyboard stepping
  *   - Optional unit suffix (`"mm"`, `"pcs"`, `"%"`, `"CZK"`)
  *   - Live inline range & parse error feedback when the user types an empty or out-of-bounds value
  */
object NumberField:

  def formatDecimal(v: BigDecimal): String =
    v.bigDecimal.stripTrailingZeros.toPlainString

  /** Integer input backed by a `VarRef[Int]` (keeps a raw draft buffer so typing partial/out-of-range values shows
    * inline validation rather than silently fighting the user).
    */
  def intOf(
      ref: VarRef[Int],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val(""),
      min: Option[Int] = None,
      max: Option[Int] = None,
      step: Int = 1,
      stepButtons: Boolean = false,
      unit: Option[String] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      externalError: Signal[Option[String]] = Val(None),
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      onCommit: Option[Int => UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  ): Node =
    val rawRef   = VarRef(ref.now().toString)
    val parseErr = VarRef[Option[String]](None)

    def checkAndApply(raw: String, loc: Locale): UIO[Unit] =
      val labels  = KitLabels.of(loc)
      val trimmed = raw.trim
      rawRef.set(raw) *> (
        if trimmed.isEmpty then parseErr.set(Some(labels.invalidNumber))
        else
          trimmed.toIntOption match
            case None => parseErr.set(Some(labels.invalidNumber))
            case Some(n) =>
              val outOfBounds =
                (min, max) match
                  case (Some(lo), Some(hi)) if n < lo || n > hi => Some(labels.rangeValue(lo.toString, hi.toString))
                  case (Some(lo), _) if n < lo                  => Some(labels.minValue(lo.toString))
                  case (_, Some(hi)) if n > hi                  => Some(labels.maxValue(hi.toString))
                  case _                                        => None
              outOfBounds match
                case Some(msg) => parseErr.set(Some(msg))
                case None      =>
                  parseErr.set(None) *> ref.set(n) *> onCommit.map(_(n)).getOrElse(ZIO.unit)
      )

    def bump(delta: Int): UIO[Unit] =
      ref.get.flatMap { cur =>
        val rawNext = cur + delta
        val clamped = max.fold(rawNext)(rawNext.min)
        val finalV  = min.fold(clamped)(clamped.max)
        rawRef.set(finalV.toString) *> parseErr.set(None) *> ref.set(finalV) *> onCommit
          .map(_(finalV))
          .getOrElse(ZIO.unit)
      }

    // Sync raw buffer when ref changes externally (e.g. preset button clicked)
    val syncBinder = ref.signal --> { n =>
      if rawRef.now().trim.toIntOption != Some(n) then
        rawRef.unsafeSet(n.toString)
        parseErr.unsafeSet(None)
    }

    val combinedErr: Signal[Option[String]] =
      externalError.combineWithFn(parseErr.signal)((ext, p) => ext.orElse(p)).distinct

    renderNumeric(
      rawSig = rawRef.signal,
      onRawInput = raw => locale.current.flatMap(l => checkAndApply(raw, l)),
      onStep = bump,
      canDec = ref.signal.map(cur => min.forall(cur > _)),
      canInc = ref.signal.map(cur => max.forall(cur < _)),
      stepDelta = step,
      filter = if min.exists(_ >= 0) then InputFilter.Digits else InputFilter.Allowed("0123456789-"),
      label = label,
      placeholder = placeholder,
      stepButtons = stepButtons,
      unit = unit,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = combinedErr,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      locale = locale,
      extraClass = extraClass,
      extraInputMods = Seq(syncBinder)
    )

  /** Controlled integer input for snapshot/immutable-draft views (e.g. Configurator). */
  def intControlled(
      current: Int,
      onValid: Int => UIO[Unit],
      label: Option[Node] = None,
      placeholder: String = "",
      min: Option[Int] = None,
      max: Option[Int] = None,
      step: Int = 1,
      stepButtons: Boolean = false,
      unit: Option[String] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Option[String] = None,
      readOnly: Boolean = false,
      disabled: Boolean = false,
      size: FieldSize = FieldSize.Md,
      locale: Locale = Locale("en"),
      extraClass: String = ""
  ): Node =
    val labels = KitLabels.of(locale)
    val localErr = VarRef[Option[String]](None)

    def handleRaw(raw: String): UIO[Unit] =
      val trimmed = raw.trim
      trimmed.toIntOption match
        case None =>
          localErr.set(Some(labels.invalidNumber))
        case Some(n) =>
          val oob = (min, max) match
            case (Some(lo), Some(hi)) if n < lo || n > hi => Some(labels.rangeValue(lo.toString, hi.toString))
            case (Some(lo), _) if n < lo                  => Some(labels.minValue(lo.toString))
            case (_, Some(hi)) if n > hi                  => Some(labels.maxValue(hi.toString))
            case _                                        => None
          oob match
            case Some(msg) => localErr.set(Some(msg))
            case None      => localErr.set(None) *> (if n != current then onValid(n) else ZIO.unit)

    def bump(delta: Int): UIO[Unit] =
      val rawNext = current + delta
      val clamped = max.fold(rawNext)(rawNext.min)
      val finalV  = min.fold(clamped)(clamped.max)
      localErr.set(None) *> (if finalV != current then onValid(finalV) else ZIO.unit)

    val combinedErr: Signal[Option[String]] =
      localErr.signal.map(l => error.orElse(l)).distinct

    renderNumeric(
      rawSig = Val(current.toString),
      onRawInput = handleRaw,
      onStep = bump,
      canDec = Val(min.forall(current > _)),
      canInc = Val(max.forall(current < _)),
      stepDelta = step,
      filter = if min.exists(_ >= 0) then InputFilter.Digits else InputFilter.Allowed("0123456789-"),
      label = label,
      placeholder = Val(placeholder),
      stepButtons = stepButtons,
      unit = unit,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = combinedErr,
      readOnly = Val(readOnly),
      disabled = Val(disabled),
      size = size,
      locale = Val(locale),
      extraClass = extraClass,
      extraInputMods = Nil
    )

  /** Decimal (`BigDecimal`) input backed by a `VarRef[BigDecimal]` accepting both `.` and `,` separators. */
  def decimalOf(
      ref: VarRef[BigDecimal],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val(""),
      min: Option[BigDecimal] = None,
      max: Option[BigDecimal] = None,
      step: BigDecimal = BigDecimal(1),
      stepButtons: Boolean = false,
      unit: Option[String] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      externalError: Signal[Option[String]] = Val(None),
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      onCommit: Option[BigDecimal => UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  ): Node =
    val rawRef   = VarRef(formatDecimal(ref.now()))
    val parseErr = VarRef[Option[String]](None)

    def parseBd(raw: String): Option[BigDecimal] =
      val normalized = raw.trim.replace(',', '.')
      if normalized.isEmpty || normalized == "." || normalized == "-" then None
      else scala.util.Try(BigDecimal(normalized)).toOption

    def checkAndApply(raw: String, loc: Locale): UIO[Unit] =
      val labels = KitLabels.of(loc)
      rawRef.set(raw) *> (
        parseBd(raw) match
          case None     => parseErr.set(Some(labels.invalidNumber))
          case Some(bd) =>
            val oob = (min, max) match
              case (Some(lo), Some(hi)) if bd < lo || bd > hi =>
                Some(labels.rangeValue(formatDecimal(lo), formatDecimal(hi)))
              case (Some(lo), _) if bd < lo => Some(labels.minValue(formatDecimal(lo)))
              case (_, Some(hi)) if bd > hi => Some(labels.maxValue(formatDecimal(hi)))
              case _                        => None
            oob match
              case Some(msg) => parseErr.set(Some(msg))
              case None      =>
                parseErr.set(None) *> ref.set(bd) *> onCommit.map(_(bd)).getOrElse(ZIO.unit)
      )

    def bump(delta: BigDecimal): UIO[Unit] =
      ref.get.flatMap { cur =>
        val rawNext = cur + delta
        val clamped = max.fold(rawNext)(rawNext.min)
        val finalV  = min.fold(clamped)(clamped.max)
        rawRef.set(formatDecimal(finalV)) *> parseErr.set(None) *> ref.set(finalV) *> onCommit
          .map(_(finalV))
          .getOrElse(ZIO.unit)
      }

    val syncBinder = ref.signal --> { bd =>
      if parseBd(rawRef.now()) != Some(bd) then
        rawRef.unsafeSet(formatDecimal(bd))
        parseErr.unsafeSet(None)
    }

    val combinedErr: Signal[Option[String]] =
      externalError.combineWithFn(parseErr.signal)((ext, p) => ext.orElse(p)).distinct

    renderNumeric(
      rawSig = rawRef.signal,
      onRawInput = raw => locale.current.flatMap(l => checkAndApply(raw, l)),
      onStep = bump,
      canDec = ref.signal.map(cur => min.forall(cur > _)),
      canInc = ref.signal.map(cur => max.forall(cur < _)),
      stepDelta = step,
      filter = if min.exists(_ >= BigDecimal(0)) then InputFilter.Decimal else InputFilter.Allowed("0123456789.,-"),
      label = label,
      placeholder = placeholder,
      stepButtons = stepButtons,
      unit = unit,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = combinedErr,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      locale = locale,
      extraClass = extraClass,
      extraInputMods = Seq(syncBinder)
    )

  /** Controlled decimal input for snapshot/immutable-draft views (e.g. Configurator dimensions). */
  def decimalControlled(
      current: BigDecimal,
      onValid: BigDecimal => UIO[Unit],
      label: Option[Node] = None,
      placeholder: String = "",
      min: Option[BigDecimal] = None,
      max: Option[BigDecimal] = None,
      step: BigDecimal = BigDecimal(1),
      stepButtons: Boolean = false,
      unit: Option[String] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Option[String] = None,
      readOnly: Boolean = false,
      disabled: Boolean = false,
      size: FieldSize = FieldSize.Md,
      locale: Locale = Locale("en"),
      extraClass: String = ""
  ): Node =
    val labels   = KitLabels.of(locale)
    val localErr = VarRef[Option[String]](None)

    def handleRaw(raw: String): UIO[Unit] =
      val normalized = raw.trim.replace(',', '.')
      scala.util.Try(BigDecimal(normalized)).toOption match
        case None => localErr.set(Some(labels.invalidNumber))
        case Some(bd) =>
          val oob = (min, max) match
            case (Some(lo), Some(hi)) if bd < lo || bd > hi =>
              Some(labels.rangeValue(formatDecimal(lo), formatDecimal(hi)))
            case (Some(lo), _) if bd < lo => Some(labels.minValue(formatDecimal(lo)))
            case (_, Some(hi)) if bd > hi => Some(labels.maxValue(formatDecimal(hi)))
            case _                        => None
          oob match
            case Some(msg) => localErr.set(Some(msg))
            case None      => localErr.set(None) *> (if bd != current then onValid(bd) else ZIO.unit)

    def bump(delta: BigDecimal): UIO[Unit] =
      val rawNext = current + delta
      val clamped = max.fold(rawNext)(rawNext.min)
      val finalV  = min.fold(clamped)(clamped.max)
      localErr.set(None) *> (if finalV != current then onValid(finalV) else ZIO.unit)

    val combinedErr: Signal[Option[String]] =
      localErr.signal.map(l => error.orElse(l)).distinct

    renderNumeric(
      rawSig = Val(formatDecimal(current)),
      onRawInput = handleRaw,
      onStep = bump,
      canDec = Val(min.forall(current > _)),
      canInc = Val(max.forall(current < _)),
      stepDelta = step,
      filter = if min.exists(_ >= BigDecimal(0)) then InputFilter.Decimal else InputFilter.Allowed("0123456789.,-"),
      label = label,
      placeholder = Val(placeholder),
      stepButtons = stepButtons,
      unit = unit,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = combinedErr,
      readOnly = Val(readOnly),
      disabled = Val(disabled),
      size = size,
      locale = Val(locale),
      extraClass = extraClass,
      extraInputMods = Nil
    )

  private def renderNumeric[N](
      rawSig: Signal[String],
      onRawInput: String => UIO[Unit],
      onStep: N => UIO[Unit],
      canDec: Signal[Boolean],
      canInc: Signal[Boolean],
      stepDelta: N,
      filter: InputFilter,
      label: Option[Node],
      placeholder: Signal[String],
      stepButtons: Boolean,
      unit: Option[String],
      required: Boolean,
      tooltip: Option[Signal[String]],
      helperText: Option[Node],
      error: Signal[Option[String]],
      readOnly: Signal[Boolean],
      disabled: Signal[Boolean],
      size: FieldSize,
      locale: Signal[Locale],
      extraClass: String,
      extraInputMods: Seq[Mod[Input]]
  )(using num: Numeric[N]): Node =
    val inputId = FieldChrome.freshId("mp-num")
    val descId  = s"$inputId-desc"
    val msgSig  = error.map(_.map(FieldMessage(FieldTone.Error, _))).distinct

    val inp = input(
      cls    := "mp-input-native",
      idAttr := inputId,
      L.value <-- rawSig,
      L.placeholder <-- placeholder,
      L.readOnly <-- readOnly,
      L.disabled <-- disabled,
      filter.modifier,
      aria.invalid <-- msgSig.map(_.isDefined.toString),
      if required then attr("aria-required") := "true" else emptyMod,
      attr("aria-describedby") <-- msgSig.map(m => if m.isDefined || helperText.isDefined then descId else ""),
      onInput.mapToValue.runWith(onRawInput),
      onChange.mapToValue.runWith(onRawInput),
      onKeyDown.runWith { ev =>
        readOnly.current.zip(disabled.current).flatMap {
          case (true, _) | (_, true) => ZIO.unit
          case _ =>
            ev.key match
              case "ArrowUp"   => ev.preventDefault(); onStep(stepDelta)
              case "ArrowDown" => ev.preventDefault(); onStep(num.negate(stepDelta))
              case _           => ZIO.unit
        }
      },
      extraInputMods
    )

    val stepsNode: Node =
      if !stepButtons then emptyNode
      else
        div(
          display.contents,
          child <-- readOnly.combineWithFn(disabled, canDec, canInc, locale) { (ro, dis, decOk, incOk, loc) =>
            if ro then emptyNode
            else
              val labels = KitLabels.of(loc)
              div(
                cls := "mp-input-steps",
                button(
                  typ        := "button",
                  cls        := "mp-input-action mp-field-step-dec",
                  L.disabled := (dis || !decOk),
                  aria.label := labels.decrease,
                  onClick.run(onStep(num.negate(stepDelta))),
                  Icons(Icon.Minus, 13)
                ),
                button(
                  typ        := "button",
                  cls        := "mp-input-action mp-field-step-inc",
                  L.disabled := (dis || !incOk),
                  aria.label := labels.increase,
                  onClick.run(onStep(stepDelta)),
                  Icons(Icon.Plus, 13)
                )
              )
          }
        )

    FieldChrome.render(
      inputId = inputId,
      label = label,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      message = msgSig,
      size = size,
      readOnly = readOnly,
      disabled = disabled,
      locale = locale,
      extraClass = extraClass
    )(
      inp,
      unit.map(u => span(cls := "mp-input-addon", u)).getOrElse(emptyNode),
      stepsNode
    )
  end renderNumeric
end NumberField
