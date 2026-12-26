package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*

/** A message inside the page.
  *
  * {{{
  * Alert(Tone.Warning, t("credit-title"))(_.text <-- t("credit-text"), _.action(Button(t("pay"))(_.small)))
  * Alert(Tone.Danger, t("order-refused"))(_.lines(reasons), _.announced)
  * }}}
  *
  * For the errors of a form use `ErrorSummary`, for the outcome of an action that is done a toast.
  */
object Alert:

  final case class Options private[Alert] (
      private[Alert] val glyph: Option[Icon] = None,
      private[Alert] val content: Seq[UI] = Nil,
      private[Alert] val buttons: Seq[UI] = Nil,
      private[Alert] val dismiss: Option[() => UIO[Unit]] = None,
      private[Alert] val isAnnounced: Boolean = false
  ):
    /** In place of the icon of the tone. */
    def icon: Setting[Icon, Options] = Setting(v => copy(glyph = Some(v)))

    /** An explanation under the title. */
    def text: LiveSetting[String, Options] = LiveSetting(v => body(p(child.text <-- v)))

    /** A list with a point per line; nothing when there are none. */
    def lines(values: Live[Seq[String]]): Options =
      val all = values.signal
      body(
        ul(cls := "mp-alert-lines", hidden <-- all.map(_.isEmpty), children <-- all.map(_.map(line => li(span(line)))))
      )

    /** Any content under the title. */
    def body(parts: UI*): Options = copy(content = content ++ parts)

    /** What the user can do about it: one or two small buttons. */
    def action(parts: UI*): Options = copy(buttons = buttons ++ parts)

    /** Adds a close button. Hiding the alert is up to `close`. */
    def onDismiss(close: => UIO[Unit]): Options = copy(dismiss = Some(() => close))

    /** For an alert that appears after an action of the user: screen readers read it at once. */
    def announced: Options = copy(isAnnounced = true)
  end Options

  def apply(tone: Tone, title: Live[String])(mods: KitMod[Options]*)(using i18n: AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    div(
      cls := s"mp-alert ${tone.cssClass}",
      if o.isAnnounced then role := "alert" else UI.empty,
      span(cls := "mp-alert-icon", Icons(o.glyph.getOrElse(tone.icon), 17)),
      div(
        cls := "mp-alert-main",
        div(cls := "mp-alert-content", p(cls := "mp-alert-title", child.text <-- title.signal), o.content),
        if o.buttons.isEmpty then UI.empty else div(cls := "mp-alert-actions", o.buttons)
      ),
      o.dismiss.fold(UI.empty)(close =>
        IconButton(Icon.Close, i18n.locale.map(KitLabels.of(_).close))(
          _.small,
          cls := "mp-alert-close",
          onClick.run(close())
        )
      ),
      extra
    )
end Alert
