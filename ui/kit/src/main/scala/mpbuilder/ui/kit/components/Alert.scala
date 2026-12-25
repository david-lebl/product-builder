package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Message inside the page.
  *
  * {{{
  * Alert.danger(i18n.t("cfg-errors-title")).lines(errors).ui
  * Alert.info(i18n.t("order-guest-hint")).text(i18n.t("order-guest-text")).action(Button(i18n.t("link"), link)).ui
  * }}}
  *
  * A danger alert interrupts a screen reader when it appears, any other waits for a pause.
  */
final case class Alert private (
    private val tone: Tone,
    private val title: Signal[String],
    private val glyph: Icon,
    private val content: Seq[Mod[HtmlElement]] = Nil,
    private val button: Option[Button] = None,
    private val dismiss: Option[() => UIO[Unit]] = None
):

  def icon(icon: Icon): Alert = copy(glyph = icon)

  def text(text: Text): Alert = body(p(child.text <-- Live.signal(text)))

  /** A bullet point per line; nothing for none. */
  def lines(lines: Live[Seq[String]]): Alert =
    val all = Live.signal(lines)
    body(ul(cls := "mp-alert-lines", hidden <-- all.map(_.isEmpty), children <-- all.map(_.map(li(_)))))

  def body(content: Mod[HtmlElement]*): Alert = copy(content = this.content ++ content)

  /** A button after the message, small. */
  def action(button: Button): Alert = copy(button = Some(button.small))

  /** Adds a close button; hiding the alert is up to `program`. */
  def onDismiss(program: => UIO[Unit]): Alert = copy(dismiss = Some(() => program))

  def ui(using i18n: AppI18n[?]): HtmlElement =
    div(
      cls  := s"mp-alert mp-alert-${tone.cssSuffix}",
      role := (if tone == Tone.Danger then "alert" else "status"),
      Icons(glyph, 17),
      div(cls := "mp-alert-content", div(cls := "mp-alert-title", child.text <-- title), content),
      button.map(_.ui),
      dismiss.map(program => Button.icon(Icon.Close, i18n.locale.map(KitLabels.of(_).close), program()).small.ui)
    )

object Alert:
  def apply(tone: Tone, title: Text): Alert = new Alert(tone, Live.signal(title), tone.icon)
  def info(title: Text): Alert              = apply(Tone.Info, title)
  def success(title: Text): Alert           = apply(Tone.Success, title)
  def warning(title: Text): Alert           = apply(Tone.Warning, title)
  def danger(title: Text): Alert            = apply(Tone.Danger, title)
