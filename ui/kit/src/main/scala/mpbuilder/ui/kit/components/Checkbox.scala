package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.validation.{FieldMessage, FieldModel, FieldTone}
import zio.*

/** Accessible checkbox control with optional description, indeterminate state, read-only, disabled, and inline error. */
object Checkbox:

  def of(
      ref: VarRef[Boolean],
      label: Node,
      description: Option[Node] = None,
      indeterminate: Signal[Boolean] = Val(false),
      error: Signal[Option[String]] = Val(None),
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      onChange: Option[Boolean => UIO[Unit]] = None
  ): Node =
    renderInternal(
      checkedSig = ref.signal,
      setChecked = b => onChange.map(_(b)).getOrElse(ref.set(b)),
      label = label,
      description = description,
      indeterminate = indeterminate,
      error = error,
      readOnly = readOnly,
      disabled = disabled,
      onBlur = None
    )

  def bound(
      model: FieldModel[Boolean],
      label: Node,
      description: Option[Node] = None,
      indeterminate: Signal[Boolean] = Val(false),
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false)
  ): Node =
    renderInternal(
      checkedSig = model.value.signal,
      setChecked = model.set,
      label = label,
      description = description,
      indeterminate = indeterminate,
      error = model.error,
      readOnly = readOnly,
      disabled = disabled,
      onBlur = Some(model.touch)
    )

  def controlled(
      checked: Boolean,
      onChange: Boolean => UIO[Unit],
      label: Node,
      description: Option[Node] = None,
      indeterminate: Boolean = false,
      error: Option[String] = None,
      readOnly: Boolean = false,
      disabled: Boolean = false
  ): Node =
    renderInternal(
      checkedSig = Val(checked),
      setChecked = onChange,
      label = label,
      description = description,
      indeterminate = Val(indeterminate),
      error = Val(error),
      readOnly = Val(readOnly),
      disabled = Val(disabled),
      onBlur = None
    )

  private def renderInternal(
      checkedSig: Signal[Boolean],
      setChecked: Boolean => UIO[Unit],
      label: Node,
      description: Option[Node],
      indeterminate: Signal[Boolean],
      error: Signal[Option[String]],
      readOnly: Signal[Boolean],
      disabled: Signal[Boolean],
      onBlur: Option[UIO[Unit]]
  ): Node =
    val id     = FieldChrome.freshId("mp-chk")
    val descId = s"$id-desc"
    val lblCls = disabled.combineWithFn(readOnly) { (dis, ro) =>
      if dis then "mp-check-label mp-check-label-disabled"
      else if ro then "mp-check-label mp-check-label-readonly"
      else "mp-check-label"
    }

    div(
      cls := "mp-field",
      L.label(
        cls <-- lblCls,
        forId := id,
        input(
          typ    := "checkbox",
          cls    := "mp-check-input",
          idAttr := id,
          L.checked <-- checkedSig,
          L.disabled <-- disabled,
          L.indeterminate <-- indeterminate,
          aria.invalid <-- error.map(_.isDefined.toString),
          attr("aria-describedby") <-- error.map(e => if e.isDefined then descId else ""),
          L.onChange.mapToChecked.runWith { next =>
            readOnly.current.flatMap(ro => if ro then ZIO.unit else setChecked(next))
          },
          onBlur.map(eff => L.onBlur.run(eff)).getOrElse(emptyMod)
        ),
        div(
          stackXs,
          span(label),
          description.map(d => span(smallText, d)).getOrElse(emptyNode)
        )
      ),
      child <-- error.map {
        case Some(msg) =>
          div(
            cls    := "mp-field-error",
            idAttr := descId,
            role   := "alert",
            span(marginTop := "1px", flexShrink := 0.0, Icons(Icon.AlertTriangle, 13)),
            span(msg)
          )
        case None => emptyNode
      }
    )
end Checkbox

