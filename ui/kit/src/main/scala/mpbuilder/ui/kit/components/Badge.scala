package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon

/** A small label that states a fact, e.g. a status or a count. It cannot be clicked: for that there is [[Chip]].
  *
  * {{{
  * Badge(t("paid"), Tone.Success)
  * Badge(t("live-price"), icon = Some(Icon.Zap))
  * }}}
  */
object Badge:
  def apply(text: Prop[String], tone: Tone = Tone.Neutral, icon: Option[Icon] = None): UI =
    span.cssClass(s"mp-badge mp-badge-${tone.css}")(icon.fold(UI.empty)(Icons(_, 13)), text.asText)
