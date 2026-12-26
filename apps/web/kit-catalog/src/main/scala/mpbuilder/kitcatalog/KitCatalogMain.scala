package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.{KitTheme, ThemeController, ThemeMode}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import org.scalajs.dom
import zio.*

object KitCatalogMain:

  private val LangStorageKey = "mpbuilder.lang"

  private val catalogCss: String =
    """
      |.kit-shell { min-height: 100vh; background-color: var(--mp-canvas); color: var(--mp-ink); }
      |.kit-topbar { position: sticky; top: 0; z-index: 40; flex-direction: row; align-items: center; justify-content: space-between; gap: 12px; padding: 12px 24px; background-color: var(--mp-glass); border-bottom: 1px solid var(--mp-border); backdrop-filter: blur(10px); -webkit-backdrop-filter: blur(10px); flex-wrap: wrap; }
      |.kit-body { flex-direction: row; align-items: flex-start; max-width: 1380px; width: 100%; margin: 0 auto; padding: 24px; gap: 24px; }
      |.kit-sidebar { width: 248px; flex-shrink: 0; position: sticky; top: 76px; gap: 4px; padding: 12px; border-radius: 16px; background-color: var(--mp-surface); border: 1px solid var(--mp-border); box-shadow: 0 1px 2px 0 var(--mp-shadow-sm); }
      |.kit-nav-btn { width: 100%; justify-content: flex-start; gap: 10px; padding: 9px 12px; border-radius: 10px; border: 1px solid transparent; background-color: transparent; color: var(--mp-ink-secondary); font-size: 13.5px; font-weight: 600; cursor: pointer; text-align: left; transition: all 120ms ease-out; }
      |.kit-nav-btn:hover { background-color: var(--mp-surface-alt); color: var(--mp-ink); }
      |.kit-nav-btn-active { background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); border-color: var(--mp-brand-border); }
      |.kit-nav-btn-active:hover { background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); }
      |.kit-main { flex-grow: 1; min-width: 0; gap: 20px; }
      |.kit-icon-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(112px, 1fr)); gap: 8px; width: 100%; }
      |.kit-icon-tile { flex-direction: column; align-items: center; justify-content: center; gap: 8px; padding: 14px 8px; border-radius: 10px; border: 1px solid var(--mp-border); background-color: var(--mp-surface); color: var(--mp-ink-secondary); cursor: pointer; transition: all 120ms ease-out; }
      |.kit-icon-tile:hover { border-color: var(--mp-brand-border); background-color: var(--mp-brand-soft); color: var(--mp-brand-ink); transform: translateY(-1px); }
      |.kit-icon-name { font-size: 11px; font-weight: 600; font-family: ui-monospace, "SF Mono", SFMono-Regular, Menlo, Consolas, monospace; word-break: break-word; text-align: center; }
      |@media (max-width: 900px) {
      |  .kit-body { flex-direction: column; padding: 16px; }
      |  .kit-sidebar { width: 100%; position: static; flex-direction: row; overflow-x: auto; padding: 8px; }
      |  .kit-nav-btn { width: auto; white-space: nowrap; }
      |}
      |""".stripMargin

  private def injectStyle(id: String, cssText: String): Unit =
    val head = dom.document.head
    val existing = Option(dom.document.getElementById(id))
    val styleEl = existing match
      case Some(el) => el
      case None =>
        val el = dom.document.createElement("style")
        el.id = id
        val _ = head.appendChild(el)
        el
    styleEl.textContent = cssText

  private def readStorage(key: String): Option[String] =
    try Option(dom.window.localStorage.getItem(key)).filter(_.nonEmpty)
    catch case _: Throwable => None

  private def writeStorage(key: String, value: String): Unit =
    try dom.window.localStorage.setItem(key, value)
    catch case _: Throwable => ()

  private def detectInitialLang(): Lang =
    val raw = readStorage(LangStorageKey).orElse(Option(dom.window.navigator.language)).getOrElse("en")
    if raw.toLowerCase.startsWith("cs") then Lang.Cs else Lang.En

  private def detectInitialTheme(): ThemeMode =
    readStorage(KitTheme.ThemeStorageKey).map(ThemeMode.fromCode).getOrElse(ThemeMode.System)

  private def applyThemeDom(mode: ThemeMode): UIO[Unit] =
    ZIO.succeed {
      dom.document.documentElement.setAttribute("data-theme", mode.code)
      writeStorage(KitTheme.ThemeStorageKey, mode.code)
    }

  private def renderShell(env: CatalogEnv): HtmlElement =
    div(
      cls := "kit-shell",
      // Global top network bar (toggled from Feedback section)
      LoadingIndicators.networkBar(
        env.networkBusy.signal,
        env.trSig("Loading preview…", "Načítání ukázky…")
      ),

      // Top bar
      headerTag(
        cls := "kit-topbar",
        div(
          rowSm,
          div(
            width           := "34px",
            height          := "34px",
            borderRadius    := "10px",
            backgroundColor := brand,
            color           := onBrand,
            alignItems      := "center",
            justifyContent  := "center",
            Icons(Icon.Layers, 18)
          ),
          div(
            stackXs,
            span(fontSize := "15px", fontWeight := "800", color := ink, "PrintCraft UI Kit"),
            span(smallText, env.trNode("Component Catalog", "Katalog komponent"))
          )
        ),
        div(
          rowWrap,
          gap := "10px",
          // Live Density toggle (Md / Sm)
          div(
            rowXs,
            span(smallText, cls := "mp-hide-sm", env.trNode("Density:", "Hustota:")),
            div(
              display.contents,
              child <-- env.density.signal.combineWithFn(env.locale) { (cur, loc) =>
                Controls.segmented[FieldSize](
                  options = Seq(
                    FieldSize.Md -> span(env.tr("Standard (Md)", "Standardní (Md)")(loc)),
                    FieldSize.Sm -> span(env.tr("Compact (Sm)", "Kompaktní (Sm)")(loc))
                  ),
                  current = cur,
                  onSelect = env.density.set,
                  ariaLabel = env.tr("Field density", "Hustota polí")(loc)
                )
              }
            )
          ),
          // Live EN/CS language switch
          Controls.languageSwitch[Lang](
            i18n = env.i18n,
            options = Seq(Lang.En -> "EN", Lang.Cs -> "CS"),
            onSelect = lang =>
              env.i18n.setLanguage(lang) *> ZIO.succeed {
                dom.document.documentElement.setAttribute("lang", lang.toLocale.code)
                writeStorage(LangStorageKey, lang.toLocale.code)
              }
          ),
          // Live Theme switcher
          Controls.themeToggle(env.theme, env.i18n, outlined = true)
        )
      ),

      // Main layout: sidebar + content
      div(
        cls := "kit-body",
        asideTag(
          cls := "kit-sidebar",
          child <-- env.section.signal.combineWithFn(env.locale) { (active, loc) =>
            div(
              display.contents,
              Section.values.toList.map { sec =>
                val isActive = sec == active
                button(
                  typ := "button",
                  cls := (if isActive then "kit-nav-btn kit-nav-btn-active" else "kit-nav-btn"),
                  aria.current := (if isActive then "page" else "false"),
                  onClick.run(env.section.set(sec)),
                  Icons(sec.icon, 16),
                  span(sec.title(loc))
                )
              }
            )
          }
        ),
        mainTag(
          cls := "kit-main",
          // Section heading
          div(
            stackXs,
            h1(
              margin        := "0",
              fontSize      := "26px",
              fontWeight    := "800",
              letterSpacing := "-0.02em",
              color         := ink,
              child.text <-- env.section.signal.combineWithFn(env.locale)((sec, loc) => sec.title(loc))
            ),
            p(
              mutedText,
              child.text <-- env.section.signal.combineWithFn(env.locale)((sec, loc) => sec.subtitle(loc))
            )
          ),
          // Active section content
          div(
            display.contents,
            child <-- env.section.signal.map {
              case Section.Inputs         => InputsSection.render(env)
              case Section.ChoiceControls => ChoiceControlsSection.render(env)
              case Section.FormValidation => FormValidationSection.render(env)
              case Section.Feedback       => FeedbackSection.render(env)
              case Section.Selection      => SelectionSection.render(env)
              case Section.LayoutNav      => LayoutNavSection.render(env)
              case Section.DataDisplay    => DataDisplaySection.render(env)
            }
          )
        )
      ),

      // Stacked multi-tone toast overlay
      div(
        display.contents,
        child <-- env.locale.map { loc =>
          Controls.toastStack(
            state = env.toast,
            dismissLabel = KitLabels.of(loc).close
          )
        }
      ),

      // ConfirmDialog modal overlay
      env.confirmDialog.render
    )

  def main(args: Array[String]): Unit =
    injectStyle("mp-kit-styles", KitTheme.bodyCss + KitTheme.css + catalogCss)
    injectStyle("mp-kit-doc-styles", KitTheme.documentCss)
    FocusKeeper.install()

    val initialLang  = detectInitialLang()
    val initialTheme = detectInitialTheme()
    dom.document.documentElement.setAttribute("lang", initialLang.toLocale.code)

    val env = UiRuntime.runNow(
      for
        i18n    <- AppI18n.make[Lang](Map(Locale("en") -> "", Locale("cs") -> ""), initialLang, _.toLocale)
        theme   <- ThemeController.make(initialTheme, applyThemeDom)
        toast   <- ToastState.init()
        dialog  <- ConfirmDialog.Handle.make
        menu    <- ActionMenu.Handle.make
        density <- VarRef.make[FieldSize](FieldSize.Md)
        section <- VarRef.make[Section](Section.Inputs)
        busy    <- VarRef.make[Int](0)
      yield new CatalogEnv(
        i18n = i18n,
        theme = theme,
        density = density,
        section = section,
        toast = toast,
        confirmDialog = dialog,
        actionMenu = menu,
        networkBusy = busy
      )
    )

    Option(dom.document.getElementById("app-root")).foreach { root =>
      root.innerHTML = ""
      val _ = render(root, renderShell(env))
    }