/** Multi-select checkbox group with label, required marker, tooltip, horizontal/vertical layout, and inline validation. */
object CheckboxGroup:

  final case class Item[A](
      value: A,
      label: Node,
      description: Option[Node] = None,
      disabled: Boolean = false
  )

  def of[A](
      ref: VarRef[Set[A]],
      items: Seq[Item[A]],
      label: Option[Node] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Signal[Option[String]] = Val(None),
      horizontal: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      locale: Signal[Locale] = Val(Locale("en"))
  )(using CanEqual[A, A]): Node =
    renderInternal(
      selectedSig = ref.signal,
      onToggle = (a, on) => ref.update(s => if on then s + a else s - a),
      items = items,
      label = label,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = error,
      horizontal = horizontal,
      readOnly = readOnly,
      disabled = disabled,
      locale = locale
    )

  def bound[A](
      model: FieldModel[Set[A]],
      items: Seq[Item[A]],
      label: Option[Node] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      horizontal: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      locale: Signal[Locale] = Val(Locale("en"))
  )(using CanEqual[A, A]): Node =
    renderInternal(
      selectedSig = model.value.signal,
      onToggle = (a, on) => model.value.get.flatMap(s => model.set(if on then s + a else s - a)) *> model.touch,
      items = items,
      label = label,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = model.error,
      horizontal = horizontal,
      readOnly = readOnly,
      disabled = disabled,
      locale = locale
    )

  private def renderInternal[A](
      selectedSig: Signal[Set[A]],
      onToggle: (A, Boolean) => UIO[Unit],
      items: Seq[Item[A]],
      label: Option[Node],
      required: Boolean,
      tooltip: Option[Signal[String]],
      helperText: Option[Node],
      error: Signal[Option[String]],
      horizontal: Boolean,
      readOnly: Signal[Boolean],
      disabled: Signal[Boolean],
      locale: Signal[Locale]
  )(using CanEqual[A, A]): Node =
    val groupId = FieldChrome.freshId("mp-chkg")
    val descId  = s"$groupId-desc"

    div(
      cls  := "mp-field",
      role := "group",
      label.map { lbl =>
        div(
          cls := "mp-field-head",
          div(
            cls := "mp-field-label",
            span(lbl),
            if required then span(cls := "mp-field-required", aria.hidden := true, "*") else emptyNode,
            tooltip.map(tip => Tooltip.help(tip, Tooltip.Placement.Top, locale)).getOrElse(emptyNode)
          )
        )
      }.getOrElse(emptyNode),
      div(
        cls := (if horizontal then "mp-check-group mp-check-group-row" else "mp-check-group"),
        items.map { item =>
          val itemDis = disabled.map(_ || item.disabled)
          val lblCls  = itemDis.combineWithFn(readOnly) { (dis, ro) =>
            if dis then "mp-check-label mp-check-label-disabled"
            else if ro then "mp-check-label mp-check-label-readonly"
            else "mp-check-label"
          }
          L.label(
            cls <-- lblCls,
            input(
              typ := "checkbox",
              cls := "mp-check-input",
              L.checked <-- selectedSig.map(_.contains(item.value)),
              L.disabled <-- itemDis,
              L.onChange.mapToChecked.runWith { on =>
                readOnly.current.flatMap(ro => if ro then ZIO.unit else onToggle(item.value, on))
              }
            ),
            div(
              stackXs,
              span(item.label),
              item.description.map(d => span(smallText, d)).getOrElse(emptyNode)
            )
          )
        }
      ),
      child <-- error.map {
        case Some(msg) =>
          div(
            cls    := "mp-field-error",
            idAttr := descId,
            role   := "alert",
            span(marginTop := "1px", flexShrink := 0.0, Icons(Icon.AlertTriangle, 13)),
            span(msg)
          )
        case None =>
          helperText.map(h => div(cls := "mp-field-helper", idAttr := descId, h)).getOrElse(emptyNode)
      }
    )
end CheckboxGroup
