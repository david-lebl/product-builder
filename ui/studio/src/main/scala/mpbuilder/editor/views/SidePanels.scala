package mpbuilder.editor.views

import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{Button, Icons}
import mpbuilder.ui.kit.components.Icons.Icon

/** Left rail + the panel of the active tool. */
object SidePanels:

  private val tabs: List[(LeftPanel, Icon, String)] = List(
    (LeftPanel.Templates, Icon.Layers, "ve-tab-templates"),
    (LeftPanel.Text, Icon.FileText, "ve-tab-text"),
    (LeftPanel.Photos, Icon.Image, "ve-tab-photos"),
    (LeftPanel.Elements, Icon.Star, "ve-tab-elements"),
    (LeftPanel.Background, Icon.Palette, "ve-tab-background"),
    (LeftPanel.Layouts, Icon.Grid, "ve-tab-layouts"),
    (LeftPanel.Cut, Icon.Scissors, "ve-tab-cut")
  )

  def rail(ctrl: EditorController): Node =
    div(
      display.contents,
      child <-- ctrl.panel.map({ current =>
        navTag(
          cls        := "ve-rail",
          aria.label := "Tools",
          tabs.map { case (p, icon, key) =>
            val active = current.contains(p)
            button(
              typ          := "button",
              cls          := (if active then "ve-rail-btn ve-rail-btn-active" else "ve-rail-btn"),
              aria.pressed := active.toString,
              onClick.run(ctrl.panel.set(if active then None else Some(p))),
              Icons(icon, 20),
              span(child.text <-- ctrl.i18n.t(key))
            )
          }
        )
      })
    )

  def panel(ctrl: EditorController): Node =
    div(
      display.contents,
      child <-- ctrl.panel.map({
        case None    => emptyNode
        case Some(p) =>
          sectionTag(
            cls := "ve-panel",
            div(
              cls := "ve-panel-head",
              h3(
                cls := "ve-panel-title",
                child.text <-- ctrl.i18n.t(tabs.find(_._1 == p).map(_._3).getOrElse("ve-tab-text"))
              ),
              Button.icon(Icon.Close, "Close", ctrl.panel.set(None)).small.mods(cls := "ve-panel-close").ui
            ),
            p match
              case LeftPanel.Templates  => templatesPanel(ctrl)
              case LeftPanel.Cut        => CutPanel.render(ctrl)
              case LeftPanel.Text       => textPanel(ctrl)
              case LeftPanel.Photos     => photosPanel(ctrl)
              case LeftPanel.Elements   => elementsPanel(ctrl)
              case LeftPanel.Background => backgroundPanel(ctrl)
              case LeftPanel.Layouts    => layoutsPanel(ctrl)
          )
      })
    )

  // ── Templates ────────────────────────────────────────────────────────────

  private def templatesPanel(ctrl: EditorController): Node =
    div(
      display.contents,
      child <-- ctrl.doc
        .map(_.product.kind)
        .combineLatest(ctrl.language)
        .combineLatest(ctrl.confirmTemplate)
        .map({ case ((kind, lang), pending) =>
          val templates = DesignTemplates.forKind(kind)
          div(
            cls := "ve-stack",
            p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-templates-hint")),
            pending match
              case Some(key) =>
                div(
                  cls := "ve-confirm",
                  p(child.text <-- ctrl.i18n.t("ve-templates-confirm")),
                  div(
                    cls := "ve-row",
                    Button(ctrl.i18n.t("ve-templates-apply"), ctrl.applyTemplate(key)).primary.small.ui,
                    Button(ctrl.i18n.t("ve-cancel"), ctrl.confirmTemplate.set(None)).small.ui
                  )
                )
              case None => emptyNode,
            if templates.isEmpty then p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-templates-none"))
            else
              div(
                cls := "ve-template-grid",
                templates.map { t =>
                  val docPreview = DesignTemplates.instantiate(t, TemplateContext(lang, 2027))
                  button(
                    typ := "button",
                    cls := "ve-template-card",
                    onClick.run(ctrl.confirmTemplate.set(Some(t.key))),
                    pageArt(
                      DesignSvg.renderPage(
                        docPreview,
                        docPreview.pages.head,
                        RenderOptions(_ => None, RenderMode.Preview, s"tp-${t.key}", clipToTrim = true)
                      )
                    ),
                    span(cls := "ve-template-name", t.name(lang))
                  )
                }
              )
          )
        })
    )

  // ── Text ─────────────────────────────────────────────────────────────────

  private def textPanel(ctrl: EditorController): Node =
    div(
      cls := "ve-stack",
      button(
        typ := "button",
        cls := "ve-text-preset ve-text-preset-h",
        onClick.run(ctrl.addText(TextPreset.Heading)),
        child.text <-- ctrl.i18n.t("ve-text-add-heading")
      ),
      button(
        typ := "button",
        cls := "ve-text-preset ve-text-preset-s",
        onClick.run(ctrl.addText(TextPreset.Subheading)),
        child.text <-- ctrl.i18n.t("ve-text-add-subheading")
      ),
      button(
        typ := "button",
        cls := "ve-text-preset ve-text-preset-b",
        onClick.run(ctrl.addText(TextPreset.Body)),
        child.text <-- ctrl.i18n.t("ve-text-add-body")
      ),
      button(
        typ := "button",
        cls := "ve-text-preset ve-text-preset-script",
        onClick.run(ctrl.addText(TextPreset.Script)),
        child.text <-- ctrl.i18n.t("ve-text-add-script")
      ),
      p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-text-hint"))
    )

  // ── Photos ───────────────────────────────────────────────────────────────

  private def photosPanel(ctrl: EditorController): Node =
    div(
      cls := "ve-stack",
      uploadButton(ctrl.i18n.t("ve-photos-upload")).fullWidth.ui,
      p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-photos-hint")),
      child <-- ctrl.doc
        .map(_.assets)
        .combineLatest(ctrl.assetUrls)
        .combineLatest(ctrl.doc.map(_.usedAssetIds))
        .map({ case ((assets, urls), used) =>
          if assets.isEmpty then
            div(cls := "ve-empty-photos", Icons(Icon.Image, 28), p(child.text <-- ctrl.i18n.t("ve-photos-empty")))
          else
            div(
              cls := "ve-photo-grid",
              assets.map { a =>
                val url = urls.get(a.id)
                button(
                  typ                              := "button",
                  cls                              := "ve-photo",
                  dataAttr(EditorBridge.PhotoAttr) := a.id.value,
                  aria.label                       := a.fileName,
                  onClick.run(ctrl.placePhoto(a.id)),
                  url match
                    case Some(u) => img(src := u, alt := a.fileName, cls := "ve-photo-img")
                    case None    => Icons(Icon.Image, 20),
                  if used.contains(a.id) then span(cls := "ve-photo-used", Icons(Icon.Check, 12)) else emptyNode,
                  span(cls := "ve-photo-meta", s"${a.pixelWidth}×${a.pixelHeight}")
                )
              }
            )
        }),
      Button(ctrl.i18n.t("ve-photos-add-slot"), ctrl.addPhotoSlot).small.icon(Icon.Plus).ui
    )

  // ── Elements (shapes, clipart, calendar) ─────────────────────────────────

  private def elementsPanel(ctrl: EditorController): Node =
    val shapes = List(
      ShapeKind.Rectangle -> "ve-shape-rect",
      ShapeKind.Ellipse   -> "ve-shape-ellipse",
      ShapeKind.Triangle  -> "ve-shape-triangle",
      ShapeKind.Line      -> "ve-shape-line"
    )
    div(
      cls := "ve-stack",
      panelSection(
        ctrl.i18n.t("ve-elements-shapes"),
        div(
          cls := "ve-shape-grid",
          shapes.map { case (kind, key) =>
            button(
              typ        := "button",
              cls        := "ve-shape-btn",
              aria.label := key,
              onClick.run(ctrl.addShape(kind)),
              shapeGlyph(kind),
              span(child.text <-- ctrl.i18n.t(key))
            )
          }
        )
      ),
      panelSection(
        ctrl.i18n.t("ve-elements-clipart"),
        div(
          cls := "ve-clipart-grid",
          ClipartKind.values.toList.map { kind =>
            button(
              typ        := "button",
              cls        := "ve-clipart-btn",
              aria.label := kind.toString,
              onClick.run(ctrl.addClipart(kind)),
              svg.svg(
                svg.viewBox := "0 0 100 100",
                svg.width   := "34",
                svg.height  := "34",
                svg.path(
                  svg.d        := Clipart.path(kind),
                  svg.fill     := "currentColor",
                  svg.fillRule := (if Clipart.evenOdd(kind) then "evenodd" else "nonzero")
                )
              )
            )
          }
        )
      ),
      panelSection(
        ctrl.i18n.t("ve-elements-calendar"),
        Button(ctrl.i18n.t("ve-elements-add-calendar"), ctrl.addCalendar).small.icon(Icon.Calendar).ui
      )
    )

  private def shapeGlyph(kind: ShapeKind): Node =
    val shape: SvgElement = kind match
      case ShapeKind.Rectangle =>
        svg.rect(
          svg.x      := "4",
          svg.y      := "8",
          svg.width  := "32",
          svg.height := "24",
          svg.rx     := "3",
          svg.fill   := "currentColor"
        )
      case ShapeKind.Ellipse =>
        svg.ellipse(svg.cx := "20", svg.cy := "20", svg.rx := "16", svg.ry := "13", svg.fill := "currentColor")
      case ShapeKind.Triangle => svg.polygon(svg.points := "20,5 36,34 4,34", svg.fill := "currentColor")
      case ShapeKind.Line     =>
        svg.line(
          svg.x1          := "4",
          svg.y1          := "20",
          svg.x2          := "36",
          svg.y2          := "20",
          svg.stroke      := "currentColor",
          svg.strokeWidth := "3"
        )
    svg.svg(svg.viewBox := "0 0 40 40", svg.width := "30", svg.height := "30", shape)

  // ── Background ───────────────────────────────────────────────────────────

  private val gradients: List[(String, String, Double)] = List(
    ("#1e1b4b", "#4f46e5", 35),
    ("#f97316", "#db2777", 120),
    ("#0284c7", "#14b8a6", 60),
    ("#fef3c7", "#fde68a", 90),
    ("#111827", "#374151", 90),
    ("#f5efe6", "#e7d8c2", 45)
  )

  private def backgroundPanel(ctrl: EditorController): Node =
    val color = ctrl.currentPage.map(_.map(_.background)).map {
      case Some(Fill.Solid(c)) => Some(c)
      case _                   => None
    }
    div(
      cls := "ve-stack",
      panelSection(
        ctrl.i18n.t("ve-bg-color"),
        colorPicker(color, c => ctrl.setBackground(Fill.Solid(c), allPages = false))
      ),
      panelSection(
        ctrl.i18n.t("ve-bg-gradients"),
        div(
          cls := "ve-gradient-grid",
          gradients.map { case (from, to, angle) =>
            button(
              typ        := "button",
              cls        := "ve-gradient-btn",
              aria.label := s"$from → $to",
              background := s"linear-gradient(to bottom right, ${from} 0%, ${to} 100%)",
              onClick.run(
                ctrl.setBackground(
                  Fill.Gradient(DesignColor.unsafe(from), DesignColor.unsafe(to), angle),
                  allPages = false
                )
              )
            )
          }
        )
      ),
      div(
        cls := "ve-row",
        Button(
          ctrl.i18n.t("ve-bg-reset"),
          ctrl.setBackground(Fill.Solid(DesignColor.White), allPages = false)
        ).small.ui,
        Button(
          ctrl.i18n.t("ve-bg-apply-all"),
          ctrl.currentPage.current.flatMap(
            ZIO.foreachDiscard(_)(p => ctrl.setBackground(p.background, allPages = true))
          )
        ).small.ui
      )
    )

  // ── Layouts ──────────────────────────────────────────────────────────────

  private def layoutsPanel(ctrl: EditorController): Node =
    val layouts = List(
      PageLayout.FullBleed        -> "ve-layout-full",
      PageLayout.Framed           -> "ve-layout-framed",
      PageLayout.TwoColumns       -> "ve-layout-two-cols",
      PageLayout.TwoRows          -> "ve-layout-two-rows",
      PageLayout.Grid4            -> "ve-layout-grid4",
      PageLayout.PhotoWithCaption -> "ve-layout-caption"
    )
    div(
      display.contents,
      child <-- ctrl.doc
        .map(_.format)
        .map({ fmt =>
          div(
            cls := "ve-stack",
            p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-layouts-hint")),
            div(
              cls := "ve-layout-grid",
              layouts.map { case (layout, key) =>
                val b            = fmt.bleedBox
                val slots        = PageLayouts.slots(layout, fmt) ++ PageLayouts.caption(layout, fmt).toList
                val captionFrame = PageLayouts.caption(layout, fmt)
                button(
                  typ        := "button",
                  cls        := "ve-layout-btn",
                  aria.label := key,
                  onClick.run(ctrl.applyLayout(layout)),
                  svg.svg(
                    svg.viewBox := s"${b.x} ${b.y} ${b.width} ${b.height}",
                    svg.cls     := "ve-layout-glyph",
                    svg.rect(
                      svg.x      := s"${b.x}",
                      svg.y      := s"${b.y}",
                      svg.width  := s"${b.width}",
                      svg.height := s"${b.height}",
                      svg.cls    := "ve-layout-page"
                    ),
                    slots.map { s =>
                      val isCaption = captionFrame.contains(s)
                      svg.rect(
                        svg.x      := s"${s.x}",
                        svg.y      := s"${s.y}",
                        svg.width  := s"${s.width}",
                        svg.height := s"${s.height}",
                        svg.cls    := (if isCaption then "ve-layout-caption" else "ve-layout-slot")
                      )
                    }
                  ),
                  span(child.text <-- ctrl.i18n.t(key))
                )
              }
            )
          )
        })
    )
