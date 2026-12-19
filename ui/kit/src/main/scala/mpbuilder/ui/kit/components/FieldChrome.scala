package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.validation.{FieldMessage, FieldTone}

/** Size / density variant for form fields. */
enum FieldSize derives CanEqual:
  /** Compact (32px height) for toolbars, DataTable filters, and dense inspectors. */
  case Sm

  /** Standard (40px height, touch-friendly) for regular forms. */
  case Md

/** Shared visual & accessibility wrapper for all form fields (`TextField`, `TextArea`, `NumberField`, `SelectField`, …).
  *
  * Renders:
  *   1. Label row (`.mp-field-head`): `<label for=id>` + required `*` + optional [[Tooltip.help]] `(?)`
  *   2. Unified input container (`.mp-input-box`): border, focus-within ring, invalid/warning/valid/readonly/disabled
  *      states, leading/trailing addons, clear/action buttons, and the native control
  *   3. Footer row (`.mp-field-foot`): inline error/status message (replaces helper text by default, or stacks when
  *      `keepHelperOnError = true`) + optional character counter
  */
object FieldChrome:

  private var nextId = 0

  def freshId(prefix: String = "mp-fld"): String =
    nextId += 1
    s"$prefix-$nextId"

  /** Merges a plain error signal and an optional typed status message (errors take precedence). */
  def effectiveMessage(
      error: Signal[Option[String]],
      status: Signal[Option[FieldMessage]]
  ): Signal[Option[FieldMessage]] =
    error
      .combineWithFn(status) { (errOpt, stOpt) =>
        errOpt.map(FieldMessage(FieldTone.Error, _)).orElse(stOpt)
      }
      .distinct

  /** Renders the full field shell around `boxChildren` (which should include the native `<input>`/`<textarea>`/`<select>`). */
  def render(
      inputId: String,
      label: Option[Node] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      keepHelperOnError: Boolean = false,
      message: Signal[Option[FieldMessage]] = Val(None),
      counter: Option[Signal[(Int, Int)]] = None,
      size: FieldSize = FieldSize.Md,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      isTextArea: Boolean = false,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  )(boxChildren: Mod[HtmlElement]*): Node =
    val descId = s"$inputId-desc"

    val boxClass: Signal[String] =
      message
        .combineWithFn(readOnly, disabled) { (msgOpt, ro, dis) =>
          val parts = List.newBuilder[String]
          parts += "mp-input-box"
          if size == FieldSize.Sm then parts += "mp-input-box-sm"
          if isTextArea then parts += "mp-input-box-textarea"
          if dis then parts += "mp-input-box-disabled"
          else if ro then parts += "mp-input-box-readonly"
          msgOpt.foreach { m =>
            m.tone match
              case FieldTone.Error   => parts += "mp-input-box-invalid"
              case FieldTone.Warning => parts += "mp-input-box-warning"
              case FieldTone.Success => parts += "mp-input-box-valid"
          }
          parts.result().mkString(" ")
        }
        .distinct

    val hasHead = label.isDefined || tooltip.isDefined

    val headNode: Node =
      if !hasHead then emptyNode
      else
        div(
          cls := "mp-field-head",
          div(
            cls := (if size == FieldSize.Sm then "mp-field-label mp-field-label-sm" else "mp-field-label"),
            label match
              case Some(lbl) =>
                L.label(
                  forId         := inputId,
                  flexDirection.row,
                  alignItems    := "center",
                  gap           := "3px",
                  cursor        := "pointer",
                  lbl,
                  if required then span(cls := "mp-field-required", aria.hidden := true, "*") else emptyNode
                )
              case None => emptyNode,
            tooltip match
              case Some(tip) => Tooltip.help(tip, Tooltip.Placement.Top, locale)
              case None      => emptyNode
          )
        )

    def renderMessage(msg: FieldMessage): Node = msg.tone match
      case FieldTone.Error =>
        div(
          cls    := "mp-field-error",
          idAttr := descId,
          role   := "alert",
          span(marginTop := "1px", flexShrink := 0.0, Icons(Icon.AlertTriangle, 13)),
          span(msg.text)
        )
      case FieldTone.Warning =>
        div(
          cls    := "mp-field-warning",
          idAttr := descId,
          span(marginTop := "1px", flexShrink := 0.0, Icons(Icon.AlertTriangle, 13)),
          span(msg.text)
        )
      case FieldTone.Success =>
        div(
          cls    := "mp-field-success",
          idAttr := descId,
          span(marginTop := "1px", flexShrink := 0.0, Icons(Icon.CheckCircle, 13)),
          span(msg.text)
        )

    def renderCounter(cur: Int, max: Int): Node =
      val cCls =
        if cur > max then "mp-field-counter mp-field-counter-over"
        else if cur >= (max * 0.9).toInt && max > 0 then "mp-field-counter mp-field-counter-warn"
        else "mp-field-counter"
      span(cls := cCls, s"$cur / $max")

    val footNode: Node =
      val counterSig: Signal[Option[(Int, Int)]] = counter match
        case Some(c) => c.map(Some(_))
        case None    => Val(None)

      div(
        display.contents,
        child <-- message.combineWithFn(counterSig) { (msgOpt, cntOpt) =>
          val showHelper = helperText.isDefined && (msgOpt.isEmpty || keepHelperOnError)
          if msgOpt.isEmpty && !showHelper && cntOpt.isEmpty then emptyNode
          else
            div(
              cls := "mp-field-foot",
              div(
                flexDirection.column,
                gap      := "2px",
                flexGrow := 1.0,
                minWidth := "0",
                msgOpt.map(renderMessage).getOrElse(emptyNode),
                if showHelper then
                  div(
                    cls := "mp-field-helper",
                    if msgOpt.isEmpty then idAttr := descId else emptyMod,
                    helperText.getOrElse(emptyNode)
                  )
                else emptyNode
              ),
              cntOpt.map { case (c, m) => renderCounter(c, m) }.getOrElse(emptyNode)
            )
        }
      )

    div(
      cls := (if extraClass.isEmpty then "mp-field" else s"mp-field $extraClass"),
      headNode,
      div(
        cls <-- boxClass,
        boxChildren
      ),
      footNode
    )
  end render
end FieldChrome
