package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon

/** A framed part of a page, usually with a title.
  *
  * {{{
  * Card(t("orders"))(list).tags(Badge(orders.size.toString)).actions(Button(t("new")).small.onClick(create).ui).ui
  * Card.plain(anything).ui
  * }}}
  *
  * Do not put cards into cards: use a title, a [[KeyValues]] list or a line instead. A card that is a button is a
  * [[CardButton]], a number with a label a [[StatCard]].
  */
final case class Card private (
    title: Option[Prop[String]],
    content: Seq[UI],
    subtitleText: Option[Prop[String]],
    titleIcon: Option[Icon],
    titleTags: Seq[UI],
    buttons: Seq[UI],
    isSmall: Boolean,
    isActive: Boolean,
    isCentered: Boolean,
    layoutClass: String
):
  /** A line below the title. */
  def subtitle(text: Prop[String]): Card = copy(subtitleText = Some(text))

  def icon(value: Icon): Card = copy(titleIcon = Some(value))

  /** Badges next to the title. */
  def tags(badges: UI*): Card = copy(titleTags = badges)

  /** Buttons at the right end of the title row. */
  def actions(buttons: UI*): Card = copy(buttons = buttons)

  /** Less padding and a smaller title, for many cards on one page. */
  def small: Card = copy(isSmall = true)

  /** Highlighted, e.g. while its content is being edited. */
  def active(value: Boolean): Card = copy(isActive = value)

  /** For a short message in the middle of an otherwise empty page. */
  def centered: Card = copy(isCentered = true)

  /** A CSS class for the card's place in its parent only. */
  def layout(cssClass: String): Card = copy(layoutClass = cssClass)

  def ui: UI =
    val classes = List(
      "mp-card",
      if isSmall then "mp-card-sm" else "",
      if isActive then "mp-card-active" else "",
      if isCentered then "mp-card-centered" else "",
      layoutClass
    ).filter(_.nonEmpty).mkString(" ")
    div.cssClass(classes)(title.fold(UI.empty)(head), UI.fragment(content*))

  private def head(text: Prop[String]): UI =
    val named: UI =
      if isSmall then h3.cssClass("mp-card-title")(text.asText) else h2.cssClass("mp-card-title")(text.asText)
    div.cssClass("mp-card-head")(
      div.cssClass("mp-card-titles")(
        div.cssClass("mp-card-title-row")(
          titleIcon.fold(UI.empty)(i => span.cssClass("mp-card-icon")(Icons(i, if isSmall then 15 else 17))),
          named,
          UI.fragment(titleTags*)
        ),
        subtitleText.fold(UI.empty)(text => p.cssClass("mp-card-subtitle")(text.asText))
      ),
      if buttons.isEmpty then UI.empty else div.cssClass("mp-card-actions")(UI.fragment(buttons*))
    )
end Card

object Card:
  def apply(title: Prop[String])(content: UI*): Card = make(Some(title), content)

  /** Without a title. */
  def plain(content: UI*): Card = make(None, content)

  private def make(title: Option[Prop[String]], content: Seq[UI]): Card =
    new Card(
      title,
      content,
      subtitleText = None,
      titleIcon = None,
      titleTags = Nil,
      buttons = Nil,
      isSmall = false,
      isActive = false,
      isCentered = false,
      layoutClass = ""
    )
