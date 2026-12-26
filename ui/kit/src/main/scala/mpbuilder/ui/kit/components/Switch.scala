package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.validation.FieldModel
import zio.*

/** Accessible boolean toggle switch (`role="switch"`, `aria-checked`) with optional description, sizes (`Sm`/`Md`),
  * read-only, and disabled states.
  */
object Switch:

  def of(
      ref: VarRef[Boolean],
      label: Node,
      description: Option[Node] = None,
      size: FieldSize = FieldSize.Md,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      onChange: Option[Boolean => UIO[Unit]] = None
  ): Node =
    renderInternal(
      checkedSig = ref.signal,
      toggle = ref.get.flatMap(cur => onChange.map(_(!cur)).getOrElse(ref.set(!cur))),
      label = label,
      description = description,
      size = size,
      readOnly = readOnly,
      disabled = disabled
    )

  def bound(
      model: FieldModel[Boolean],
      label: Node,
      description: Option[Node] = None,
      size: FieldSize = FieldSize.Md,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false)
  ): Node =
    renderInternal(
      checkedSig = model.value.signal,
      toggle = model.value.get.flatMap(cur => model.set(!cur) *> model.touch),
      label = label,
      description = description,
      size = size,
      readOnly = readOnly,
      disabled = disabled
    )

  def controlled(
      checked: Boolean,
      onChange: Boolean => UIO[Unit],
      label: Node,
      description: Option[Node] = None,
      size: FieldSize = FieldSize.Md,
      readOnly: Boolean = false,
      disabled: Boolean = false
  ): Node =
    renderInternal(
      checkedSig = Val(checked),
      toggle = onChange(!checked),
      label = label,
      description = description,
      size = size,
      readOnly = Val(readOnly),
      disabled = Val(disabled)
    )

  private def renderInternal(
      checkedSig: Signal[Boolean],
      toggle: => UIO[Unit],
      label: Node,
      description: Option[Node],
      size: FieldSize,
      readOnly: Signal[Boolean],
      disabled: Signal[Boolean]
  ): Node =
    val id       = FieldChrome.freshId("mp-sw")
    val trackCls = checkedSig.map { on =>
      val parts = List.newBuilder[String]
      parts += "mp-switch-track"
      if size == FieldSize.Sm then parts += "mp-switch-track-sm"
      if on then parts += "mp-switch-track-on"
      parts.result().mkString(" ")
    }

    div(
      cls <-- disabled.map(d => if d then "mp-switch-wrap mp-switch-wrap-disabled" else "mp-switch-wrap"),
      button(
        typ                  := "button",
        role                 := "switch",
        idAttr               := id,
        cls <-- trackCls,
        attr("aria-checked") <-- checkedSig.map(_.toString),
        L.disabled <-- disabled,
        onClick.run(readOnly.current.flatMap(ro => if ro then ZIO.unit else toggle)),
        span(cls := "mp-switch-thumb", aria.hidden := true)
      ),
      L.label(
        forId      := id,
        stackXs,
        cursor     := "pointer",
        fontSize   := (if size == FieldSize.Sm then "13px" else "14px"),
        fontWeight := "600",
        span(label),
        description.map(d => span(smallText, fontWeight := "400", d)).getOrElse(emptyNode)
      )
    )
end Switch
