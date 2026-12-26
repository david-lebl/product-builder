package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Typed button component over `KitTheme`'s `.mp-btn*` classes with variants, sizes, leading/trailing icons,
  * count badge, tooltip, and reactive loading spinner state.
  */
object Button:

  enum Variant derives CanEqual:
    case Primary, Secondary, Ghost, Danger, Success

    def cssClass: String = this match
      case Primary   => "mp-btn-primary"
      case Secondary => "mp-btn-secondary"
      case Ghost     => "mp-btn-ghost"
      case Danger    => "mp-btn-danger"
      case Success   => "mp-btn-success"

  enum Size derives CanEqual:
    case Sm, Md, Lg

    def cssClass: String = this match
      case Sm => "mp-btn-sm"
      case Md => ""
      case Lg => "mp-btn-lg"

  def render(
      label: Node,
      onClick: => UIO[Unit],
      variant: Variant = Variant.Secondary,
      size: Size = Size.Md,
      icon: Option[Icon] = None,
      iconEnd: Option[Icon] = None,
      loading: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      fullWidth: Boolean = false,
      count: Int = 0,
      tooltip: Option[String] = None,
      buttonType: String = "button",
      extraClass: String = ""
  ): Node =
    val iconSz = size match
      case Size.Sm => 14
      case Size.Md => 16
      case Size.Lg => 17

    val classes = List("mp-btn", variant.cssClass, size.cssClass) ++
      Option.when(fullWidth)("mp-btn-full") ++
      Option.when(extraClass.nonEmpty)(extraClass)

    val effDisabled = disabled.combineWithFn(loading)(_ || _).distinct

    val btn = button(
      typ := buttonType,
      cls := classes.filter(_.nonEmpty).mkString(" "),
      L.disabled <-- effDisabled,
      attr("aria-busy") <-- loading.map(_.toString),
      L.onClick.run(effDisabled.current.flatMap(dis => if dis then ZIO.unit else onClick)),
      child <-- loading.map { isLoading =>
        if isLoading then span(cls := "mp-btn-spinner", aria.hidden := true)
        else icon.map(ic => Icons(ic, iconSz)).getOrElse(emptyNode)
      },
      span(label),
      if count > 0 then Controls.countPill(count) else emptyNode,
      iconEnd.map(ic => Icons(ic, iconSz)).getOrElse(emptyNode)
    )

    tooltip match
      case Some(tip) => Tooltip.wrap(tip, Tooltip.Placement.Top)(btn)
      case None      => btn

/** Joined horizontal group of buttons (`.mp-btn-group`). */
object ButtonGroup:
  def render(buttons: Node*): Node =
    div(cls := "mp-btn-group", role := "group", buttons)
