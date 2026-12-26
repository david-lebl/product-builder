package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon

/** What a list shows when it has no content: why, and what to do about it.
  *
  * {{{
  * EmptyState(Icon.Search, t("no-results")).text(t("try-another-word")).action(Button(t("show-all")).onClick(reset).ui).ui
  * }}}
  */
final case class EmptyState private (icon: Icon, title: Prop[String], description: Option[Prop[String]], button: UI):
  def text(value: Prop[String]): EmptyState = copy(description = Some(value))
  def action(value: UI): EmptyState         = copy(button = value)

  def ui: UI =
    div.cssClass("mp-empty")(
      div.cssClass("mp-empty-icon")(Icons(icon, 24)),
      h3.cssClass("mp-empty-title")(title.asText),
      description.fold(UI.empty)(text => p.cssClass("mp-empty-text")(text.asText)),
      button
    )

object EmptyState:
  def apply(icon: Icon, title: Prop[String]): EmptyState = new EmptyState(icon, title, None, UI.empty)
