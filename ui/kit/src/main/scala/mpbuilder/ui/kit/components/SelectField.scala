package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.validation.{FieldMessage, FieldModel, FieldTone}
import zio.*

/** Typed `<select>` control inside [[FieldChrome]], with a custom theme-aware chevron, inline validation, helper text,
  * tooltip, leading icon, read-only & disabled states, and safe `selected` option binding across re-renders.
  */
object SelectField:

  final case class OptionItem[A](
      value: A,
      label: String,
      disabled: Boolean = false,
      key: Option[String] = None
  )

  def of[A](
      ref: VarRef[A],
      options: Seq[OptionItem[A]],
      label: Option[Node] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Signal[Option[String]] = Val(None),
      status: Signal[Option[FieldMessage]] = Val(None),
      leadingIcon: Option[Icon] = None,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      onSelect: Option[A => UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  )(using CanEqual[A, A]): Node =
    renderInternal(
      currentSig = ref.signal,
      onPick = a => onSelect.map(_(a)).getOrElse(ref.set(a)),
      options = options,
      label = label,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = error,
      status = status,
      leadingIcon = leadingIcon,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      onBlur = None,
      locale = locale,
      extraClass = extraClass
    )

  def bound[A](
      model: FieldModel[A],
      options: Seq[OptionItem[A]],
      label: Option[Node] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      status: Signal[Option[FieldMessage]] = Val(None),
      leadingIcon: Option[Icon] = None,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  )(using CanEqual[A, A]): Node =
    renderInternal(
      currentSig = model.value.signal,
      onPick = model.set,
      options = options,
      label = label,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = model.error,
      status = status,
      leadingIcon = leadingIcon,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      onBlur = Some(model.touch),
      locale = locale,
      extraClass = extraClass
    )

  def controlled[A](
      current: A,
      options: Seq[OptionItem[A]],
      onSelect: A => UIO[Unit],
      label: Option[Node] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Option[String] = None,
      leadingIcon: Option[Icon] = None,
      readOnly: Boolean = false,
      disabled: Boolean = false,
      size: FieldSize = FieldSize.Md,
      locale: Locale = Locale("en"),
      extraClass: String = ""
  )(using CanEqual[A, A]): Node =
    renderInternal(
      currentSig = Val(current),
      onPick = onSelect,
      options = options,
      label = label,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = Val(error),
      status = Val(None),
      leadingIcon = leadingIcon,
      readOnly = Val(readOnly),
      disabled = Val(disabled),
      size = size,
      onBlur = None,
      locale = Val(locale),
      extraClass = extraClass
    )

  private def renderInternal[A](
      currentSig: Signal[A],
      onPick: A => UIO[Unit],
      options: Seq[OptionItem[A]],
      label: Option[Node],
      required: Boolean,
      tooltip: Option[Signal[String]],
      helperText: Option[Node],
      error: Signal[Option[String]],
      status: Signal[Option[FieldMessage]],
      leadingIcon: Option[Icon],
      readOnly: Signal[Boolean],
      disabled: Signal[Boolean],
      size: FieldSize,
      onBlur: Option[UIO[Unit]],
      locale: Signal[Locale],
      extraClass: String
  )(using CanEqual[A, A]): Node =
    val inputId  = FieldChrome.freshId("mp-sel")
    val descId   = s"$inputId-desc"
    val msgSig   = FieldChrome.effectiveMessage(error, status)
    val indexed  = options.zipWithIndex.map { case (opt, idx) => (opt, opt.key.getOrElse(idx.toString)) }
    val iconSize = if size == FieldSize.Sm then 14 else 16

    val sel = select(
      cls    := "mp-input-native",
      idAttr := inputId,
      L.disabled <-- disabled,
      attr("aria-readonly") <-- readOnly.map(_.toString),
      aria.invalid <-- msgSig.map(_.exists(_.tone == FieldTone.Error).toString),
      if required then attr("aria-required") := "true" else emptyMod,
      attr("aria-describedby") <-- msgSig.map(m => if m.isDefined || helperText.isDefined then descId else ""),
      L.value <-- currentSig.map(cur => indexed.find(_._1.value == cur).map(_._2).getOrElse(indexed.headOption.map(_._2).getOrElse(""))),
      onChange.mapToValue.runWith { raw =>
        readOnly.current.flatMap { isRo =>
          if isRo then ZIO.unit
          else indexed.find(_._2 == raw).fold(ZIO.unit)(pair => onPick(pair._1.value))
        }
      },
      onBlur.map(eff => L.onBlur.run(eff)).getOrElse(emptyMod),
      indexed.map { case (opt, optVal) =>
        option(
          L.value    := optVal,
          L.disabled := opt.disabled,
          selected <-- currentSig.map(_ == opt.value),
          opt.label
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
      leadingIcon.map(ic => span(cls := "mp-input-addon", Icons(ic, iconSize))).getOrElse(emptyNode),
      sel,
      span(cls := "mp-input-addon", pointerEvents := "none", Icons(Icon.ChevronDown, 15))
    )
  end renderInternal
end SelectField
