package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** A coloured message in the page that stays, for what the user should know before going on.
  *
  * {{{
  * Alert(t("payment-failed")).danger.live.line(reason).content(Button(t("retry")).small.onClick(pay).ui).ui
  * }}}
  *
  * For the result of an action use [[Toasts]], for one field its own message.
  */
final case class Alert private (
    title: Prop[String],
    alertTone: Tone,
    lineTexts: Seq[Prop[String]],
    parts: Seq[UI],
    ownIcon: Option[Icon],
    isSmall: Boolean,
    isLive: Boolean,
    closeButton: Option[UI]
) extends ToneBuilder[Alert]:

  def tone(value: Tone): Alert = copy(alertTone = value)

  /** Text below the title. Several lines are shown as a list. */
  def lines(texts: Seq[Prop[String]]): Alert = copy(lineTexts = texts)
  def line(text: Prop[String]): Alert        = lines(Seq(text))

  /** Anything below the text, e.g. a button. */
  def content(ui: UI*): Alert = copy(parts = ui)

  /** For alerts that appear after an action: screen readers read them at once. */
  def live: Alert = copy(isLive = true)

  /** Adds a close button. */
  def dismissible(onClose: => Unit < Async)(using i18n: AppI18n[?]): Alert =
    copy(closeButton =
      Some(
        IconButton(Icon.Close, i18n.locale.map(KitLabels.of(_).close)).small
          .layout("mp-alert-close")
          .onClick(onClose)
          .ui
      )
    )

  /** An icon in place of the one of the tone. */
  def icon(value: Icon): Alert = copy(ownIcon = Some(value))

  /** For notes inside a card or a table row. */
  def small: Alert = copy(isSmall = true)

  def ui: UI =
    val classes = s"mp-alert mp-alert-${alertTone.css}" + (if isSmall then " mp-alert-sm" else "")
    val box     = div.cssClass(classes)
    (if isLive then box.role("alert") else box) (
      span.cssClass("mp-alert-icon")(Icons(ownIcon.getOrElse(alertTone.icon), if isSmall then 15 else 18)),
      div.cssClass("mp-alert-body")(
        div(title.asSignal).cssClass("mp-alert-title"),
        lineTexts match
          case Seq()    => UI.empty
          case Seq(one) => div(text(one)).cssClass("mp-alert-text")
          case many     => ul.cssClass("mp-alert-list")(many.map(line => li(text(line)))*)
        ,
        if parts.isEmpty then UI.empty else div.cssClass("mp-alert-content")(UI.fragment(parts*))
      ),
      closeButton.getOrElse(UI.empty)
    )

  private def text(line: Prop[String]): Signal[String] = line.asSignal
end Alert

object Alert:
  def apply(title: Prop[String]): Alert =
    new Alert(
      title,
      Tone.Brand,
      lineTexts = Nil,
      parts = Nil,
      ownIcon = None,
      isSmall = false,
      isLive = false,
      closeButton = None
    )
