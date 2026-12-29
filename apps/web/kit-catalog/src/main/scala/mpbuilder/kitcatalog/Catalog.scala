package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.ThemeController
import zio.*

/** One component's page. `content` is built ONCE at start, so its fields keep their values between visits. */
final case class CatalogPage(
    id: String,
    title: String,
    icon: Icon,
    summary: String,
    content: AppI18n[Locale] => UI
)

/** Building blocks of the pages, and the shell around them. */
object Catalog:

  // ── Page parts ─────────────────────────────────────────────────────────────

  /** A titled block of a page. */
  def block(title: String, note: String = "")(content: UI*): UI =
    sectionTag(
      cls := "kit-section",
      h2(cls := "kit-h2", title),
      if note.isEmpty then UI.empty else p(cls := "kit-note", note),
      content
    )

  /** A responsive grid of [[sample]]s. */
  def grid(samples: UI*): UI = div(cls := "kit-grid", samples)

  /** One state of a component with its name. */
  def sample(name: String)(content: UI): UI =
    div(cls := "kit-sample", span(cls := "kit-sample-name", name), content)

  def row(content: UI*): UI = div(cls := "kit-row", content)

  /** A narrow place, as wide as a form. */
  def stage(content: UI*): UI = div(cls := "kit-stage", content)

  /** A code snippet. */
  def snippet(source: Live[String]): UI = source match
    case fixed: String     => pre(cls := "kit-code", fixed)
    case signal: Signal[?] => pre(cls := "kit-code", child.text <-- signal.map(_.toString))

  /** An on/off switch of a playground. */
  def toggle(name: String, state: VarRef[Boolean]): UI =
    Button(name)(_.small, _.pressed <-- state, dataAttr("knob") := name, onClick.run(state.update(!_)))

  // ── Shell ──────────────────────────────────────────────────────────────────

  def shell(
      i18n: AppI18n[Locale],
      theme: ThemeController,
      pages: Seq[CatalogPage],
      current: Signal[String],
      onLanguage: Locale => UIO[Unit]
  ): HtmlElement =
    val mains = pages.map { page =>
      page.id -> mainTag(
        cls              := "kit-main",
        dataAttr("page") := page.id,
        h1(cls := "kit-h1", page.title),
        p(cls  := "kit-note", page.summary),
        page.content(i18n)
      )
    }.toMap
    div(
      cls := "kit-shell",
      headerTag(
        cls := "kit-top",
        div(cls := "kit-brand", Icons(Icon.Layers, 20), span("UI Kit")),
        div(
          cls := "kit-top-actions",
          Controls
            .languageSwitch("kit-lang", i18n, Seq(CatalogTranslations.en -> "EN", CatalogTranslations.cs -> "CS"))(
              onLanguage
            ),
          Controls.themeToggle(theme, i18n, outlined = true)
        )
      ),
      div(
        cls := "kit-body",
        navTag(
          cls        := "kit-nav",
          aria.label := "Components",
          pages.map { page =>
            val on = current.map(_ == page.id)
            a(
              href := s"#/${page.id}",
              cls  := "kit-nav-link",
              cls("kit-nav-link-on") <-- on,
              aria.current <-- on.map(if _ then "page" else "false"),
              Icons(page.icon, 16),
              span(page.title)
            )
          }
        ),
        child <-- current.map(id => mains.getOrElse(id, mains(pages.head.id)))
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
      |.kit-icons{display:grid;grid-template-columns:repeat(auto-fill,minmax(180px,1fr));gap:8px}
      |.kit-icon{flex-direction:row;align-items:center;gap:10px;padding:6px 6px 6px 12px;border:1px solid var(--mp-border);border-radius:10px}
      |.kit-icon-name{flex:1 1 0;min-width:0;font-size:13px}
      |@media (max-width:820px){.kit-body{flex-direction:column;padding:16px}.kit-nav{position:static;width:100%;flex-direction:row;overflow-x:auto}.kit-nav-link{white-space:nowrap}.kit-main{width:100%;flex-basis:auto}}
      |""".stripMargin
end Catalog
