package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.validation.{FieldMessage, FieldTone}
import zio.*

import java.time.{LocalDate, YearMonth}

/** Date picker over `java.time.LocalDate` built inside [[FieldChrome]], with ISO (`YYYY-MM-DD`) and Czech
  * (`D.M.YYYY`) text parsing, interactive Monday-first calendar popup, `min`/`max` bounds, Today & Clear buttons,
  * Escape-to-close, and inline validation.
  */
object DatePicker:

  def formatIso(d: LocalDate): String = d.toString

  def parseDate(raw: String): Option[LocalDate] =
    val s = raw.trim
    if s.isEmpty then None
    else
      scala.util.Try(LocalDate.parse(s)).toOption.orElse {
        // Accept Czech D.M.YYYY or D. M. YYYY
        val parts = s.split("\\.").map(_.trim)
        if parts.length == 3 then
          for
            day   <- parts(0).toIntOption
            month <- parts(1).toIntOption
            year  <- parts(2).toIntOption
            date  <- scala.util.Try(LocalDate.of(year, month, day)).toOption
          yield date
        else None
      }

  def of(
      ref: VarRef[Option[LocalDate]],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val("YYYY-MM-DD"),
      min: Option[LocalDate] = None,
      max: Option[LocalDate] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      externalError: Signal[Option[String]] = Val(None),
      clearable: Boolean = true,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      onChange: Option[Option[LocalDate] => UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  ): Node =
    val inputId  = FieldChrome.freshId("mp-dp")
    val openRef  = VarRef(false)
    val rawRef   = VarRef(ref.now().map(formatIso).getOrElse(""))
    val parseErr = VarRef[Option[String]](None)
    val viewYm   = VarRef(YearMonth.from(ref.now().getOrElse(LocalDate.now())))

    def setDate(next: Option[LocalDate]): UIO[Unit] =
      onChange.map(_(next)).getOrElse(ref.set(next))

    def validateBounds(d: LocalDate, labels: KitLabels): Option[String] =
      if min.exists(d.isBefore) then Some(labels.dateBeforeMin(formatIso(min.get)))
      else if max.exists(d.isAfter) then Some(labels.dateAfterMax(formatIso(max.get)))
      else None

    def handleRaw(raw: String, loc: Locale): UIO[Unit] =
      val labels  = KitLabels.of(loc)
      val trimmed = raw.trim
      rawRef.set(raw) *> (
        if trimmed.isEmpty then
          parseErr.set(None) *> setDate(None)
        else
          parseDate(trimmed) match
            case None => parseErr.set(Some(labels.invalidDate))
            case Some(d) =>
              validateBounds(d, labels) match
                case Some(msg) => parseErr.set(Some(msg))
                case None =>
                  parseErr.set(None) *> viewYm.set(YearMonth.from(d)) *> setDate(Some(d))
      )

    def pickDate(d: LocalDate): UIO[Unit] =
      rawRef.set(formatIso(d)) *> parseErr.set(None) *> viewYm.set(YearMonth.from(d)) *> openRef.set(false) *> setDate(Some(d))

    val syncBinder = ref.signal --> { opt =>
      val target = opt.map(formatIso).getOrElse("")
      if parseDate(rawRef.now()) != opt then
        rawRef.unsafeSet(target)
        parseErr.unsafeSet(None)
        opt.foreach(d => viewYm.unsafeSet(YearMonth.from(d)))
    }

    val msgSig = externalError.combineWithFn(parseErr.signal)((ext, p) => ext.orElse(p))
      .map(_.map(FieldMessage(FieldTone.Error, _)))
      .distinct

    val inp = input(
      cls    := "mp-input-native",
      idAttr := inputId,
      L.value <-- rawRef.signal,
      L.placeholder <-- placeholder,
      L.readOnly <-- readOnly,
      L.disabled <-- disabled,
      aria.invalid <-- msgSig.map(_.isDefined.toString),
      if required then attr("aria-required") := "true" else emptyMod,
      onInput.mapToValue.runWith(raw => locale.current.flatMap(l => handleRaw(raw, l))),
      onKeyDown.runWith(ev => if ev.key == "Escape" then openRef.set(false) else ZIO.unit),
      syncBinder
    )

    val clearBtn: Node =
      if !clearable then emptyNode
      else
        div(
          display.contents,
          child <-- rawRef.signal.combineWithFn(readOnly, disabled, locale) { (raw, ro, dis, loc) =>
            if raw.nonEmpty && !ro && !dis then
              button(
                typ        := "button",
                cls        := "mp-input-action mp-field-clear",
                aria.label := KitLabels.of(loc).clearField,
                onClick.run(rawRef.set("") *> parseErr.set(None) *> setDate(None)),
                Icons(Icon.Close, 13)
              )
            else emptyNode
          }
        )

    val calToggle: Node =
      button(
        typ        := "button",
        cls        := "mp-input-action mp-dp-toggle",
        aria.label := "Calendar",
        L.disabled <-- disabled.combineWithFn(readOnly)(_ || _),
        onClick.run(openRef.update(!_)),
        Icons(Icon.Calendar, 15)
      )

    val calendarPopup: Node =
      div(
        display.contents,
        child <-- openRef.signal.map { isOpen =>
          if !isOpen then emptyNode
          else
            div(
              display.contents,
              div(cls := "mp-action-menu-backdrop", onClick.run(openRef.set(false))),
              div(
                cls  := "mp-dp-panel",
                role := "dialog",
                onKeyDown.runWith(ev => if ev.key == "Escape" then openRef.set(false) else ZIO.unit),
                child <-- viewYm.signal.combineWithFn(ref.signal, locale) { (ym, selOpt, loc) =>
                  val labels   = KitLabels.of(loc)
                  val today    = LocalDate.now()
                  val firstDay = ym.atDay(1)
                  val leadPads = firstDay.getDayOfWeek.getValue - 1 // Monday = 0
                  val daysInM  = ym.lengthOfMonth()
                  val monthLbl = s"${labels.months(ym.getMonthValue - 1)} ${ym.getYear}"

                  div(
                    display.contents,
                    div(
                      cls := "mp-dp-head",
                      button(
                        typ        := "button",
                        cls        := "mp-icon-btn mp-icon-btn-sm",
                        aria.label := labels.prevMonth,
                        onClick.run(viewYm.update(_.minusMonths(1))),
                        Icons(Icon.ChevronLeft, 15)
                      ),
                      span(fontSize := "13px", fontWeight := "700", monthLbl),
                      button(
                        typ        := "button",
                        cls        := "mp-icon-btn mp-icon-btn-sm",
                        aria.label := labels.nextMonth,
                        onClick.run(viewYm.update(_.plusMonths(1))),
                        Icons(Icon.ChevronRight, 15)
                      )
                    ),
                    div(
                      cls := "mp-dp-grid",
                      labels.weekdaysShort.map(wd => span(cls := "mp-dp-wd", wd)),
                      (0 until leadPads).map(_ => span()),
                      (1 to daysInM).map { day =>
                        val date  = ym.atDay(day)
                        val isDis = min.exists(date.isBefore) || max.exists(date.isAfter)
                        val isSel = selOpt.contains(date)
                        val isTod = date == today
                        val dCls  = List("mp-dp-day") ++
                          Option.when(isTod)("mp-dp-day-today") ++
                          Option.when(isSel)("mp-dp-day-sel")
                        button(
                          typ        := "button",
                          cls        := dCls.mkString(" "),
                          L.disabled := isDis,
                          onClick.run(pickDate(date)),
                          day.toString
                        )
                      }
                    ),
                    div(
                      cls := "mp-dp-foot",
                      button(
                        typ        := "button",
                        cls        := "mp-btn mp-btn-ghost mp-btn-sm",
                        L.disabled := (min.exists(today.isBefore) || max.exists(today.isAfter)),
                        onClick.run(pickDate(today)),
                        labels.today
                      ),
                      if clearable then
                        button(
                          typ := "button",
                          cls := "mp-btn mp-btn-ghost mp-btn-sm",
                          onClick.run(rawRef.set("") *> parseErr.set(None) *> openRef.set(false) *> setDate(None)),
                          labels.clear
                        )
                      else emptyNode
                    )
                  )
                }
              )
            )
        }
      )

    div(
      cls := "mp-dp-wrap",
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
      )(inp, clearBtn, calToggle),
      calendarPopup
    )
  end of
