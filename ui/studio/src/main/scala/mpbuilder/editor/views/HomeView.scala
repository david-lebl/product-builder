package mpbuilder.editor.views

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{Controls, Icons}
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.Icons.Icon

/** "My designs" + "Start a new design" (template gallery). */
object HomeView:

  private val kinds: List[(DesignProductKind, Icon)] = List(
    DesignProductKind.BusinessCard -> Icon.CreditCard,
    DesignProductKind.Flyer        -> Icon.FileText,
    DesignProductKind.Poster       -> Icon.Image,
    DesignProductKind.Postcard     -> Icon.Mail,
    DesignProductKind.WallCalendar -> Icon.Calendar,
    DesignProductKind.DeskCalendar -> Icon.Calendar,
    DesignProductKind.PhotoBook    -> Icon.Book,
    DesignProductKind.Sticker      -> Icon.Tag,
    DesignProductKind.Custom       -> Icon.Sparkles
  )

  def render(ctrl: EditorController): Node =
    val launchKind = ctrl.launch.kind
    div(
      cls := "ve-home",
      headerTag(
        cls := "ve-home-head",
        div(
          cls := "ve-home-brand",
          span(cls := "ve-home-logo", Icons(Icon.Palette, 20)),
          div(
            h1(cls := "ve-home-title", child.text <-- ctrl.i18n.t("ve-home-title")),
            p(
              cls := "ve-hint",
              ctrl.launch.title match
                case Some(title) => child.text <-- ctrl.i18n.t("ve-home-subtitle-product", Map("product" -> title))
                case None        => child.text <-- ctrl.i18n.t("ve-home-subtitle")
            )
          )
        ),
        ctrl.host.onClose match
          case Some(cb) =>
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              onClick.run(cb()),
              Icons(Icon.ArrowLeft, 15),
              span(child.text <-- ctrl.i18n.t("ve-back-to-shop"))
            )
          case None => Controls.languageSwitch(ctrl.i18n, Languages.switchOptions, l => ctrl.i18n.setLanguage(l))
      ),
      launchFormatBanner(ctrl),
      myDesigns(ctrl, launchKind),
      newDesign(ctrl, launchKind)
    )

  private def launchFormatBanner(ctrl: EditorController): Node =
    ctrl.launch.format match
      case None    => emptyNode
      case Some(f) =>
        div(
          cls := "ve-callout ve-callout-brand",
          Icons(Icon.Ruler, 16),
          span(
            child.text <-- ctrl.i18n.t(
              "ve-home-format",
              Map("w" -> fmt(f.trimWidthMm), "h" -> fmt(f.trimHeightMm), "bleed" -> fmt(f.bleedMm))
            )
          )
        )

  private def myDesigns(ctrl: EditorController, launchKind: Option[DesignProductKind]): Node =
    div(
      display.contents,
      child <-- ctrl.designs
        .combineLatest(ctrl.language)
        .map({ case (all, lang) =>
          val relevant = launchKind match
            case Some(k) => all.filter(_.project.document.product.kind == k)
            case None    => all
          if relevant.isEmpty then emptyNode
          else
            sectionTag(
              cls := "ve-home-section",
              h2(
                cls := "ve-home-h2",
                child.text <-- ctrl.i18n.t(if launchKind.isDefined then "ve-home-continue" else "ve-home-my-designs")
              ),
              p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-home-local-note")),
              div(
                cls := "ve-card-grid",
                relevant.take(24).map { local =>
                  val pr  = local.project
                  val doc = pr.document
                  div(
                    cls := "ve-design-card",
                    button(
                      cls        := "ve-design-open",
                      aria.label := pr.name,
                      onClick.run(ctrl.openDesign(pr.id)),
                      pageArt(
                        DesignSvg.renderPage(
                          doc,
                          doc.pages.head,
                          RenderOptions(_ => None, RenderMode.Preview, s"hm-${pr.id.value}", clipToTrim = true)
                        ),
                        "ve-card-art"
                      )
                    ),
                    div(
                      cls := "ve-design-meta",
                      div(
                        cls := "ve-stack-tight",
                        span(cls := "ve-design-name", pr.name),
                        span(
                          cls := "ve-hint",
                          s"${DesignPresets.kindLabel(doc.product.kind)(lang)} · ${doc.pages.size} ${
                              if lang == Language.Cs then "str." else "pp."
                            } · ${formatDate(pr.updatedAt)}"
                        )
                      ),
                      div(
                        cls := "ve-row ve-row-tight",
                        toolButton(Icon.Copy, "Duplicate", ctrl.duplicateDesign(pr.id)),
                        toolButton(Icon.Trash, "Delete", ctrl.deleteDesign(pr.id))
                      )
                    )
                  )
                }
              )
            )
        })
    )

  private def formatDate(i: java.time.Instant): String =
    val d = i.atOffset(java.time.ZoneOffset.UTC).toLocalDate
    s"${d.getDayOfMonth}. ${d.getMonthValue}. ${d.getYear}"

  private def newDesign(ctrl: EditorController, launchKind: Option[DesignProductKind]): Node =
    div(
      display.contents,
      child <-- ctrl.homeKind
        .combineLatest(ctrl.language)
        .map({ case (selectedKind, lang) =>
          val kind      = selectedKind.getOrElse(DesignProductKind.BusinessCard)
          val templates = DesignTemplates.forKind(kind)
          sectionTag(
            cls := "ve-home-section",
            h2(cls := "ve-home-h2", child.text <-- ctrl.i18n.t("ve-home-new")),
            if launchKind.isEmpty then
              div(
                cls := "ve-kind-row",
                kinds.map { case (k, icon) =>
                  val active = k == kind
                  button(
                    cls          := (if active then "ve-kind ve-kind-active" else "ve-kind"),
                    aria.pressed := active.toString,
                    onClick.run(ctrl.homeKind.set(Some(k))),
                    Icons(icon, 18),
                    span(DesignPresets.kindLabel(k)(lang))
                  )
                }
              )
            else emptyNode,
            div(
              cls := "ve-card-grid",
              templates.map { t =>
                val previewDoc = DesignTemplates.instantiate(
                  t,
                  TemplateContext(
                    lang,
                    2027,
                    format = ctrl.launch.format,
                    pageCount = ctrl.launch.pageCount,
                    product = ctrl.launch.product
                  )
                )
                button(
                  cls := "ve-template-tile",
                  onClick.run(ctrl.createFromTemplate(Some(t.key), kind)),
                  pageArt(
                    DesignSvg.renderPage(
                      previewDoc,
                      previewDoc.pages.head,
                      RenderOptions(_ => None, RenderMode.Preview, s"nt-${t.key}", clipToTrim = true)
                    ),
                    "ve-card-art"
                  ),
                  span(cls := "ve-design-name", t.name(lang)),
                  span(cls := "ve-hint", t.description(lang))
                )
              },
              button(
                cls := "ve-template-tile ve-template-blank",
                onClick.run(ctrl.createFromTemplate(None, kind)),
                div(cls  := "ve-blank-art", Icons(Icon.Plus, 28)),
                span(cls := "ve-design-name", child.text <-- ctrl.i18n.t("ve-home-blank")),
                span(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-home-blank-hint"))
              )
            )
          )
        })
    )
