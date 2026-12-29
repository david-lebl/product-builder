package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*

/** What stands in place of content that could not be loaded: what went wrong, and a way to try again. The sibling of
  * [[EmptyState]]. Screen readers read it as soon as it shows.
  *
  * {{{
  * ErrorState(t("orders-failed"))(_.text <-- t("check-connection"), _.onRetry(reload), _.busy <-- isLoading)
  * }}}
  *
  * For a problem next to content that is there, use `Alert`.
  */
object ErrorState:

  final case class Options private[ErrorState] (
      private[ErrorState] val glyph: Icon = Icon.AlertTriangle,
      private[ErrorState] val note: Option[Signal[String]] = None,
      private[ErrorState] val technical: Option[Signal[String]] = None,
      private[ErrorState] val retry: Option[() => UIO[Any]] = None,
      private[ErrorState] val retryName: Option[Signal[String]] = None,
      private[ErrorState] val isBusy: Signal[Boolean] = Val(false),
      private[ErrorState] val isCompact: Boolean = false
  ):
    def icon: Setting[Icon, Options] = Setting(v => copy(glyph = v))

    /** What happened and what to do, in the words of the user. */
    def text: LiveSetting[String, Options] = LiveSetting(v => copy(note = Some(v)))

    /** What support needs to know, e.g. the message of the server. Nothing shows while it is empty. */
    def detail: LiveSetting[String, Options] = LiveSetting(v => copy(technical = Some(v)))

    /** Adds a button that loads again. */
    def onRetry(action: => UIO[Any]): Options = copy(retry = Some(() => action))

    /** In place of "Try again". */
    def retryLabel: LiveSetting[String, Options] = LiveSetting(v => copy(retryName = Some(v)))

    /** While it is loading again: the button shows a spinner and ignores clicks. */
    def busy: LiveSetting[Boolean, Options] = LiveSetting(v => copy(isBusy = v))

    /** Less space, without the frame: inside a card or a side pane. */
    def compact: Options = copy(isCompact = true)
  end Options

  def apply(title: Live[String])(mods: KitMod[Options]*)(using i18n: AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val detail     = o.technical.fold(UI.empty) { text =>
      child.maybe <-- text.map(shown => Option.when(shown.nonEmpty)(code(cls := "mp-error-detail", shown)))
    }
    val button = o.retry.fold(UI.empty) { action =>
      Button(o.retryName.getOrElse(i18n.locale.map(KitLabels.of(_).retry)))(
        _.size := (if o.isCompact then ButtonSize.Sm else ButtonSize.Md),
        _.icon := Icon.Refresh,
        _.busy <-- o.isBusy,
        onClick.run(action().unit)
      )
    }
    val options = Seq[Option[KitMod[EmptyState.Options]]](
      o.note.map(text => _.text <-- text),
      Option.when(o.isCompact)(_.compact)
    ).flatten
    EmptyState(o.glyph, title)(
      (options ++ Seq[KitMod[EmptyState.Options]](
        _.action(UI.fragment(detail, button)),
        cls  := "mp-error-state",
        role := "alert",
        extra
      ))*
    )
  end apply
end ErrorState
