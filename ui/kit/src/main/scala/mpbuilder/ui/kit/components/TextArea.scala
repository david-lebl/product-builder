package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.validation.{FieldMessage, FieldModel, FieldTone}
import org.scalajs.dom
import zio.*

/** Multi-line text area inside [[FieldChrome]] with inline validation, helper text, optional live character counter,
  * clear button, read-only, and disabled states.
  */
object TextArea:

  def of(
      ref: VarRef[String],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val(""),
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      keepHelperOnError: Boolean = false,
      error: Signal[Option[String]] = Val(None),
      status: Signal[Option[FieldMessage]] = Val(None),
      rows: Int = 3,
      minHeight: Option[String] = None,
      maxLength: Option[Int] = None,
      showCounter: Boolean = false,
      clearable: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      onChange: Option[String => UIO[Unit]] = None,
      onBlur: Option[UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  ): Node =
    renderInternal(
      valueSig = ref.signal,
      setValue = v => onChange.map(_(v)).getOrElse(ref.set(v)),
      label = label,
      placeholder = placeholder,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      keepHelperOnError = keepHelperOnError,
      error = error,
      status = status,
      rows = rows,
      minHeight = minHeight,
      maxLength = maxLength,
      showCounter = showCounter,
      clearable = clearable,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      onBlur = onBlur,
      locale = locale,
      extraClass = extraClass
    )

  def bound(
      model: FieldModel[String],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val(""),
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      keepHelperOnError: Boolean = false,
      status: Signal[Option[FieldMessage]] = Val(None),
      rows: Int = 3,
      minHeight: Option[String] = None,
      maxLength: Option[Int] = None,
      showCounter: Boolean = false,
      clearable: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  ): Node =
    renderInternal(
      valueSig = model.value.signal,
      setValue = model.set,
      label = label,
      placeholder = placeholder,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      keepHelperOnError = keepHelperOnError,
      error = model.error,
      status = status,
      rows = rows,
      minHeight = minHeight,
      maxLength = maxLength,
      showCounter = showCounter,
      clearable = clearable,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      onBlur = Some(model.touch),
      locale = locale,
      extraClass = extraClass
    )

  def controlled(
      value: String,
      onInput: String => UIO[Unit],
      label: Option[Node] = None,
      placeholder: String = "",
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Option[String] = None,
      rows: Int = 3,
      minHeight: Option[String] = None,
      maxLength: Option[Int] = None,
      showCounter: Boolean = false,
      clearable: Boolean = false,
      readOnly: Boolean = false,
      disabled: Boolean = false,
      size: FieldSize = FieldSize.Md,
      locale: Locale = Locale("en"),
      extraClass: String = ""
  ): Node =
    renderInternal(
      valueSig = Val(value),
      setValue = onInput,
      label = label,
      placeholder = Val(placeholder),
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      keepHelperOnError = false,
      error = Val(error),
      status = Val(None),
      rows = rows,
      minHeight = minHeight,
      maxLength = maxLength,
      showCounter = showCounter,
      clearable = clearable,
      readOnly = Val(readOnly),
      disabled = Val(disabled),
      size = size,
      onBlur = None,
      locale = Val(locale),
      extraClass = extraClass
    )

  private def renderInternal(
      valueSig: Signal[String],
      setValue: String => UIO[Unit],
      label: Option[Node],
      placeholder: Signal[String],
      required: Boolean,
      tooltip: Option[Signal[String]],
      helperText: Option[Node],
      keepHelperOnError: Boolean,
      error: Signal[Option[String]],
      status: Signal[Option[FieldMessage]],
      rows: Int,
      minHeight: Option[String],
      maxLength: Option[Int],
      showCounter: Boolean,
      clearable: Boolean,
      readOnly: Signal[Boolean],
      disabled: Signal[Boolean],
      size: FieldSize,
      onBlur: Option[UIO[Unit]],
      locale: Signal[Locale],
      extraClass: String
  ): Node =
    val inputId = FieldChrome.freshId("mp-ta")
    val descId  = s"$inputId-desc"
    val msgSig  = FieldChrome.effectiveMessage(error, status)

    var nativeEl: Option[dom.HTMLTextAreaElement] = None

    val describedBy: Signal[String] =
      msgSig.map(m => if m.isDefined || helperText.isDefined then descId else "").distinct

    val counterOpt: Option[Signal[(Int, Int)]] =
      if showCounter then maxLength.map(max => valueSig.map(v => (v.length, max))) else None

    val ta = textArea(
      cls    := "mp-input-native",
      idAttr := inputId,
      L.rows := rows,
      minHeight.map(h => L.minHeight := h).getOrElse(emptyMod),
      L.value <-- valueSig,
      L.placeholder <-- placeholder,
      L.readOnly <-- readOnly,
      L.disabled <-- disabled,
      aria.invalid <-- msgSig.map(_.exists(_.tone == FieldTone.Error).toString),
      if required then attr("aria-required") := "true" else emptyMod,
      attr("aria-describedby") <-- describedBy,
      maxLength.map(m => L.maxLength := m).getOrElse(emptyMod),
      onMountCallback(ctx => nativeEl = Some(ctx.thisNode.ref)),
      onInput.mapToValue.runWith(setValue),
      onBlur.map(eff => L.onBlur.run(eff)).getOrElse(emptyMod)
    )

    val clearButton: Node =
      if !clearable then emptyNode
      else
        div(
          display.contents,
          child <-- valueSig
            .combineWithFn(readOnly, disabled, locale) { (v, ro, dis, loc) =>
              if v.nonEmpty && !ro && !dis then
                button(
                  typ        := "button",
                  cls        := "mp-input-action mp-field-clear",
                  aria.label := KitLabels.of(loc).clearField,
                  onClick.run(setValue("") *> ZIO.succeed(nativeEl.foreach(_.focus()))),
                  Icons(Icon.Close, 13)
                )
              else emptyNode
            }
        )

    FieldChrome.render(
      inputId = inputId,
      label = label,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      keepHelperOnError = keepHelperOnError,
      message = msgSig,
      counter = counterOpt,
      size = size,
      readOnly = readOnly,
      disabled = disabled,
      isTextArea = true,
      locale = locale,
      extraClass = extraClass
    )(ta, clearButton)
  end renderInternal
end TextArea
