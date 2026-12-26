package mpbuilder.ui.kit.components

import java.time.LocalDate

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{Dates, FieldPort}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import org.scalajs.dom

/** Date: typed, or chosen from a calendar (the button, or Arrow Down in the field).
  *
  * {{{
  * val deadline = FormField.text("deadline", Rule.date(min = Some(Dates.today())))
  * DateField(deadline, t("deadline"))(_.required, _.min := Dates.today())
  * }}}
  *
  * The raw value is ISO (`2026-12-24`) as soon as the text is a date in any format [[Dates.parse]] knows, and the text
  * itself before that. The field shows it in the format of the language.
  */
object DateField:

  final case class Options private[DateField] (
      private[DateField] val field: FieldConfig,
      private[DateField] val limits: Signal[DayLimits] = Val(DayLimits()),
      private[DateField] val isClearable: Boolean = false
  ) extends FieldOptions[Options]:
    protected def withField(change: FieldConfig => FieldConfig): Options          = copy(field = change(field))
    private def limit[A](v: Signal[A])(set: (DayLimits, A) => DayLimits): Options =
      copy(limits = limits.combineLatest(v).map(set(_, _)))

    /** The first day the calendar offers. Typed text is checked by the field's rule. */
    def min: LiveSetting[LocalDate, Options] = LiveSetting(limit(_)((l, day) => l.copy(min = Some(day))))

    /** The last day the calendar offers. */
    def max: LiveSetting[LocalDate, Options] = LiveSetting(limit(_)((l, day) => l.copy(max = Some(day))))

    /** Days the calendar does not offer, e.g. weekends. */
    def dayDisabled(test: LocalDate => Boolean): Options = limit(Val(test))((l, t) => l.copy(isDisabled = t))

    /** Shows a clear button while there is a value. */
    def clearable: Options = copy(isClearable = true)
  end Options

  def apply(port: FieldPort[String], label: Live[String])(mods: KitMod[Options]*)(using
      i18n: AppI18n[?]
  ): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(DateInput.defaults), mods)
    val name       = label.signal
    val isOpen     = Var(false)
    val chosen     = port.raw.map(Dates.parse).distinct

    def calendar(input: => dom.Element): HtmlElement =
      Calendar(
        chosen.peek().getOrElse(Dates.today()),
        FieldChrome.named(name)(_.calendar(_)),
        o.limits,
        chosen.map(day => (day, day))
      ) { day =>
        port.edit(day.toString)
        isOpen.set(false)
      }.amend(Overlay.popup(ZIO.succeed(isOpen.set(false)), DateInput.boxOf(input)))

    DateInput(port, name, o.field, isOpen, o.isClearable, extra)(input =>
      child.maybe <-- isOpen.signal.distinct.map(Option.when(_)(calendar(input)))
    )
  end apply
end DateField

/** The text field of [[DateField]] and of each end of a [[DateRangeField]]. */
private[components] object DateInput:

  def defaults(using i18n: AppI18n[?]): FieldConfig =
    FieldConfig(placeholder = i18n.locale.map(KitLabels.of(_).dateFormat))

  def boxOf(input: dom.Element): dom.Element = input.closest(".mp-input-box")

  def apply(
      port: FieldPort[String],
      label: Signal[String],
      c: FieldConfig,
      isOpen: Var[Boolean],
      isClearable: Boolean,
      extra: UI
  )(popup: (=> dom.Element) => UI)(using i18n: AppI18n[?]): HtmlElement =
    // What the user is typing stays as typed until they leave the field, although its raw value is already ISO.
    var typed = Option.empty[String]
    val again = Var(())
    val shown = port.raw.combineLatest(i18n.locale).combineLatest(again.signal).map { case ((raw, locale), _) =>
      typed.filter(canonical(_) == raw).getOrElse(Dates.parse(raw).fold(raw)(Dates.format(_, locale)))
    }
    val textPort = FieldPort.of(port.id, shown, port.issue, () => { typed = None; again.set(()) })(text =>
      ZIO.succeed {
        typed = Some(text)
        port.edit(canonical(text))
        again.set(())
      }
    )
    val editable                  = FieldChrome.editable(c)
    lazy val control: HtmlElement = input(
      typ          := "text",
      autoComplete := "off",
      inputMode    := "numeric",
      FieldChrome.control(textPort, label, c),
      FieldChrome.text(textPort, c),
      onKeyDown.filter(_.key == "ArrowDown").compose(_.filterWith(editable)) --> { e =>
        e.preventDefault()
        isOpen.set(true)
      },
      extra
    )
    val toggle = button(
      typ := "button",
      cls := "mp-input-action",
      aria.label <-- FieldChrome.named(label)(_.openCalendar(_)),
      ariaAttr("haspopup") := "dialog",
      aria.expanded <-- isOpen.signal,
      disabled <-- editable.map(!_),
      inContext { self =>
        onClick --> { _ =>
          // Safari does not focus a clicked button, and the closed calendar gives the focus back to where it was.
          self.ref.focus()
          isOpen.update(!_)
        }
      },
      Icons(Icon.Calendar, 15)
    )
    FieldChrome
      .shell(
        port,
        label,
        c,
        control = control,
        trailing = UI.fragment(
          if isClearable then FieldChrome.clearButton(textPort, label, c) else UI.empty,
          toggle,
          popup(control.ref)
        ),
        boxClass = "mp-date-box"
      )
      .amend(inContext { field =>
        // Choosing in the calendar is not leaving the field yet.
        eventProp[dom.FocusEvent]("focusout") --> { e =>
          if !staysInside(field.ref, e) then port.blur()
        }
      })
  end apply

  private def canonical(text: String): String = Dates.parse(text).fold(text)(_.toString)

  private def staysInside(field: dom.Element, e: dom.FocusEvent): Boolean =
    def inCalendar(target: dom.EventTarget): Boolean = target match
      case el: dom.Element => el.closest(".mp-cal") != null
      case _               => false
    e.relatedTarget match
      case to: dom.Element => field.contains(to) || inCalendar(to)
      // A closed calendar gives the focus back.
      case _ => inCalendar(e.target)
end DateInput