end DatePicker

/** Paired start/end date range picker with automatic cross-field ordering validation (`end >= start`). */
object DateRangePicker:

  def of(
      startRef: VarRef[Option[LocalDate]],
      endRef: VarRef[Option[LocalDate]],
      label: Option[Node] = None,
      min: Option[LocalDate] = None,
      max: Option[LocalDate] = None,
      size: FieldSize = FieldSize.Md,
      locale: Signal[Locale] = Val(Locale("en"))
  ): Node =
    val rangeError: Signal[Option[String]] =
      startRef.signal.combineWithFn(endRef.signal, locale) { (sOpt, eOpt, loc) =>
        (sOpt, eOpt) match
          case (Some(s), Some(e)) if e.isBefore(s) => Some(KitLabels.of(loc).endBeforeStart)
          case _                                   => None
      }.distinct

    div(
      cls := "mp-field",
      label.map(lbl => div(cls := "mp-field-label", lbl)).getOrElse(emptyNode),
      FormLayout.grid(2)(
        DatePicker.of(
          ref = startRef,
          label = Some(span(child.text <-- locale.map(l => KitLabels.of(l).fromDate))),
          min = min,
          max = max,
          size = size,
          locale = locale
        ),
        DatePicker.of(
          ref = endRef,
          label = Some(span(child.text <-- locale.map(l => KitLabels.of(l).toDate))),
          min = min,
          max = max,
          externalError = rangeError,
          size = size,
          locale = locale
        )
      )
    )
end DateRangePicker
