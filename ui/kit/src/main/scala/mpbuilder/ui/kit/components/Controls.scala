package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.theme.{ThemeController, ThemeMode}

/** Small, reusable interactive controls shared by Storefront, Backoffice and the Calculator:
  * segmented multi-buttons, language / theme switches, icon buttons with count badges, avatars,
  * toasts and empty states. All styling lives in `KitTheme` (`mp-seg*`, `mp-icon-btn*`, `mp-avatar*`, ...).
  */
object Controls:

  // ── Segmented Control ──────────────────────────────────────────────────────

  /** Single-select segmented control ("multi-button"): one pill per option, the active one raised. */
  def segmented[A](
      options: Seq[(A, Node)],
      current: A,
      onSelect: A => UIO[Unit],
      fullWidth: Boolean = false,
      ariaLabel: String = ""
  )(using CanEqual[A, A]): Node =
    div(
      cls        := (if fullWidth then "mp-seg mp-seg-full" else "mp-seg"),
      role       := "group",
      aria.label := ariaLabel,
      options.map { case (value, content) =>
        val active = value == current
        button(
          cls          := (if active then "mp-seg-btn mp-seg-btn-active" else "mp-seg-btn"),
          aria.pressed := active.toString,
          onClick.run(onSelect(value)),
          content
        )
      }
    )

  /** Language switch bound to the i18n language signal; `options` pairs each language with its short label. */
  def languageSwitch[L](i18n: AppI18n[L], options: Seq[(L, String)], onSelect: L => UIO[Unit])(using
      CanEqual[L, L]
  ): Node =
    div(
      display.contents,
      child <-- i18n.language
        .combineLatest(i18n.locale)
        .map({ case (lang, locale) =>
          segmented[L](
            options.map((l, label) => l -> span(label)),
            lang,
            onSelect,
            ariaLabel = KitLabels.of(locale).language
          )
        })
    )

  // ── Theme Toggle ───────────────────────────────────────────────────────────

  private def themeIcon(mode: ThemeMode): Icon = mode match
    case ThemeMode.System => Icon.Monitor
    case ThemeMode.Light  => Icon.Sun
    case ThemeMode.Dark   => Icon.Moon

  private def nextMode(mode: ThemeMode): ThemeMode = mode match
    case ThemeMode.System => ThemeMode.Light
    case ThemeMode.Light  => ThemeMode.Dark
    case ThemeMode.Dark   => ThemeMode.System

  /** Icon button cycling System → Light → Dark; the glyph shows the active preference. */
  def themeToggle(theme: ThemeController, i18n: AppI18n[?], outlined: Boolean = false): Node =
    div(
      display.contents,
      child <-- theme.mode
        .combineLatest(i18n.locale)
        .map({ case (mode, locale) =>
          val label = KitLabels.of(locale).themeLabel(mode)
          button(
            cls                 := (if outlined then "mp-icon-btn mp-icon-btn-outline" else "mp-icon-btn"),
            aria.label          := label,
            dataAttr("tooltip") := label,
            onClick.run(theme.set(nextMode(mode))),
            Icons(themeIcon(mode), 18)
          )
        })
    )

  /** Full-width three-way theme selector (used inside mobile menus). */
  def themeSegmented(theme: ThemeController, i18n: AppI18n[?]): Node =
    div(
      display.contents,
      child <-- theme.mode
        .combineLatest(i18n.locale)
        .map({ case (mode, locale) =>
          val labels = KitLabels.of(locale)
          segmented[ThemeMode](
            Seq(
              ThemeMode.System -> div(display.contents, Icons(Icon.Monitor, 14), span(labels.themeSystem)),
              ThemeMode.Light  -> div(display.contents, Icons(Icon.Sun, 14), span(labels.themeLight)),
              ThemeMode.Dark   -> div(display.contents, Icons(Icon.Moon, 14), span(labels.themeDark))
            ),
            mode,
            m => theme.set(m),
            fullWidth = true,
            ariaLabel = labels.theme
          )
        })
    )

  // ── Icon Buttons, Avatars & Count Badges ───────────────────────────────────

  /** Square icon-only button with an accessible label and an optional red count bubble. */
  def iconButton(
      icon: Icon,
      ariaLabel: String,
      onClick: => UIO[Unit],
      count: Int = 0,
      outlined: Boolean = false,
      small: Boolean = false
  ): Node =
    val classes =
      List("mp-icon-btn") ++ Option.when(outlined)("mp-icon-btn-outline") ++ Option.when(small)("mp-icon-btn-sm")
    button(
      cls        := classes.mkString(" "),
      aria.label := ariaLabel,
      L.onClick.run(onClick),
      Icons(icon, if small then 15 else 18),
      if count > 0 then span(cls := "mp-count-badge", if count > 99 then "99+" else count.toString) else emptyNode
    )

  /** Up-to-two-letter initials from a display name ("Jana Nováková" → "JN"). */
  def initials(name: String): String =
    val parts = name.trim.split("\\s+").toList.filter(_.nonEmpty)
    parts match
      case Nil           => "?"
      case single :: Nil => single.take(2).toUpperCase
      case first :: rest => s"${first.head}${rest.last.head}".toUpperCase

  def avatar(name: String, size: String = "md"): Node =
    val sizeCls = size match
      case "sm" => " mp-avatar-sm"
      case "lg" => " mp-avatar-lg"
      case _    => ""
    span(cls := s"mp-avatar$sizeCls", aria.hidden := true, initials(name))

  /** Count pill rendered inside a primary button (e.g. "Cart 3"). */
  def countPill(count: Int): Node =
    if count > 0 then span(cls := "mp-count-pill", count.toString) else emptyNode

  // ── Toast & Empty State ────────────────────────────────────────────────────

  /** Bottom-right toast with a tone glyph, optional action button, and dismiss button. */
  def toast(
      message: String,
      onDismiss: => UIO[Unit],
      dismissLabel: String = "Dismiss",
      tone: ToastTone = ToastTone.Success,
      actionLabel: Option[String] = None,
      onAction: Option[UIO[Unit]] = None
  ): Node =
    val (glyph, glyphColor) = tone match
      case ToastTone.Success => (Icon.CheckCircle, "#34D399")
      case ToastTone.Info    => (Icon.Info, "#60A5FA")
      case ToastTone.Warning => (Icon.AlertTriangle, "#FBBF24")
      case ToastTone.Error   => (Icon.XCircle, "#F87171")
    div(
      cls       := "mp-toast",
      role      := (if tone == ToastTone.Error then "alert" else "status"),
      aria.live := (if tone == ToastTone.Error then "assertive" else "polite"),
      flexDirection.row,
      alignItems := "center",
      gap        := "10px",
      span(color    := glyphColor, flexDirection.row, alignItems := "center", Icons(glyph, 18)),
      span(flexGrow := 1.0, minWidth                             := "0", message),
      (actionLabel, onAction) match
        case (Some(lbl), Some(eff)) =>
          button(
            typ := "button",
            cls := "mp-toast-action",
            onClick.run(eff *> onDismiss),
            lbl
          )
        case _ => emptyNode,
      button(
        typ        := "button",
        cls        := "mp-icon-btn mp-icon-btn-sm mp-toast-close",
        aria.label := dismissLabel,
        onClick.run(onDismiss),
        Icons(Icon.Close, 15)
      )
    )

  /** Stacked bottom-right toast container driven by [[ToastState.items]]. */
  def toastStack(state: ToastState, dismissLabel: String = "Dismiss"): Node =
    state.renderStack { items =>
      if items.isEmpty then emptyNode
      else
        div(
          cls := "mp-toast-stack",
          items.map { item =>
            toast(
              message = item.message,
              onDismiss = state.dismissById(item.id),
              dismissLabel = dismissLabel,
              tone = item.tone,
              actionLabel = item.actionLabel,
              onAction = item.onAction
            )
          }
        )
    }

  /** Centered dashed empty state with a soft brand glyph. */
  def emptyState(icon: Icon, title: Node, description: Node, action: Node = emptyNode): Node =
    div(
      cls := "mp-empty",
      div(cls   := "mp-empty-icon", Icons(icon, 24)),
      h3(margin := "4px 0 0 0", fontSize := "17px", fontWeight := "700", title),
      p(
        margin     := "0",
        fontSize   := "14px",
        maxWidth   := "420px",
        lineHeight := "1.55",
        color      := mpbuilder.ui.kit.theme.KitTheme.Palette.inkMuted,
        description
      ),
      action
    )
