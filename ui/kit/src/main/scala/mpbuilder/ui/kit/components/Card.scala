package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*

/** A bordered block of a page with an optional title row.
  *
  * {{{
  * Card(_.title(t("payment")), _.subtitle(t("payment-note")), _.actions(Button(t("edit"))(_.small)))(facts)
  * Card(_.section, _.icon := Icon.User, _.title(t("contact")), _.active <-- editing)(form)   // a card inside a card
  * }}}
  *
  * It is a `<section>` named by its title, so screen readers list it among the parts of the page.
  */
object Card:

  final case class Options private[Card] (
      private[Card] val heading: Option[Signal[String]] = None,
      private[Card] val note: Option[Signal[String]] = None,
      private[Card] val glyph: Option[Icon] = None,
      private[Card] val buttons: Option[UI] = None,
      private[Card] val foot: Option[UI] = None,
      private[Card] val isSection: Boolean = false,
      private[Card] val isTight: Boolean = false,
      private[Card] val highlighted: Option[Signal[Boolean]] = None
  ):
    def title(text: Live[String]): Options    = copy(heading = Some(text.signal))
    def subtitle(text: Live[String]): Options = copy(note = Some(text.signal))

    /** An icon tile before the title. */
    def icon: Setting[Icon, Options] = Setting(v => copy(glyph = Some(v)))

    /** Small buttons or badges at the end of the title row. */
    def actions(content: UI): Options = copy(buttons = Some(content))

    /** A row below the content, separated by a line. */
    def footer(content: UI): Options = copy(foot = Some(content))

    /** A smaller, flat card inside a card. */
    def section: Options = copy(isSection = true)

    /** Less space around and inside, for lists of cards. */
    def tight: Options = copy(isTight = true)

    /** Marks the card the user works in now, e.g. while its content is edited. */
    def active: LiveSetting[Boolean, Options] = LiveSetting(v => copy(highlighted = Some(v)))
  end Options

  def apply(mods: KitMod[Options]*)(content: UI*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    sectionTag(
      cls := (if o.isSection then "mp-card-section" else "mp-card"),
      cls := (if o.isTight then "mp-card-tight" else ""),
      o.highlighted.fold(UI.empty)(cls("mp-card-active") <-- _),
      o.heading.fold(UI.empty)(aria.label <-- _),
      if o.heading.isEmpty && o.note.isEmpty && o.buttons.isEmpty then UI.empty else head(o),
      content,
      o.foot.fold(UI.empty)(div(cls := "mp-card-foot", _)),
      extra
    )

  private def head(o: Options): UI =
    val title = o.heading.fold(UI.empty) { text =>
      val name: UI = UI.fragment(cls := "mp-card-title", child.text <-- text)
      if o.isSection then h3(name) else h2(name)
    }
    div(
      cls := "mp-card-head",
      o.glyph.fold(UI.empty)(i => span(cls := "mp-card-icon", Icons(i, 15))),
      div(
        cls := "mp-card-names",
        title,
        o.note.fold(UI.empty)(text => p(cls := "mp-card-note", child.text <-- text))
      ),
      o.buttons.fold(UI.empty)(div(cls := "mp-card-actions", _))
    )
end Card
