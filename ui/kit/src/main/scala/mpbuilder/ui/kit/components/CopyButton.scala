package mpbuilder.ui.kit.components

import scala.scalajs.js.timers

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.Clipboard
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*

/** Copies a text to the clipboard, and for a moment shows and says whether it worked.
  *
  * {{{
  * CopyButton(order.number)(_.label <-- t("copy-order-number"))   // icon only; the label is its tooltip
  * CopyButton(link.signal)(_.label <-- t("copy-link"), _.showLabel)
  * }}}
  *
  * The label is "Copy" unless given. Give one where a page has several of them, so that they can be told apart.
  */
object CopyButton:

  private enum Phase derives CanEqual:
    case Idle, Copied, Failed

  final case class Options private[CopyButton] (
      private[CopyButton] val name: Option[Signal[String]] = None,
      private[CopyButton] val hasText: Boolean = false,
      private[CopyButton] val look: ButtonSize = ButtonSize.Sm,
      private[CopyButton] val isDisabled: Signal[Boolean] = Val(false),
      private[CopyButton] val delay: Duration = 2.seconds
  ):
    /** What it copies, e.g. "Copy the link". */
    def label: LiveSetting[String, Options] = LiveSetting(v => copy(name = Some(v)))

    /** Shows the label next to the icon. */
    def showLabel: Options = copy(hasText = true)

    def size: Setting[ButtonSize, Options]      = Setting(v => copy(look = v))
    def disabled: LiveSetting[Boolean, Options] = LiveSetting(v => copy(isDisabled = v))

    /** How long the outcome shows. */
    def resetAfter: Setting[Duration, Options] = Setting(v => copy(delay = v))
  end Options

  /** `text` is what is copied, as it is at the time of the click. */
  def apply(text: Live[String])(mods: KitMod[Options]*)(using i18n: AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val phase      = VarRef(Phase.Idle)
    var isMounted  = false
    var reset      = Option.empty[timers.SetTimeoutHandle]

    def show(outcome: Phase): Unit =
      reset.foreach(timers.clearTimeout)
      reset = None
      phase.unsafeSet(outcome)
      if outcome != Phase.Idle then
        reset = Some(timers.setTimeout(o.delay.toMillis.toDouble)(phase.unsafeSet(Phase.Idle)))

    val copy = ZIO
      .suspendSucceed(Clipboard.write(text.signal.peek()))
      .fold(_ => Phase.Failed, _ => Phase.Copied)
      .flatMap(outcome => ZIO.succeed(if isMounted then show(outcome)))

    val labels  = i18n.locale.map(KitLabels.of)
    val name    = o.name.getOrElse(labels.map(_.copy))
    val outcome = phase.combineLatest(labels).map {
      case (Phase.Idle, _)   => ""
      case (Phase.Copied, l) => l.copied
      case (Phase.Failed, l) => l.copyFailed
    }
    val caption = outcome.combineLatest(name).map((said, idle) => if said.isEmpty then idle else said)
    val icon    = phase.map {
      case Phase.Idle   => Icon.Copy
      case Phase.Copied => Icon.Check
      case Phase.Failed => Icon.AlertTriangle
    }

    span(
      cls := "mp-copy",
      cls("mp-copy-done") <-- phase.map(_ == Phase.Copied),
      cls("mp-copy-failed") <-- phase.map(_ == Phase.Failed),
      onMountUnmountCallback(_ => isMounted = true, _ => { isMounted = false; show(Phase.Idle) }),
      if o.hasText then
        Button(caption)(_.icon <-- icon, _.size := o.look, _.disabled <-- o.isDisabled, onClick.run(copy), extra)
      else
        // Its name stays, so that the focused button is not read again on top of the outcome.
        IconButton(icon, name)(
          _.size := o.look,
          _.disabled <-- o.isDisabled,
          dataAttr("tooltip") <-- caption,
          onClick.run(copy),
          extra
        )
      ,
      // Next to the button: screen readers do not follow changes inside one.
      span(cls := "mp-visually-hidden", role := "status", child.text <-- outcome)
    )
  end apply
end CopyButton
