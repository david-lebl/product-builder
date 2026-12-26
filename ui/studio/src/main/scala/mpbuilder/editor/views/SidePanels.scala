package mpbuilder.editor.views

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.Icons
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
              button(
                cls        := "mp-icon-btn mp-icon-btn-sm ve-panel-close",
                aria.label := "Close",
                onClick.run(ctrl.panel.set(None)),
                Icons(Icon.Close, 15)
              )
            ),
            p match
              case LeftPanel.Templates  => templatesPanel(ctrl)
              case LeftPanel.Cut        => cutPanel(ctrl)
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
                    button(
                      cls := "mp-btn mp-btn-primary mp-btn-sm",
                      onClick.run(ctrl.applyTemplate(key)),
                      child.text <-- ctrl.i18n.t("ve-templates-apply")
                    ),
                    button(
                      cls := "mp-btn mp-btn-secondary mp-btn-sm",
                      onClick.run(ctrl.confirmTemplate.set(None)),
                      child.text <-- ctrl.i18n.t("ve-cancel")
                    )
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

  // ── Cut (die-cut, kiss-cut & auto-contour) ───────────────────────────────

  private enum StandardShapeOption derives CanEqual:
    case CustomAuto, Square, Rounded, Circle, Pill, Polygon, Star, Heart, Arch, Badge

  private def cutPanel(ctrl: EditorController): Node =
    val state = ctrl.doc
      .combineLatest(ctrl.pageId)
      .combineLatest(ctrl.selection)
      .combineLatest(ctrl.language)
      .combineLatest(ctrl.removeSolidBg)
      .combineLatest(ctrl.autoContourStatus)
      .combineLatest(ctrl.previewCut)

    div(
      display.contents,
      child <-- state.map({ case ((((((d, pid), sel), lang), stripBg), acStatus), prevCut) =>
        val cutOpt          = d.format.cut
        val page            = d.page(pid).getOrElse(d.pages.head)
        val cs              = lang == Language.Cs
        val selectedImageId = sel.flatMap(page.element).collectFirst {
          case e @ DesignElement(_, _, ElementContent.Image(Some(_), _, _, _, _), _, _, _) => e.id
        }

        div(
          cls := "ve-stack", // 1. Cut mode (None / Die-cut / Kiss-cut)
          panelSection(
            ctrl.i18n.t("ve-cut-mode"),
            div(
              cls := "ve-seg",
              button(
                cls := (if cutOpt.isEmpty then "ve-seg-btn ve-seg-btn-active" else "ve-seg-btn"),
                onClick.run(ctrl.setCutSpec(None)),
                child.text <-- ctrl.i18n.t("ve-cut-none")
              ),
              button(
                cls := (if cutOpt.exists(_.kind == CutKind.ThruCut) then "ve-seg-btn ve-seg-btn-active"
                        else "ve-seg-btn"),
                onClick.run(cutOpt match
                  case Some(_) => ctrl.setCutKind(CutKind.ThruCut)
                  case None    => ctrl.setCutSpec(Some(CutSpec(CutKind.ThruCut, CutShape.Ellipse)))),
                child.text <-- ctrl.i18n.t("ve-cut-thru")
              ),
              button(
                cls := (if cutOpt.exists(_.kind == CutKind.KissCut) then "ve-seg-btn ve-seg-btn-active"
                        else "ve-seg-btn"),
                onClick.run(cutOpt match
                  case Some(_) => ctrl.setCutKind(CutKind.KissCut)
                  case None    => ctrl.setCutSpec(Some(CutSpec(CutKind.KissCut, CutShape.Rectangle(6.0))))),
                child.text <-- ctrl.i18n.t("ve-cut-kiss")
              )
            ),
            p(
              cls := "ve-hint",
              child.text <-- ctrl.i18n.t(
                cutOpt match
                  case None                                    => "ve-cut-mode-hint-none"
                  case Some(CutSpec(CutKind.ThruCut, _, _, _)) => "ve-cut-mode-hint-thru"
                  case Some(CutSpec(CutKind.KissCut, _, _, _)) => "ve-cut-mode-hint-kiss"
              )
            ),
            cutOpt match
              case Some(CutSpec(CutKind.KissCut, _, _, pad)) =>
                field(
                  ctrl.i18n.t("ve-cut-backing"),
                  div(
                    cls := "ve-row ve-row-tight",
                    slider(pad, 0, 15, 0.5, v => ctrl.setCutBackingPadding(v)),
                    span(cls := "ve-range-val", s"${fmt(pad)} mm")
                  )
                )
              case _ => emptyNode
          ),

          // 2. Cut shape: Auto-contour at top, standard shapes as a compact selector below
          cutOpt match
            case None       => emptyNode
            case Some(spec) =>
              val isAuto                         = spec.shape.isInstanceOf[CutShape.AutoContour]
              val activeStd: StandardShapeOption = spec.shape match
                case _: CutShape.AutoContour           => StandardShapeOption.CustomAuto
                case CutShape.Rectangle(r) if r <= 0.1 => StandardShapeOption.Square
                case _: CutShape.Rectangle             => StandardShapeOption.Rounded
                case CutShape.Ellipse                  => StandardShapeOption.Circle
                case CutShape.Pill                     => StandardShapeOption.Pill
                case _: CutShape.Polygon               => StandardShapeOption.Polygon
                case _: CutShape.Star                  => StandardShapeOption.Star
                case CutShape.Heart                    => StandardShapeOption.Heart
                case CutShape.Arch                     => StandardShapeOption.Arch
                case _: CutShape.ScallopedBadge        => StandardShapeOption.Badge

              val stdOptions: List[(StandardShapeOption, String)] =
                (if isAuto then
                   List(StandardShapeOption.CustomAuto -> (if cs then "— Vyberte standardní tvar —"
                                                           else "— Choose standard shape —"))
                 else Nil) ++
                  List(
                    StandardShapeOption.Circle  -> (if cs then "Kruh / elipsa" else "Circle / Ellipse"),
                    StandardShapeOption.Rounded -> (if cs then "Zaoblený obdélník" else "Rounded rectangle"),
                    StandardShapeOption.Square  -> (if cs then "Čtverec / obdélník" else "Square / Rectangle"),
                    StandardShapeOption.Pill    -> (if cs then "Pilulka" else "Pill"),
                    StandardShapeOption.Polygon -> (if cs then "Mnohoúhelník (šestiúhelník)" else "Polygon (Hexagon)"),
                    StandardShapeOption.Star    -> (if cs then "Hvězda" else "Star"),
                    StandardShapeOption.Heart   -> (if cs then "Srdce" else "Heart"),
                    StandardShapeOption.Arch    -> (if cs then "Oblouk" else "Arch"),
                    StandardShapeOption.Badge   -> (if cs then "Vroubkovaný odznak" else "Scalloped badge")
                  )

              def applyStandardShape(opt: StandardShapeOption): UIO[Unit] = opt match
                case StandardShapeOption.CustomAuto => ZIO.unit
                case StandardShapeOption.Square     => ctrl.setCutShape(CutShape.Rectangle(0.0))
                case StandardShapeOption.Rounded    => ctrl.setCutShape(CutShape.Rectangle(8.0))
                case StandardShapeOption.Circle     => ctrl.setCutShape(CutShape.Ellipse)
                case StandardShapeOption.Pill       => ctrl.setCutShape(CutShape.Pill)
                case StandardShapeOption.Polygon    => ctrl.setCutShape(CutShape.Polygon(6, 2.0))
                case StandardShapeOption.Star       => ctrl.setCutShape(CutShape.Star(5, 0.5))
                case StandardShapeOption.Heart      => ctrl.setCutShape(CutShape.Heart)
                case StandardShapeOption.Arch       => ctrl.setCutShape(CutShape.Arch)
                case StandardShapeOption.Badge      => ctrl.setCutShape(CutShape.ScallopedBadge(12))

              val borderFillHintKey = spec.borderFill match
                case BorderFill.Material  => "ve-cut-fill-hint-material"
                case BorderFill.FullBleed => "ve-cut-fill-hint-bleed"
                case _: BorderFill.Solid  => "ve-cut-fill-hint-solid"

              div(
                display.contents,
                panelSection(
                  ctrl.i18n.t("ve-cut-shape"),
                  // Auto-contour first as the primary sticker action
                  button(
                    cls          := (if isAuto then "ve-auto-cta ve-auto-cta-active" else "ve-auto-cta"),
                    aria.pressed := isAuto.toString,
                    onClick.run(
                      ctrl.enableAutoContour(
                        selectedImageId.map(ContourSource.Element(_)).getOrElse(ContourSource.WholePage)
                      )
                    ),
                    span(cls := "ve-auto-cta-icon", Icons(Icon.Sparkles, 18)),
                    div(
                      cls := "ve-auto-cta-text",
                      span(cls := "ve-auto-cta-title", child.text <-- ctrl.i18n.t("ve-cut-shape-auto")),
                      span(cls := "ve-auto-cta-sub", child.text <-- ctrl.i18n.t("ve-cut-auto-short"))
                    )
                  ),
                  // Compact standard shape selector with live glyph
                  field(
                    ctrl.i18n.t("ve-cut-standard-shape"),
                    div(
                      cls := "ve-row ve-shape-select-row",
                      span(
                        cls := "ve-shape-preview-glyph",
                        if isAuto then Icons(Icon.Scissors, 18) else cutShapeGlyph(spec.shape)
                      ),
                      selectBox[StandardShapeOption](stdOptions, activeStd, applyStandardShape)
                    )
                  ),
                  cutShapeControls(ctrl, spec.shape, selectedImageId, stripBg, acStatus)
                ),
                panelSection(
                  ctrl.i18n.t("ve-cut-border-fill"),
                  div(
                    cls := "ve-seg",
                    button(
                      cls := (if spec.borderFill == BorderFill.Material then "ve-seg-btn ve-seg-btn-active"
                              else "ve-seg-btn"),
                      onClick.run(ctrl.setCutBorderFill(BorderFill.Material)),
                      child.text <-- ctrl.i18n.t("ve-cut-fill-material")
                    ),
                    button(
                      cls := (if spec.borderFill == BorderFill.FullBleed then "ve-seg-btn ve-seg-btn-active"
                              else "ve-seg-btn"),
                      onClick.run(ctrl.setCutBorderFill(BorderFill.FullBleed)),
                      child.text <-- ctrl.i18n.t("ve-cut-fill-bleed")
                    ),
                    button(
                      cls := (if spec.borderFill.isInstanceOf[BorderFill.Solid] then "ve-seg-btn ve-seg-btn-active"
                              else "ve-seg-btn"),
                      onClick.run(ctrl.setCutBorderFill(BorderFill.Solid(DesignColor.White))),
                      child.text <-- ctrl.i18n.t("ve-cut-fill-solid")
                    )
                  ),
                  p(cls := "ve-hint", child.text <-- ctrl.i18n.t(borderFillHintKey)),
                  spec.borderFill match
                    case BorderFill.Solid(c) => colorPicker(Some(c), nc => ctrl.setCutBorderFill(BorderFill.Solid(nc)))
                    case _                   => emptyNode
                ),
                panelSection(
                  ctrl.i18n.t("ve-cut-preview-section"),
                  button(
                    cls := (if prevCut then "mp-btn mp-btn-primary mp-btn-sm ve-toggle-row"
                            else "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row"),
                    aria.pressed := prevCut.toString,
                    onClick.run(ctrl.togglePreviewCut),
                    Icons(Icon.Eye, 15),
                    span(child.text <-- ctrl.i18n.t(if prevCut then "ve-cut-preview-off" else "ve-cut-preview-on"))
                  ),
                  p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-cut-preview-hint"))
                )
              )
        )
      })
    )

  private def cutShapeControls(
      ctrl: EditorController,
      shape: CutShape,
      selectedImageId: Option[ElementId],
      stripBg: Boolean,
      acStatus: AutoContourStatus
  ): Node = shape match
    case CutShape.Rectangle(r) =>
      field(
        ctrl.i18n.t("ve-cut-corner-radius"),
        div(
          cls := "ve-row ve-row-tight",
          slider(r, 0, 25, 0.5, v => ctrl.setCutShape(CutShape.Rectangle(v))),
          span(cls := "ve-range-val", s"${fmt(r)} mm")
        )
      )
    case CutShape.Polygon(sides, r) =>
      div(
        cls := "ve-stack-xs",
        field(
          ctrl.i18n.t("ve-cut-sides"),
          div(
            cls := "ve-row ve-row-tight",
            slider(sides.toDouble, 3, 12, 1, v => ctrl.setCutShape(CutShape.Polygon(v.toInt, r))),
            span(cls := "ve-range-val", sides.toString)
          )
        ),
        field(
          ctrl.i18n.t("ve-cut-corner-radius"),
          div(
            cls := "ve-row ve-row-tight",
            slider(r, 0, 15, 0.5, v => ctrl.setCutShape(CutShape.Polygon(sides, v))),
            span(cls := "ve-range-val", s"${fmt(r)} mm")
          )
        )
      )
    case CutShape.Star(points, inner) =>
      div(
        cls := "ve-stack-xs",
        field(
          ctrl.i18n.t("ve-cut-star-points"),
          div(
            cls := "ve-row ve-row-tight",
            slider(points.toDouble, 4, 12, 1, v => ctrl.setCutShape(CutShape.Star(v.toInt, inner))),
            span(cls := "ve-range-val", points.toString)
          )
        ),
        field(
          ctrl.i18n.t("ve-cut-star-inner"),
          div(
            cls := "ve-row ve-row-tight",
            slider(inner, 0.25, 0.85, 0.05, v => ctrl.setCutShape(CutShape.Star(points, v))),
            span(cls := "ve-range-val", s"${math.round(inner * 100)}%")
          )
        )
      )
    case CutShape.ScallopedBadge(count) =>
      field(
        ctrl.i18n.t("ve-cut-scallops"),
        div(
          cls := "ve-row ve-row-tight",
          slider(count.toDouble, 8, 24, 2, v => ctrl.setCutShape(CutShape.ScallopedBadge(v.toInt))),
          span(cls := "ve-range-val", count.toString)
        )
      )
    case ac: CutShape.AutoContour =>
      val statusBadge: Node = acStatus match
        case AutoContourStatus.Idle | AutoContourStatus.Unavailable => emptyNode
        case AutoContourStatus.Tracing                              =>
          div(cls := "ve-check ve-check-info", span(child.text <-- ctrl.i18n.t("ve-cut-auto-status-tracing")))
        case AutoContourStatus.NoArtwork =>
          div(cls := "ve-check ve-check-warn", span(child.text <-- ctrl.i18n.t("ve-cut-auto-status-empty")))
        case AutoContourStatus.Ready(_, _, false) =>
          div(
            cls := "ve-stack-xs",
            div(cls := "ve-check ve-check-info", span(child.text <-- ctrl.i18n.t("ve-cut-auto-status-opaque"))),
            if !stripBg then
              button(
                cls := "mp-btn mp-btn-secondary mp-btn-sm",
                onClick.run(ctrl.setRemoveSolidBg(true)),
                Icons(Icon.Wand, 13),
                span(child.text <-- ctrl.i18n.t("ve-cut-auto-strip-bg"))
              )
            else emptyNode
          )
        case AutoContourStatus.Ready(1, _, true) =>
          div(
            cls := "ve-check ve-check-ok",
            Icons(Icon.CheckCircle, 14),
            span(child.text <-- ctrl.i18n.t("ve-cut-auto-status-ready"))
          )
        case AutoContourStatus.Ready(n, _, true) =>
          div(
            cls := "ve-stack-xs",
            div(
              cls := "ve-check ve-check-warn",
              Icons(Icon.AlertTriangle, 14),
              span(child.text <-- ctrl.i18n.t("ve-cut-auto-status-islands", Map("count" -> n.toString)))
            ),
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              onClick.run(ctrl.mergeAutoContourIslands),
              Icons(Icon.Plus, 13),
              span(child.text <-- ctrl.i18n.t("ve-cut-auto-merge-btn"))
            )
          )
      div(
        cls := "ve-stack-xs ve-auto-box",
        div(
          cls := "ve-seg",
          button(
            cls := (if ac.source == ContourSource.WholePage then "ve-seg-btn ve-seg-btn-active" else "ve-seg-btn"),
            onClick.run(ctrl.updateAutoContour(_.copy(source = ContourSource.WholePage), forceMask = true)),
            child.text <-- ctrl.i18n.t("ve-cut-auto-whole")
          ),
          button(
            cls := (if ac.source.isInstanceOf[ContourSource.Element] then "ve-seg-btn ve-seg-btn-active"
                    else "ve-seg-btn"),
            disabled := (selectedImageId.isEmpty && !ac.source.isInstanceOf[ContourSource.Element]),
            onClick.run(
              selectedImageId.fold(ZIO.unit: UIO[Unit])(id =>
                ctrl.updateAutoContour(_.copy(source = ContourSource.Element(id)), forceMask = true)
              )
            ),
            child.text <-- ctrl.i18n.t("ve-cut-auto-element")
          )
        ),
        field(
          ctrl.i18n.t("ve-cut-auto-offset"),
          div(
            cls := "ve-row ve-row-tight",
            slider(
              ac.offsetMm,
              0,
              10,
              0.5,
              v => ctrl.updateAutoContour(_.copy(offsetMm = v), coalesceKey = Some("ac-offset"))
            ),
            span(cls := "ve-range-val", s"${fmt(ac.offsetMm)} mm")
          )
        ),
        field(
          ctrl.i18n.t("ve-cut-auto-bridge"),
          div(
            cls := "ve-row ve-row-tight",
            slider(
              ac.bridgeGapsMm,
              0,
              8,
              0.5,
              v => ctrl.updateAutoContour(_.copy(bridgeGapsMm = v), coalesceKey = Some("ac-bridge"))
            ),
            span(cls := "ve-range-val", s"${fmt(ac.bridgeGapsMm)} mm")
          )
        ),
        field(
          ctrl.i18n.t("ve-cut-auto-smooth"),
          div(
            cls := "ve-row ve-row-tight",
            slider(
              ac.smoothingMm,
              0.1,
              1.5,
              0.05,
              v => ctrl.updateAutoContour(_.copy(smoothingMm = v), coalesceKey = Some("ac-smooth"))
            ),
            span(cls := "ve-range-val", s"${fmt(ac.smoothingMm, 2)} mm")
          )
        ),
        button(
          cls := (if ac.includeHoles then "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row ve-toggle-on"
                  else "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row"),
          onClick.run(ctrl.updateAutoContour(a => a.copy(includeHoles = !a.includeHoles))),
          Icons(if ac.includeHoles then Icon.CheckCircle else Icon.Plus, 13),
          span(child.text <-- ctrl.i18n.t("ve-cut-auto-holes"))
        ),
        button(
          cls := (if stripBg then "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row ve-toggle-on"
                  else "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row"),
          onClick.run(ctrl.setRemoveSolidBg(!stripBg)),
          Icons(if stripBg then Icon.CheckCircle else Icon.Wand, 13),
          span(child.text <-- ctrl.i18n.t("ve-cut-auto-strip-bg"))
        ),
        button(
          cls := "mp-btn mp-btn-secondary mp-btn-sm",
          onClick.run(ctrl.retraceAutoContour(forceMask = true)),
          Icons(Icon.Refresh, 14),
          span(child.text <-- ctrl.i18n.t("ve-cut-auto-retrace"))
        ),
        statusBadge
      )
    case _ => emptyNode

  private def cutShapeGlyph(shape: CutShape): Node =
    val path = CutGeometry.shapePath(shape, Rect(4, 4, 32, 32))
    val d    = CutGeometry.toSvgPathD(path, scale = 1.0)
    svg.svg(
      svg.viewBox := "0 0 40 40",
      svg.width   := "22",
      svg.height  := "22",
      svg.path(svg.d := d, svg.fill := "none", svg.stroke := "currentColor", svg.strokeWidth := "2.4")
    )

  // ── Text ─────────────────────────────────────────────────────────────────

  private def textPanel(ctrl: EditorController): Node =
    div(
      cls := "ve-stack",
      button(
        cls := "ve-text-preset ve-text-preset-h",
        onClick.run(ctrl.addText(TextPreset.Heading)),
        child.text <-- ctrl.i18n.t("ve-text-add-heading")
      ),
      button(
        cls := "ve-text-preset ve-text-preset-s",
        onClick.run(ctrl.addText(TextPreset.Subheading)),
        child.text <-- ctrl.i18n.t("ve-text-add-subheading")
      ),
      button(
        cls := "ve-text-preset ve-text-preset-b",
        onClick.run(ctrl.addText(TextPreset.Body)),
        child.text <-- ctrl.i18n.t("ve-text-add-body")
      ),
      button(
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
      button(
        cls                               := "mp-btn mp-btn-primary ve-upload-btn",
        dataAttr(EditorBridge.UploadAttr) := "true",
        Icons(Icon.Upload, 16),
        span(child.text <-- ctrl.i18n.t("ve-photos-upload"))
      ),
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
      button(
        cls := "mp-btn mp-btn-secondary mp-btn-sm",
        onClick.run(ctrl.addPhotoSlot),
        Icons(Icon.Plus, 14),
        span(child.text <-- ctrl.i18n.t("ve-photos-add-slot"))
      )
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
        button(
          cls := "mp-btn mp-btn-secondary mp-btn-sm",
          onClick.run(ctrl.addCalendar),
          Icons(Icon.Calendar, 15),
          span(child.text <-- ctrl.i18n.t("ve-elements-add-calendar"))
        )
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
    div(
      display.contents,
      child <-- ctrl.currentPage.map({ pageOpt =>
        val current = pageOpt.map(_.background) match
          case Some(Fill.Solid(c)) => Some(c)
          case _                   => None
        div(
          cls := "ve-stack",
          panelSection(
            ctrl.i18n.t("ve-bg-color"),
            colorPicker(current, c => ctrl.setBackground(Fill.Solid(c), allPages = false))
          ),
          panelSection(
            ctrl.i18n.t("ve-bg-gradients"),
            div(
              cls := "ve-gradient-grid",
              gradients.map { case (from, to, angle) =>
                button(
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
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              onClick.run(ctrl.setBackground(Fill.Solid(DesignColor.White), allPages = false)),
              child.text <-- ctrl.i18n.t("ve-bg-reset")
            ),
            button(
              cls := "mp-btn mp-btn-secondary mp-btn-sm",
              onClick.run(pageOpt.fold(ZIO.unit: UIO[Unit])(p => ctrl.setBackground(p.background, allPages = true))),
              child.text <-- ctrl.i18n.t("ve-bg-apply-all")
            )
          )
        )
      })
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
