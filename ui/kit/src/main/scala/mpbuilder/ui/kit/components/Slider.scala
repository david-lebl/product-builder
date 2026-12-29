package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** A number between two limits, where seeing the effect matters more than the exact value: zoom, opacity, rotation. The
  * value changes while the thumb is dragged. For exact values use `NumberField`.
  *
  * {{{
  * Slider(FieldPort.of("opacity", layer.map(_.opacity))(editor.setOpacity), t("opacity"))(0, 100)(_.suffix := "%")
  * Slider(zoom, t("zoom"))(0.25, 4.0)(_.step := 0.25, _.valueText(z => s"${(z * 100).round}\u00a0%"))
  * }}}
  *
  * To do something once, after the thumb is let go (e.g. one step of undo), add `onChange.run(…)`.
  */
object Slider:

  final case class Options[A] private[Slider] (
      private[Slider] val field: FieldConfig = FieldConfig(),
      private[Slider] val by: Option[A] = None,
      private[Slider] val write: Option[A => String] = None,
      private[Slider] val unit: Signal[String] = Val(""),
      private[Slider] val isValueHidden: Boolean = false
  ) extends FieldOptions[Options[A]]:
    protected def withField(change: FieldConfig => FieldConfig): Options[A] = copy(field = change(field))

    /** The distance between two values, counted from the lower limit; 1 unless given. */
    def step: Setting[A, Options[A]] = Setting(v => copy(by = Some(v)))

    /** A unit after the value, e.g. `mm`. Screen readers say it too. */
    override def suffix: LiveSetting[String, Options[A]] = LiveSetting(v => copy(unit = v))

    /** Writes the value, in place of the plain number. */
    def valueText(text: A => String): Options[A] = copy(write = Some(text))

    /** Keeps the written value for screen readers only. */
    def hideValue: Options[A] = copy(isValueHidden = true)
  end Options

  def apply[A](port: FieldPort[A], label: Live[String])(min: Live[A], max: Live[A])(mods: KitMod[Options[A]]*)(using
      num: Numeric[A],
      i18n: AppI18n[?]
  ): HtmlElement =
    val (o, extra) = KitMod.resolve(Options[A](), mods)
    val name       = label.signal
    val editable   = FieldChrome.editable(o.field)
    val step       = o.by.getOrElse(num.one)
    val limits     = min.signal.combineLatest(max.signal)

    val written: Signal[A => String] = i18n.locale.combineLatest(o.unit).map { (locale, unit) => value =>
      val number = o.write.fold {
        if locale.code == "cs" then value.toString.replace('.', ',') else value.toString
      }(_(value))
      if unit.isEmpty then number else s"$number\u00a0$unit"
    }
    val text = port.raw.combineLatest(written).map((value, write) => write(value))
    // As wide as the longest value, so that the track keeps its length while dragging.
    val width = limits.combineLatest(written).map { case ((from, to), write) =>
      Seq(from, to, num.plus(from, step)).map(write(_).length).max
    }
    val fill = port.raw.combineLatest(limits).map { case (value, (from, to)) =>
      val (low, high) = (num.toDouble(from), num.toDouble(to))
      if high <= low then 0.0 else ((num.toDouble(value) - low) / (high - low)).max(0).min(1)
    }

    FieldChrome.shell(
      port,
      name,
      o.field,
      control = UI.fragment(
        input(
          typ := "range",
          cls := "mp-slider",
          FieldChrome.control(port, name, o.field),
          minAttr <-- min.signal.map(_.toString),
          maxAttr <-- max.signal.map(_.toString),
          stepAttr := step.toString,
          // `readonly` means nothing to a range input: what the user does is undone below.
          ariaAttr("readonly") <-- o.field.readOnly.map(_.toString),
          ariaAttr("valuetext") <-- text,
          inContext(el => fill --> (part => el.ref.style.setProperty("--fill", part.toString))),
          controlled(
            // The browser moves the value into the limits, so it is set again after they change.
            value <-- port.raw.combineLatest(limits).map((value, _) => value.toString),
            onInput.mapToValue --> { raw =>
              if editable.peek() then num.parseString(raw).foreach(port.edit)
            }
          ),
          extra
        ),
        if o.isValueHidden then UI.empty
        else
          span(
            cls         := "mp-slider-value",
            aria.hidden := true,
            minWidth <-- width.map(n => s"${n}ch"),
            child.text <-- text
          )
      )
    )
  end apply
end Slider
