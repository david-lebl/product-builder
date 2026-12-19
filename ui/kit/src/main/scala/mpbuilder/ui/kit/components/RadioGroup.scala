package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.kit.validation.FieldModel
import zio.*

/** Accessible single-select radio group with label, required marker, tooltip, horizontal/vertical layout, and inline error. */
object RadioGroup:

  final case class Item[A](
      value: A,
      label: Node,
      description: Option[Node] = None,
      disabled: Boolean = false
  )

  def of[A](
      ref: VarRef[A],
      items: Seq[Item[A]],
      label: Option[Node] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Signal[Option[String]] = Val(None),
      horizontal: Boolean = false,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      onSelect: Option[A => UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en"))
  )(using CanEqual[A, A]): Node =
    renderInternal(
      currentSig = ref.signal,
      onPick = a => onSelect.map(_(a)).getOrElse(ref.set(a)),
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
      model: FieldModel[A],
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
      currentSig = model.value.signal,
      onPick = a => model.set(a) *> model.touch,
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

  def controlled[A](
      current: A,
      items: Seq[Item[A]],
      onSelect: A => UIO[Unit],
      label: Option[Node] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Option[String] = None,
      horizontal: Boolean = false,
      readOnly: Boolean = false,
      disabled: Boolean = false,
      locale: Locale = Locale("en")
  )(using CanEqual[A, A]): Node =
    renderInternal(
      currentSig = Val(current),
      onPick = onSelect,
      items = items,
      label = label,
      required = required,
      tooltip = tooltip,
      helperText = helperText,
      error = Val(error),
      horizontal = horizontal,
      readOnly = Val(readOnly),
      disabled = Val(disabled),
      locale = Val(locale)
    )

  private def renderInternal[A](
      currentSig: Signal[A],
      onPick: A => UIO[Unit],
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
    val groupName = FieldChrome.freshId("mp-rad")
    val descId    = s"$groupName-desc"

    div(
      cls  := "mp-field",
      role := "radiogroup",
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
              typ    := "radio",
              cls    := "mp-radio-input",
              nameAttr := groupName,
              L.checked <-- currentSig.map(_ == item.value),
              L.disabled <-- itemDis,
              L.onChange.run(readOnly.current.flatMap(ro => if ro then ZIO.unit else onPick(item.value)))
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
end RadioGroup

/** Rich card-based single-select radio group (promoted from Checkout delivery/payment & Configurator presets). */
object OptionCardGroup:

  final case class CardOption[A](
      value: A,
      title: Node,
      description: Option[Node] = None,
      trailing: Option[Node] = None,
      disabled: Boolean = false,
      unavailableReason: Option[Node] = None,
      extraClass: String = ""
  )

  def of[A](
      ref: VarRef[A],
      options: Seq[CardOption[A]],
      label: Option[Node] = None,
      onSelect: Option[A => UIO[Unit]] = None
  )(using CanEqual[A, A]): Node =
    div(
      cls  := "mp-field",
      role := "radiogroup",
      label.map(lbl => div(cls := "mp-field-label", lbl)).getOrElse(emptyNode),
      div(
        cls := "mp-option-grid",
        options.map { opt =>
          val isSelSig = ref.signal.map(_ == opt.value)
          button(
            typ  := "button",
            role := "radio",
            cls <-- isSelSig.map { sel =>
              val base = if sel then "mp-option-card-active" else "mp-option-card"
              if opt.extraClass.isEmpty then base else s"$base ${opt.extraClass}"
            },
            attr("aria-checked") <-- isSelSig.map(_.toString),
            L.disabled := opt.disabled,
            onClick.run(onSelect.map(_(opt.value)).getOrElse(ref.set(opt.value))),
            div(
              rowBetween,
              span(fontWeight := "700", fontSize := "14px", color := ink, opt.title),
              opt.trailing.getOrElse(emptyNode)
            ),
            opt.description.map(d => div(smallText, d)).getOrElse(emptyNode),
            opt.unavailableReason.map(r => div(fontSize := "12px", color := roseInk, r)).getOrElse(emptyNode)
          )
        }
      )
    )

  def controlled[A](
      current: Option[A],
      options: Seq[CardOption[A]],
      onSelect: A => UIO[Unit],
      label: Option[Node] = None
  )(using CanEqual[A, A]): Node =
    div(
      cls  := "mp-field",
      role := "radiogroup",
      label.map(lbl => div(cls := "mp-field-label", lbl)).getOrElse(emptyNode),
      div(
        cls := "mp-option-grid",
        options.map { opt =>
          val isSel = current.contains(opt.value)
          val base  = if isSel then "mp-option-card-active" else "mp-option-card"
          val clsV  = if opt.extraClass.isEmpty then base else s"$base ${opt.extraClass}"
          button(
            typ                  := "button",
            role                 := "radio",
            cls                  := clsV,
            attr("aria-checked") := isSel.toString,
            L.disabled           := opt.disabled,
            onClick.run(onSelect(opt.value)),
            div(
              rowBetween,
              span(fontWeight := "700", fontSize := "14px", color := ink, opt.title),
              opt.trailing.getOrElse(emptyNode)
            ),
            opt.description.map(d => div(smallText, d)).getOrElse(emptyNode),
            opt.unavailableReason.map(r => div(fontSize := "12px", color := roseInk, r)).getOrElse(emptyNode)
          )
        }
      )
    )
end OptionCardGroup
