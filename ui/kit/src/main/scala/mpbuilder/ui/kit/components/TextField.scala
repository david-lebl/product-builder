package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.validation.{FieldMessage, FieldModel, FieldTone}
import org.scalajs.dom
import zio.*

/** Single-line text input with unified Vaadin-style chrome: label, required indicator, tooltip, leading/trailing icons
  * or text affixes, optional clear button, read-only & disabled states, inline validation, helper text, and counter.
  *
  * Three binding styles:
  *   - [[TextField.bound]] — binds a [[FieldModel]] (auto-wires value, blur touch, inline error, clear)
  *   - [[TextField.of]] — binds a [[VarRef]] with optional external error/status signals
  *   - [[TextField.controlled]] — snapshot value + `onInput` callback for immutable-draft views
  */
object TextField:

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
      leadingIcon: Option[Icon] = None,
      prefix: Option[Node] = None,
      trailingIcon: Option[Icon] = None,
      suffix: Option[Node] = None,
      clearable: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      inputType: String = "text",
      inputFilter: Option[InputFilter] = None,
      autoComplete: Option[String] = None,
      maxLength: Option[Int] = None,
      showCounter: Boolean = false,
      onChange: Option[String => UIO[Unit]] = None,
      onBlur: Option[UIO[Unit]] = None,
      onEnter: Option[UIO[Unit]] = None,
      ariaLabel: Option[Signal[String]] = None,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = "",
      inputMods: Seq[Mod[Input]] = Nil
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
      leadingIcon = leadingIcon,
      prefix = prefix,
      trailingIcon = trailingIcon,
      suffix = suffix,
      clearable = clearable,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      inputType = Val(inputType),
      inputFilter = inputFilter,
      autoComplete = autoComplete,
      maxLength = maxLength,
      showCounter = showCounter,
      onBlur = onBlur,
      onEnter = onEnter,
      ariaLabel = ariaLabel,
      locale = locale,
      extraClass = extraClass,
      inputMods = inputMods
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
      leadingIcon: Option[Icon] = None,
      prefix: Option[Node] = None,
      trailingIcon: Option[Icon] = None,
      suffix: Option[Node] = None,
      clearable: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      inputType: String = "text",
      inputFilter: Option[InputFilter] = None,
      autoComplete: Option[String] = None,
      maxLength: Option[Int] = None,
      showCounter: Boolean = false,
      onEnter: Option[UIO[Unit]] = None,
      ariaLabel: Option[Signal[String]] = None,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = "",
      inputMods: Seq[Mod[Input]] = Nil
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
      leadingIcon = leadingIcon,
      prefix = prefix,
      trailingIcon = trailingIcon,
      suffix = suffix,
      clearable = clearable,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      inputType = Val(inputType),
      inputFilter = inputFilter,
      autoComplete = autoComplete,
      maxLength = maxLength,
      showCounter = showCounter,
      onBlur = Some(model.touch),
      onEnter = onEnter,
      ariaLabel = ariaLabel,
      locale = locale,
      extraClass = extraClass,
      inputMods = inputMods
    )

  def controlled(
      value: String,
      onInput: String => UIO[Unit],
      label: Option[Node] = None,
      placeholder: String = "",
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      keepHelperOnError: Boolean = false,
      error: Option[String] = None,
      status: Option[FieldMessage] = None,
      leadingIcon: Option[Icon] = None,
      prefix: Option[Node] = None,
      trailingIcon: Option[Icon] = None,
      suffix: Option[Node] = None,
      clearable: Boolean = false,
      readOnly: Boolean = false,
      disabled: Boolean = false,
      size: FieldSize = FieldSize.Md,
      inputType: String = "text",
      inputFilter: Option[InputFilter] = None,
      autoComplete: Option[String] = None,
      maxLength: Option[Int] = None,
      showCounter: Boolean = false,
      onBlur: Option[UIO[Unit]] = None,
      onEnter: Option[UIO[Unit]] = None,
      ariaLabel: Option[String] = None,
      locale: Locale = Locale("en"),
      extraClass: String = "",
      inputMods: Seq[Mod[Input]] = Nil
  ): Node =
    renderInternal(
      valueSig = Val(value),
      setValue = onInput,
      label = label,
      placeholder = Val(placeholder),
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      keepHelperOnError = keepHelperOnError,
      error = Val(error),
      status = Val(status),
      leadingIcon = leadingIcon,
      prefix = prefix,
      trailingIcon = trailingIcon,
      suffix = suffix,
      clearable = clearable,
      readOnly = Val(readOnly),
      disabled = Val(disabled),
      size = size,
      inputType = Val(inputType),
      inputFilter = inputFilter,
      autoComplete = autoComplete,
      maxLength = maxLength,
      showCounter = showCounter,
      onBlur = onBlur,
      onEnter = onEnter,
      ariaLabel = ariaLabel.map(Val(_)),
      locale = Val(locale),
      extraClass = extraClass,
      inputMods = inputMods
    )

  private[components] def renderInternal(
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
      leadingIcon: Option[Icon],
      prefix: Option[Node],
      trailingIcon: Option[Icon],
      suffix: Option[Node],
      clearable: Boolean,
      readOnly: Signal[Boolean],
      disabled: Signal[Boolean],
      size: FieldSize,
      inputType: Signal[String],
      inputFilter: Option[InputFilter],
      autoComplete: Option[String],
      maxLength: Option[Int],
      showCounter: Boolean,
      onBlur: Option[UIO[Unit]],
      onEnter: Option[UIO[Unit]],
      ariaLabel: Option[Signal[String]],
      locale: Signal[Locale],
      extraClass: String,
      inputMods: Seq[Mod[Input]],
      trailingActions: Option[dom.HTMLInputElement => Node] = None
  ): Node =
    val inputId  = FieldChrome.freshId("mp-txt")
    val descId   = s"$inputId-desc"
    val msgSig   = FieldChrome.effectiveMessage(error, status)
    val iconSize = if size == FieldSize.Sm then 14 else 16

    var nativeEl: Option[dom.HTMLInputElement] = None

    val describedBy: Signal[String] =
      msgSig.map { msgOpt =>
        if msgOpt.isDefined || helperText.isDefined then descId else ""
      }.distinct

    val counterOpt: Option[Signal[(Int, Int)]] =
      if showCounter then maxLength.map(max => valueSig.map(v => (v.length, max))) else None

    val inp = input(
      cls    := "mp-input-native",
      idAttr := inputId,
      typ <-- inputType,
      L.value <-- valueSig,
      L.placeholder <-- placeholder,
      L.readOnly <-- readOnly,
      L.disabled <-- disabled,
      aria.invalid <-- msgSig.map(_.exists(_.tone == FieldTone.Error).toString),
      if required then attr("aria-required") := "true" else emptyMod,
      attr("aria-describedby") <-- describedBy,
      ariaLabel.map(al => aria.label <-- al).getOrElse(emptyMod),
      autoComplete.map(ac => L.autoComplete := ac).getOrElse(emptyMod),
      maxLength.map(m => L.maxLength := m).getOrElse(emptyMod),
      inputFilter.map(_.modifier).getOrElse(emptyMod),
      onMountCallback(ctx => nativeEl = Some(ctx.thisNode.ref)),
      onInput.mapToValue.runWith(setValue),
      onBlur.map(eff => L.onBlur.run(eff)).getOrElse(emptyMod),
      onEnter
        .map(eff =>
          onKeyDown.runWith { ev =>
            if ev.key == "Enter" then
              ev.preventDefault()
              eff
            else ZIO.unit
          }
        )
        .getOrElse(emptyMod),
      inputMods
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
      locale = locale,
      extraClass = extraClass
    )(
      leadingIcon.map(ic => span(cls := "mp-input-addon", Icons(ic, iconSize))).getOrElse(emptyNode),
      prefix.map(p => span(cls := "mp-input-addon", p)).getOrElse(emptyNode),
      inp,
      clearButton,
      trailingActions.map(fn => fn(inp.ref)).getOrElse(emptyNode),
      trailingIcon.map(ic => span(cls := "mp-input-addon", Icons(ic, iconSize))).getOrElse(emptyNode),
      suffix.map(s => span(cls := "mp-input-addon", s)).getOrElse(emptyNode)
    )
  end renderInternal
