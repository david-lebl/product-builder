package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** A small round button for a suggestion ("Try SUMMER10") or an on/off filter ([[pressed]]). To choose between values,
  * use `ChoiceGroup(..).pills`.
  */
final case class Chip private (options: ButtonOptions, start: UI) extends ButtonBuilder[Chip]:

  protected def withOptions(change: ButtonOptions => ButtonOptions): Chip = copy(options = change(options))

  def icon(value: Icon): Chip = copy(start = Icons(value, 14))

  def ui: UI =
    ButtonChrome.region(options, busy = false, spoken = "") { s =>
      val classes = List(
        "mp-pick",
        if options.size == ButtonSize.Md then "" else "mp-pick-sm",
        if s.pressed.contains(true) then "mp-pick-on" else "",
        options.layoutClass
      ).filter(_.nonEmpty).mkString(" ")
      ButtonChrome
        .wire(button.notSubmit.disabled(s.disabled), options, s)
        .cssClass(classes)(
          start,
          span(s.label),
          if s.count > 0 then span(s.count.toString).cssClass("mp-count-pill") else UI.empty
        )
    }

object Chip:
  def apply(label: Prop[String]): Chip = new Chip(ButtonOptions(label), UI.empty)

/** A chosen value with a small button that removes it. */
object RemovableTag:
  def apply(label: String)(onRemove: => Any < Async)(using i18n: AppI18n[?]): UI =
    span.cssClass("mp-tag")(
      span(label),
      i18n.locale.render(l =>
        button.notSubmit
          .cssClass("mp-tag-remove")
          .aria("label", KitLabels.of(l).clearField(label))
          .onClick(Sync.defer(onRemove))(Icons(Icon.Close, 11))
      )
    )

/** A card that runs an action when clicked, e.g. "Sign in as Jana". To choose between cards, use `ChoiceGroup(..).cards`.
  */
object CardButton:
  def apply(content: UI*)(onClick: => Any < Async): UI =
    button.notSubmit.cssClass("mp-card-btn").onClick(Sync.defer(onClick))(UI.fragment(content*))
