package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.{Alert, Button, Tone, Toast}
import mpbuilder.ui.kit.reactive.*
import zio.*

object FeedbackSection extends CatalogSection:

  val id   = "feedback"
  val icon = Icon.Info

  def demos(using I18n): Seq[HtmlElement] = Seq(alerts, actions, toasts)

  private def alerts(using i18n: I18n): HtmlElement =
    Demo(
      "feedback-alerts",
      """Alert.info(i18n.t("title")).text(i18n.t("text")).ui
        |Alert.success(...)  Alert.warning(...)
        |Alert.danger(i18n.t("title")).lines(Seq("First problem", "Second problem")).ui   // role=alert""",
      None,
      Some("feedback-alerts-note")
    )(
      div(
        cls := "kc-stack",
        Alert.info(i18n.t("alert-info-title")).text(i18n.t("alert-info-text")).ui,
        Alert.success(i18n.t("alert-success-title")).text(i18n.t("alert-success-text")).ui,
        Alert.warning(i18n.t("alert-warning-title")).lines(Seq("A4 · 120 g", "A5 · 90 g")).ui,
        Alert.danger(i18n.t("alert-danger-title")).text(i18n.t("alert-danger-text")).ui
      )
    )

  private def actions(using i18n: I18n): HtmlElement =
    val shown = VarRef(true)
    val last  = VarRef("")
    Demo(
      "feedback-actions",
      """Alert.info(title).text(text).action(Button("Open", open)).ui
        |Alert.warning(title).onDismiss(shown.set(false)).ui   // adds a close button""",
      Some(shown.signal.combineWithFn(last.signal)((s, l) => s"visible=$s  last=\"$l\"")),
      None
    )(
      Alert
        .info(i18n.t("alert-action-title"))
        .text(i18n.t("alert-action-text"))
        .action(Button(i18n.t("alert-action-button"), last.set("opened")).ghost)
        .ui,
      child.maybe <-- shown.signal.map(
        Option.when(_)(
          Alert.warning(i18n.t("alert-dismiss-title")).text(i18n.t("alert-dismiss-text")).onDismiss(shown.set(false)).ui
        )
      ),
      Demo.row(Button(i18n.t("alert-restore"), shown.set(true)).ghost.small.ui)
    )

  private def toasts(using i18n: I18n): HtmlElement =
    val toasts = CatalogToasts.state
    val last   = VarRef("")
    Demo(
      "feedback-toasts",
      """val toasts = ToastState.init()            // once; ToastStack(toasts) goes at the end of the page
        |toasts.show(i18n.t("saved"))              // tone Success, 4 s
        |toasts.show(i18n.t("failed"), Tone.Danger, timeout = Duration.Infinity)
        |toasts.show(i18n.t("deleted"), Tone.Info, Some(Toast.Action(i18n.t("undo"), undo)))""",
      Some(last.signal.map(l => s"undo=\"$l\"")),
      Some("feedback-toasts-note")
    )(
      Demo.row(
        Tone.values.toSeq.map(tone =>
          Button(tone.toString, toasts.show(i18n.t(s"toast-${tone.toString.toLowerCase}"), tone)).icon(tone.icon).ui
        )
      ),
      Demo.row(
        Button(
          i18n.t("toast-with-action"),
          toasts.show(
            i18n.t("toast-deleted"),
            Tone.Info,
            Some(Toast.Action(i18n.t("toast-undo"), last.set("restored")))
          )
        ).ui,
        Button(
          i18n.t("toast-sticky"),
          toasts.show(i18n.t("toast-sticky-text"), Tone.Warning, timeout = Duration.Infinity)
        ).ui,
        Button(i18n.t("toast-dismiss-all"), toasts.dismissAll).ghost.ui
      )
    )