end TextField

/** Email input preset over [[TextField]] (`type="email"`, `autocomplete="email"`, leading mail icon). */
object EmailField:
  def of(
      ref: VarRef[String],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val("name@example.com"),
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Signal[Option[String]] = Val(None),
      clearable: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      showIcon: Boolean = true,
      onEnter: Option[UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en"))
  ): Node =
    TextField.of(
      ref = ref,
      label = label,
      placeholder = placeholder,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = error,
      leadingIcon = if showIcon then Some(Icon.Mail) else None,
      clearable = clearable,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      inputType = "email",
      autoComplete = Some("email"),
      onEnter = onEnter,
      locale = locale,
      inputMods = Seq(attr("inputmode") := "email")
    )

  def bound(
      model: FieldModel[String],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val("name@example.com"),
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      clearable: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      showIcon: Boolean = true,
      onEnter: Option[UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en"))
  ): Node =
    TextField.bound(
      model = model,
      label = label,
      placeholder = placeholder,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      leadingIcon = if showIcon then Some(Icon.Mail) else None,
      clearable = clearable,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      inputType = "email",
      autoComplete = Some("email"),
      onEnter = onEnter,
      locale = locale,
      inputMods = Seq(attr("inputmode") := "email")
    )

/** Phone input preset over [[TextField]] (`type="tel"`, `autocomplete="tel"`, leading phone icon). */
object PhoneField:
  def of(
      ref: VarRef[String],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val("+420 601 234 567"),
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Signal[Option[String]] = Val(None),
      clearable: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      showIcon: Boolean = true,
      locale: Signal[Locale] = Val(Locale("en"))
  ): Node =
    TextField.of(
      ref = ref,
      label = label,
      placeholder = placeholder,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = error,
      leadingIcon = if showIcon then Some(Icon.Phone) else None,
      clearable = clearable,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      inputType = "tel",
      autoComplete = Some("tel"),
      locale = locale,
      inputMods = Seq(attr("inputmode") := "tel")
    )

  def bound(
      model: FieldModel[String],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val("+420 601 234 567"),
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      clearable: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      showIcon: Boolean = true,
      locale: Signal[Locale] = Val(Locale("en"))
  ): Node =
    TextField.bound(
      model = model,
      label = label,
      placeholder = placeholder,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      leadingIcon = if showIcon then Some(Icon.Phone) else None,
      clearable = clearable,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      inputType = "tel",
      autoComplete = Some("tel"),
      locale = locale,
      inputMods = Seq(attr("inputmode") := "tel")
    )

/** Password field with a built-in reveal/hide toggle (`Icon.Eye` / `Icon.EyeOff`). */
object PasswordField:
  def of(
      ref: VarRef[String],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val(""),
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Signal[Option[String]] = Val(None),
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      showIcon: Boolean = true,
      autoComplete: Option[String] = Some("current-password"),
      onEnter: Option[UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en"))
  ): Node =
    renderPassword(
      valueSig = ref.signal,
      setValue = ref.set,
      error = error,
      onBlur = None,
      label = label,
      placeholder = placeholder,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      showIcon = showIcon,
      autoComplete = autoComplete,
      onEnter = onEnter,
      locale = locale
    )

  def bound(
      model: FieldModel[String],
      label: Option[Node] = None,
      placeholder: Signal[String] = Val(""),
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      showIcon: Boolean = true,
      autoComplete: Option[String] = Some("current-password"),
      onEnter: Option[UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en"))
  ): Node =
    renderPassword(
      valueSig = model.value.signal,
      setValue = model.set,
      error = model.error,
      onBlur = Some(model.touch),
      label = label,
      placeholder = placeholder,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      showIcon = showIcon,
      autoComplete = autoComplete,
      onEnter = onEnter,
      locale = locale
    )

  private def renderPassword(
      valueSig: Signal[String],
      setValue: String => UIO[Unit],
      error: Signal[Option[String]],
      onBlur: Option[UIO[Unit]],
      label: Option[Node],
      placeholder: Signal[String],
      required: Boolean,
      tooltip: Option[Signal[String]],
      helperText: Option[Node],
      readOnly: Signal[Boolean],
      disabled: Signal[Boolean],
      size: FieldSize,
      showIcon: Boolean,
      autoComplete: Option[String],
      onEnter: Option[UIO[Unit]],
      locale: Signal[Locale]
  ): Node =
    val revealed = VarRef(false)
    TextField.renderInternal(
      valueSig = valueSig,
      setValue = setValue,
      label = label,
      placeholder = placeholder,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      keepHelperOnError = false,
      error = error,
      status = Val(None),
      leadingIcon = if showIcon then Some(Icon.Lock) else None,
      prefix = None,
      trailingIcon = None,
      suffix = None,
      clearable = false,
      readOnly = readOnly,
      disabled = disabled,
      size = size,
      inputType = revealed.signal.map(if _ then "text" else "password"),
      inputFilter = None,
      autoComplete = autoComplete,
      maxLength = None,
      showCounter = false,
      onBlur = onBlur,
      onEnter = onEnter,
      ariaLabel = None,
      locale = locale,
      extraClass = "",
      inputMods = Nil,
      trailingActions = Some(_ =>
        div(
          display.contents,
          child <-- revealed.signal.combineWithFn(disabled, locale) { (isVis, dis, loc) =>
            val labels = KitLabels.of(loc)
            button(
              typ          := "button",
              cls          := "mp-input-action mp-password-toggle",
              L.disabled   := dis,
              aria.pressed := isVis.toString,
              aria.label   := (if isVis then labels.hidePassword else labels.showPassword),
              onClick.run(revealed.update(!_)),
              Icons(if isVis then Icon.EyeOff else Icon.Eye, 15)
            )
          }
        )
      )
    )

/** Search field with leading search icon, automatic clear button, and Escape-to-clear. */
object SearchField:
  def of(
      ref: VarRef[String],
      placeholder: Signal[String] = Val("Search..."),
      label: Option[Node] = None,
      size: FieldSize = FieldSize.Md,
      disabled: Signal[Boolean] = Val(false),
      onSearch: Option[String => UIO[Unit]] = None,
      onEnter: Option[UIO[Unit]] = None,
      ariaLabel: Option[Signal[String]] = None,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  ): Node =
    TextField.of(
      ref = ref,
      label = label,
      placeholder = placeholder,
      leadingIcon = Some(Icon.Search),
      clearable = true,
      disabled = disabled,
      size = size,
      onChange = onSearch,
      onEnter = onEnter,
      ariaLabel = ariaLabel.orElse(if label.isEmpty then Some(placeholder) else None),
      locale = locale,
      extraClass = extraClass,
      inputMods = Seq(
        role := "searchbox",
        onKeyDown.runWith { ev =>
          if ev.key == "Escape" then onSearch.map(_("")).getOrElse(ref.set("")) else ZIO.unit
        }
      )
    )
