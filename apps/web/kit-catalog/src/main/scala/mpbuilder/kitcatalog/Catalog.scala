package mpbuilder.kitcatalog

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.kit.theme.ThemeController

/** What every catalog page can use. */
final case class CatalogEnv(i18n: AppI18n[Locale], loaders: Loaders)

/** One component's page. `content` runs ONCE at start, so fields it creates keep their values between visits. */
final case class CatalogPage(
    id: String,
    title: String,
    icon: Icon,
    summary: String,
    content: CatalogEnv => UI < Async
)

/** Building blocks of the pages, and the shell around them. */
object Catalog:

  // ── Page parts ─────────────────────────────────────────────────────────────

  /** A titled block of a page. */
  def block(title: String, note: String = "")(content: UI*): UI =
    UI.section.cssClass("kit-section")(
      h2(title).cssClass("kit-h2"),
      if note.isEmpty then UI.empty else p(note).cssClass("kit-note"),
      UI.fragment(content*)
    )

  /** A responsive grid of [[sample]]s. */
  def grid(samples: UI*): UI = div.cssClass("kit-grid")(UI.fragment(samples*))

  /** One state of a component with its name. */
  def sample(name: String)(content: UI): UI =
    div.cssClass("kit-sample")(span(name).cssClass("kit-sample-name"), content)

  /** A code snippet. */
  def snippet(source: Signal[String]): UI = pre.cssClass("kit-code")(source)
  def snippet(source: String): UI         = snippet(Signal.initConst(source))

  /** An on/off switch of a playground. */
  def toggle(name: String, state: SignalRef[Boolean]): UI =
    state.render(on =>
      button
        .cssClass(if on then "mp-pill-active" else "mp-pill")
        .aria("pressed", on.toString)
        .data("knob", name)
        .onClick(state.updateAndGet(!_).unit)(name)
    )

  // ── Shell ──────────────────────────────────────────────────────────────────

  def shell(
      env: CatalogEnv,
      theme: ThemeController,
      pages: Seq[(CatalogPage, UI)],
      current: SignalRef[String],
      onLanguage: Locale => Unit < Async
  ): UI =
    div.cssClass("kit-shell")(
      header.cssClass("kit-top")(
        div.cssClass("kit-brand")(Icons(Icon.Layers, 20), span("Kyo UI Kit")),
        div.cssClass("kit-top-actions")(
          Controls.languageSwitch(
            env.i18n,
            Seq(CatalogTranslations.en -> "EN", CatalogTranslations.cs -> "CS"),
            onLanguage
          ),
          Controls.themeToggle(theme, env.i18n, outlined = true)
        )
      ),
      div.cssClass("kit-body")(
        current.render(active =>
          nav
            .cssClass("kit-nav")
            .aria("label", "Components")(
              UI.fragment(pages.map { (page, _) =>
                val on = page.id == active
                a.href(UI.Href.Path(s"#/${page.id}"))
                  .cssClass(if on then "kit-nav-link kit-nav-link-on" else "kit-nav-link")
                  .aria("current", if on then "page" else "false")(Icons(page.icon, 16), span(page.title))
              }*)
            )
        ),
        current.render { active =>
          val (page, content) = pages.find(_._1.id == active).getOrElse(pages.head)
          main
            .cssClass("kit-main")
            .data("page", page.id)(
              h1(page.title).cssClass("kit-h1"),
              p(page.summary).cssClass("kit-note"),
              content
            )
        }
      )
    )

  /** The catalog's own layout; everything inside the samples is styled by the kit. */
  val css: String =
    """.kit-shell{min-height:100vh;background:var(--mp-canvas);color:var(--mp-ink)}
      |.kit-top{position:sticky;top:0;z-index:80;flex-direction:row;align-items:center;justify-content:space-between;gap:12px;padding:10px 24px;background:var(--mp-glass);border-bottom:1px solid var(--mp-border);-webkit-backdrop-filter:blur(10px);backdrop-filter:blur(10px)}
      |.kit-brand,.kit-top-actions{flex-direction:row;align-items:center;gap:10px}
      |.kit-brand{font-weight:800;font-size:16px;color:var(--mp-brand)}
      |.kit-body{flex-direction:row;align-items:flex-start;gap:28px;width:100%;max-width:1240px;margin:0 auto;padding:24px}
      |.kit-nav{flex-direction:column;align-items:stretch;gap:2px;width:210px;flex-shrink:0;position:sticky;top:76px}
      |.kit-nav-link{gap:9px;padding:8px 11px;border-radius:9px;font-size:14px;font-weight:600;color:var(--mp-ink-secondary)}
      |.kit-nav-link:hover{background:var(--mp-surface-hover)}
      |.kit-nav-link-on,.kit-nav-link-on:hover{background:var(--mp-brand-soft);color:var(--mp-brand-ink)}
      |.kit-main{flex:1 1 0;min-width:0;gap:20px}
      |.kit-h1{font-size:26px;letter-spacing:-.4px}
      |.kit-h2{font-size:17px}
      |.kit-note{max-width:70ch;font-size:14px;line-height:1.55;color:var(--mp-ink-secondary)}
      |.kit-section{gap:14px;padding:20px;border:1px solid var(--mp-border);border-radius:16px;background:var(--mp-surface)}
      |.kit-knobs{flex-direction:row;flex-wrap:wrap;gap:8px}
      |.kit-stage{max-width:460px;width:100%}
      |.kit-stage-wide{max-width:680px;width:100%}
      |.kit-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(270px,1fr));gap:18px 22px}
      |.kit-sample{gap:8px;min-width:0}
      |.kit-sample-name{font-size:11px;font-weight:700;letter-spacing:.4px;text-transform:uppercase;color:var(--mp-ink-muted)}
      |.kit-row{flex-direction:row;flex-wrap:wrap;align-items:center;gap:10px}
      |.kit-code{display:block;overflow-x:auto;padding:14px 16px;border-radius:12px;background:var(--mp-surface-alt);border:1px solid var(--mp-border);font:13px/1.55 ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;white-space:pre}
      |@media (max-width:820px){.kit-body{flex-direction:column;padding:16px}.kit-nav{position:static;width:100%;flex-direction:row;overflow-x:auto}.kit-nav-link{white-space:nowrap}.kit-main{width:100%;flex-basis:auto}}
      |""".stripMargin
end Catalog
