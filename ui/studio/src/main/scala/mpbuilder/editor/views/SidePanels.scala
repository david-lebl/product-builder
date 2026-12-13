package mpbuilder.editor.views

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import kyo.UI.*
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

  def rail(ctrl: EditorController): UI =
    ctrl.panel.render { current =>
      nav
        .cssClass("ve-rail")
        .aria("label", "Tools")(
          tabs.map { case (p, icon, key) =>
            val active = current.contains(p)
            button
              .cssClass(if active then "ve-rail-btn ve-rail-btn-active" else "ve-rail-btn")
              .aria("pressed", active.toString)
              .onClick(ctrl.panel.set(if active then None else Some(p)))(
                Icons(icon, 20),
                span(ctrl.i18n.t(key))
              )
          }*
        )
    }

  def panel(ctrl: EditorController): UI =
    ctrl.panel.render {
      case None    => UI.empty
      case Some(p) =>
        aside.cssClass("ve-panel")(
          div.cssClass("ve-panel-head")(
            h3(ctrl.i18n.t(tabs.find(_._1 == p).map(_._3).getOrElse("ve-tab-text"))).cssClass("ve-panel-title"),
            button
              .cssClass("mp-icon-btn mp-icon-btn-sm ve-panel-close")
              .aria("label", "Close")
              .onClick(ctrl.panel.set(None))(Icons(Icon.Close, 15))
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
    }

  private def aside = UI.section

  // ── Templates ────────────────────────────────────────────────────────────

  private def templatesPanel(ctrl: EditorController): UI =
    ctrl.doc.map(_.product.kind).combineLatest(ctrl.language).combineLatest(ctrl.confirmTemplate).render {
      case ((kind, lang), pending) =>
        val templates = DesignTemplates.forKind(kind)
        div.cssClass("ve-stack")(
          p(ctrl.i18n.t("ve-templates-hint")).cssClass("ve-hint"),
          pending match
            case Some(key) =>
              div.cssClass("ve-confirm")(
                p(ctrl.i18n.t("ve-templates-confirm")),
                div.cssClass("ve-row")(
                  button
                    .cssClass("mp-btn mp-btn-primary mp-btn-sm")
                    .onClick(ctrl.applyTemplate(key))(ctrl.i18n.t("ve-templates-apply")),
                  button
                    .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                    .onClick(ctrl.confirmTemplate.set(None))(ctrl.i18n.t("ve-cancel"))
                )
              )
            case None => UI.empty,
          if templates.isEmpty then p(ctrl.i18n.t("ve-templates-none")).cssClass("ve-hint")
          else
            div.cssClass("ve-template-grid")(
              templates.map { t =>
                val docPreview = DesignTemplates.instantiate(t, TemplateContext(lang, 2027))
                button
                  .cssClass("ve-template-card")
                  .onClick(ctrl.confirmTemplate.set(Some(t.key)))(
                    pageArt(
                      DesignSvg.renderPage(
                        docPreview,
                        docPreview.pages.head,
                        RenderOptions(_ => None, RenderMode.Preview, s"tp-${t.key}", clipToTrim = true)
                      )
                    ),
                    span(t.name(lang)).cssClass("ve-template-name")
                  )
              }*
            )
        )
    }

  // ── Cut (die-cut, kiss-cut & auto-contour) ───────────────────────────────

  private enum StandardShapeOption derives CanEqual:
    case CustomAuto, Square, Rounded, Circle, Pill, Polygon, Star, Heart, Arch, Badge

  private def cutPanel(ctrl: EditorController): UI =
    val state = ctrl.doc
      .combineLatest(ctrl.pageId)
      .combineLatest(ctrl.selection)
      .combineLatest(ctrl.language)
      .combineLatest(ctrl.removeSolidBg)
      .combineLatest(ctrl.autoContourStatus)
      .combineLatest(ctrl.previewCut)

    state.render { case ((((((d, pid), sel), lang), stripBg), acStatus), prevCut) =>
      val cutOpt          = d.format.cut
      val page            = d.page(pid).getOrElse(d.pages.head)
      val cs              = lang == Language.Cs
      val selectedImageId = sel.flatMap(page.element).collectFirst {
        case e @ DesignElement(_, _, ElementContent.Image(Some(_), _, _, _, _), _, _, _) => e.id
      }

      div.cssClass("ve-stack")(
        // 1. Cut mode (None / Die-cut / Kiss-cut)
        panelSection(
          ctrl.i18n.t("ve-cut-mode"),
          div.cssClass("ve-seg")(
            button
              .cssClass(if cutOpt.isEmpty then "ve-seg-btn ve-seg-btn-active" else "ve-seg-btn")
              .onClick(ctrl.setCutSpec(None))(ctrl.i18n.t("ve-cut-none")),
            button
              .cssClass(if cutOpt.exists(_.kind == CutKind.ThruCut) then "ve-seg-btn ve-seg-btn-active"
              else "ve-seg-btn")
              .onClick(cutOpt match
                case Some(_) => ctrl.setCutKind(CutKind.ThruCut)
                case None    => ctrl.setCutSpec(Some(CutSpec(CutKind.ThruCut, CutShape.Ellipse))))(
                ctrl.i18n.t("ve-cut-thru")
              ),
            button
              .cssClass(if cutOpt.exists(_.kind == CutKind.KissCut) then "ve-seg-btn ve-seg-btn-active"
              else "ve-seg-btn")
              .onClick(cutOpt match
                case Some(_) => ctrl.setCutKind(CutKind.KissCut)
                case None    => ctrl.setCutSpec(Some(CutSpec(CutKind.KissCut, CutShape.Rectangle(6.0)))))(
                ctrl.i18n.t("ve-cut-kiss")
              )
          ),
          p(
            ctrl.i18n.t(
              cutOpt match
                case None                                    => "ve-cut-mode-hint-none"
                case Some(CutSpec(CutKind.ThruCut, _, _, _)) => "ve-cut-mode-hint-thru"
                case Some(CutSpec(CutKind.KissCut, _, _, _)) => "ve-cut-mode-hint-kiss"
            )
          ).cssClass("ve-hint"),
          cutOpt match
            case Some(CutSpec(CutKind.KissCut, _, _, pad)) =>
              field(
                ctrl.i18n.t("ve-cut-backing"),
                div.cssClass("ve-row ve-row-tight")(
                  slider(pad, 0, 15, 0.5, v => ctrl.setCutBackingPadding(v)),
                  span(s"${fmt(pad)} mm").cssClass("ve-range-val")
                )
              )
            case _ => UI.empty
        ),

        // 2. Cut shape: Auto-contour at top, standard shapes as a compact selector below
        cutOpt match
          case None       => UI.empty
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

            def applyStandardShape(opt: StandardShapeOption): Unit < Async = opt match
              case StandardShapeOption.CustomAuto => Kyo.unit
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

            UI.fragment(
              panelSection(
                ctrl.i18n.t("ve-cut-shape"),
                // Auto-contour first as the primary sticker action
                button
                  .cssClass(if isAuto then "ve-auto-cta ve-auto-cta-active" else "ve-auto-cta")
                  .aria("pressed", isAuto.toString)
                  .onClick(
                    ctrl.enableAutoContour(
                      selectedImageId.map(ContourSource.Element(_)).getOrElse(ContourSource.WholePage)
                    )
                  )(
                    span.cssClass("ve-auto-cta-icon")(Icons(Icon.Sparkles, 18)),
                    div.cssClass("ve-auto-cta-text")(
                      span(ctrl.i18n.t("ve-cut-shape-auto")).cssClass("ve-auto-cta-title"),
                      span(ctrl.i18n.t("ve-cut-auto-short")).cssClass("ve-auto-cta-sub")
                    )
                  ),
                // Compact standard shape selector with live glyph
                field(
                  ctrl.i18n.t("ve-cut-standard-shape"),
                  div.cssClass("ve-row ve-shape-select-row")(
                    span.cssClass("ve-shape-preview-glyph")(
                      if isAuto then Icons(Icon.Scissors, 18) else cutShapeGlyph(spec.shape)
                    ),
                    selectBox[StandardShapeOption](stdOptions, activeStd, applyStandardShape)
                  )
                ),
                cutShapeControls(ctrl, spec.shape, selectedImageId, stripBg, acStatus)
              ),
              panelSection(
                ctrl.i18n.t("ve-cut-border-fill"),
                div.cssClass("ve-seg")(
                  button
                    .cssClass(if spec.borderFill == BorderFill.Material then "ve-seg-btn ve-seg-btn-active"
                    else "ve-seg-btn")
                    .onClick(ctrl.setCutBorderFill(BorderFill.Material))(ctrl.i18n.t("ve-cut-fill-material")),
                  button
                    .cssClass(if spec.borderFill == BorderFill.FullBleed then "ve-seg-btn ve-seg-btn-active"
                    else "ve-seg-btn")
                    .onClick(ctrl.setCutBorderFill(BorderFill.FullBleed))(ctrl.i18n.t("ve-cut-fill-bleed")),
                  button
                    .cssClass(if spec.borderFill.isInstanceOf[BorderFill.Solid] then "ve-seg-btn ve-seg-btn-active"
                    else "ve-seg-btn")
                    .onClick(ctrl.setCutBorderFill(BorderFill.Solid(DesignColor.White)))(
                      ctrl.i18n.t("ve-cut-fill-solid")
                    )
                ),
                p(ctrl.i18n.t(borderFillHintKey)).cssClass("ve-hint"),
                spec.borderFill match
                  case BorderFill.Solid(c) => colorPicker(Some(c), nc => ctrl.setCutBorderFill(BorderFill.Solid(nc)))
                  case _                   => UI.empty
              ),
              panelSection(
                ctrl.i18n.t("ve-cut-preview-section"),
                button
                  .cssClass(if prevCut then "mp-btn mp-btn-primary mp-btn-sm ve-toggle-row"
                  else "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row")
                  .aria("pressed", prevCut.toString)
                  .onClick(ctrl.togglePreviewCut)(
                    Icons(Icon.Eye, 15),
                    span(ctrl.i18n.t(if prevCut then "ve-cut-preview-off" else "ve-cut-preview-on"))
                  ),
                p(ctrl.i18n.t("ve-cut-preview-hint")).cssClass("ve-hint")
              )
            )
      )
    }

  private def cutShapeControls(
      ctrl: EditorController,
      shape: CutShape,
      selectedImageId: Option[ElementId],
      stripBg: Boolean,
      acStatus: AutoContourStatus
  ): UI = shape match
    case CutShape.Rectangle(r) =>
      field(
        ctrl.i18n.t("ve-cut-corner-radius"),
        div.cssClass("ve-row ve-row-tight")(
          slider(r, 0, 25, 0.5, v => ctrl.setCutShape(CutShape.Rectangle(v))),
          span(s"${fmt(r)} mm").cssClass("ve-range-val")
        )
      )
    case CutShape.Polygon(sides, r) =>
      div.cssClass("ve-stack-xs")(
        field(
          ctrl.i18n.t("ve-cut-sides"),
          div.cssClass("ve-row ve-row-tight")(
            slider(sides.toDouble, 3, 12, 1, v => ctrl.setCutShape(CutShape.Polygon(v.toInt, r))),
            span(sides.toString).cssClass("ve-range-val")
          )
        ),
        field(
          ctrl.i18n.t("ve-cut-corner-radius"),
          div.cssClass("ve-row ve-row-tight")(
            slider(r, 0, 15, 0.5, v => ctrl.setCutShape(CutShape.Polygon(sides, v))),
            span(s"${fmt(r)} mm").cssClass("ve-range-val")
          )
        )
      )
    case CutShape.Star(points, inner) =>
      div.cssClass("ve-stack-xs")(
        field(
          ctrl.i18n.t("ve-cut-star-points"),
          div.cssClass("ve-row ve-row-tight")(
            slider(points.toDouble, 4, 12, 1, v => ctrl.setCutShape(CutShape.Star(v.toInt, inner))),
            span(points.toString).cssClass("ve-range-val")
          )
        ),
        field(
          ctrl.i18n.t("ve-cut-star-inner"),
          div.cssClass("ve-row ve-row-tight")(
            slider(inner, 0.25, 0.85, 0.05, v => ctrl.setCutShape(CutShape.Star(points, v))),
            span(s"${math.round(inner * 100)}%").cssClass("ve-range-val")
          )
        )
      )
    case CutShape.ScallopedBadge(count) =>
      field(
        ctrl.i18n.t("ve-cut-scallops"),
        div.cssClass("ve-row ve-row-tight")(
          slider(count.toDouble, 8, 24, 2, v => ctrl.setCutShape(CutShape.ScallopedBadge(v.toInt))),
          span(count.toString).cssClass("ve-range-val")
        )
      )
    case ac: CutShape.AutoContour =>
      val statusBadge: UI = acStatus match
        case AutoContourStatus.Idle | AutoContourStatus.Unavailable => UI.empty
        case AutoContourStatus.Tracing                              =>
          div.cssClass("ve-check ve-check-info")(span(ctrl.i18n.t("ve-cut-auto-status-tracing")))
        case AutoContourStatus.NoArtwork =>
          div.cssClass("ve-check ve-check-warn")(span(ctrl.i18n.t("ve-cut-auto-status-empty")))
        case AutoContourStatus.Ready(_, _, false) =>
          div.cssClass("ve-stack-xs")(
            div.cssClass("ve-check ve-check-info")(span(ctrl.i18n.t("ve-cut-auto-status-opaque"))),
            if !stripBg then
              button
                .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                .onClick(ctrl.setRemoveSolidBg(true))(
                  Icons(Icon.Wand, 13),
                  span(ctrl.i18n.t("ve-cut-auto-strip-bg"))
                )
            else UI.empty
          )
        case AutoContourStatus.Ready(1, _, true) =>
          div.cssClass("ve-check ve-check-ok")(
            Icons(Icon.CheckCircle, 14),
            span(ctrl.i18n.t("ve-cut-auto-status-ready"))
          )
        case AutoContourStatus.Ready(n, _, true) =>
          div.cssClass("ve-stack-xs")(
            div.cssClass("ve-check ve-check-warn")(
              Icons(Icon.AlertTriangle, 14),
              span(ctrl.i18n.t("ve-cut-auto-status-islands", Dict("count" -> n.toString)))
            ),
            button
              .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
              .onClick(ctrl.mergeAutoContourIslands)(
                Icons(Icon.Plus, 13),
                span(ctrl.i18n.t("ve-cut-auto-merge-btn"))
              )
          )
      div.cssClass("ve-stack-xs ve-auto-box")(
        div.cssClass("ve-seg")(
          button
            .cssClass(if ac.source == ContourSource.WholePage then "ve-seg-btn ve-seg-btn-active" else "ve-seg-btn")
            .onClick(ctrl.updateAutoContour(_.copy(source = ContourSource.WholePage), forceMask = true))(
              ctrl.i18n.t("ve-cut-auto-whole")
            ),
          button
            .cssClass(if ac.source.isInstanceOf[ContourSource.Element] then "ve-seg-btn ve-seg-btn-active"
            else "ve-seg-btn")
            .disabled(selectedImageId.isEmpty && !ac.source.isInstanceOf[ContourSource.Element])
            .onClick(
              selectedImageId.fold(Kyo.unit: Unit < Async)(id =>
                ctrl.updateAutoContour(_.copy(source = ContourSource.Element(id)), forceMask = true)
              )
            )(
              ctrl.i18n.t("ve-cut-auto-element")
            )
        ),
        field(
          ctrl.i18n.t("ve-cut-auto-offset"),
          div.cssClass("ve-row ve-row-tight")(
            slider(
              ac.offsetMm,
              0,
              10,
              0.5,
              v => ctrl.updateAutoContour(_.copy(offsetMm = v), coalesceKey = Some("ac-offset"))
            ),
            span(s"${fmt(ac.offsetMm)} mm").cssClass("ve-range-val")
          )
        ),
        field(
          ctrl.i18n.t("ve-cut-auto-bridge"),
          div.cssClass("ve-row ve-row-tight")(
            slider(
              ac.bridgeGapsMm,
              0,
              8,
              0.5,
              v => ctrl.updateAutoContour(_.copy(bridgeGapsMm = v), coalesceKey = Some("ac-bridge"))
            ),
            span(s"${fmt(ac.bridgeGapsMm)} mm").cssClass("ve-range-val")
          )
        ),
        field(
          ctrl.i18n.t("ve-cut-auto-smooth"),
          div.cssClass("ve-row ve-row-tight")(
            slider(
              ac.smoothingMm,
              0.1,
              1.5,
              0.05,
              v => ctrl.updateAutoContour(_.copy(smoothingMm = v), coalesceKey = Some("ac-smooth"))
            ),
            span(s"${fmt(ac.smoothingMm, 2)} mm").cssClass("ve-range-val")
          )
        ),
        button
          .cssClass(if ac.includeHoles then "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row ve-toggle-on"
          else "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row")
          .onClick(ctrl.updateAutoContour(a => a.copy(includeHoles = !a.includeHoles)))(
            Icons(if ac.includeHoles then Icon.CheckCircle else Icon.Plus, 13),
            span(ctrl.i18n.t("ve-cut-auto-holes"))
          ),
        button
          .cssClass(if stripBg then "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row ve-toggle-on"
          else "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row")
          .onClick(ctrl.setRemoveSolidBg(!stripBg))(
            Icons(if stripBg then Icon.CheckCircle else Icon.Wand, 13),
            span(ctrl.i18n.t("ve-cut-auto-strip-bg"))
          ),
        button
          .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
          .onClick(ctrl.retraceAutoContour(forceMask = true))(
            Icons(Icon.Refresh, 14),
            span(ctrl.i18n.t("ve-cut-auto-retrace"))
          ),
        statusBadge
      )
    case _ => UI.empty

  private def cutShapeGlyph(shape: CutShape): UI =
    val path = CutGeometry.shapePath(shape, Rect(4, 4, 32, 32))
    val d    = CutGeometry.toSvgPathD(path, scale = 1.0)
    Svg.svg
      .viewBox(Svg.ViewBox(0, 0, 40, 40))
      .width(22)
      .height(22)(
        Svg.path.d(Svg.PathData.raw(d)).fill(Svg.Paint.None).stroke(Svg.Paint.CurrentColor).strokeWidth(2.4)
      )

  // ── Text ─────────────────────────────────────────────────────────────────

  private def textPanel(ctrl: EditorController): UI =
    div.cssClass("ve-stack")(
      button
        .cssClass("ve-text-preset ve-text-preset-h")
        .onClick(ctrl.addText(TextPreset.Heading))(ctrl.i18n.t("ve-text-add-heading")),
      button
        .cssClass("ve-text-preset ve-text-preset-s")
        .onClick(ctrl.addText(TextPreset.Subheading))(ctrl.i18n.t("ve-text-add-subheading")),
      button
        .cssClass("ve-text-preset ve-text-preset-b")
        .onClick(ctrl.addText(TextPreset.Body))(ctrl.i18n.t("ve-text-add-body")),
      button
        .cssClass("ve-text-preset ve-text-preset-script")
        .onClick(ctrl.addText(TextPreset.Script))(ctrl.i18n.t("ve-text-add-script")),
      p(ctrl.i18n.t("ve-text-hint")).cssClass("ve-hint")
    )

  // ── Photos ───────────────────────────────────────────────────────────────

  private def photosPanel(ctrl: EditorController): UI =
    div.cssClass("ve-stack")(
      button
        .cssClass("mp-btn mp-btn-primary ve-upload-btn")
        .data(EditorBridge.UploadAttr, "true")(Icons(Icon.Upload, 16), span(ctrl.i18n.t("ve-photos-upload"))),
      p(ctrl.i18n.t("ve-photos-hint")).cssClass("ve-hint"),
      ctrl.doc.map(_.assets).combineLatest(ctrl.assetUrls).combineLatest(ctrl.doc.map(_.usedAssetIds)).render {
        case ((assets, urls), used) =>
          if assets.isEmpty then
            div.cssClass("ve-empty-photos")(Icons(Icon.Image, 28), p(ctrl.i18n.t("ve-photos-empty")))
          else
            div.cssClass("ve-photo-grid")(
              assets.map { a =>
                val url = urls.get(a.id)
                button
                  .cssClass("ve-photo")
                  .data(EditorBridge.PhotoAttr, a.id.value)
                  .aria("label", a.fileName)
                  .onClick(ctrl.placePhoto(a.id))(
                    url match
                      case Some(u) => img(ImgSrc.Path(u), a.fileName).cssClass("ve-photo-img")
                      case None    => Icons(Icon.Image, 20),
                    if used.contains(a.id) then span(Icons(Icon.Check, 12)).cssClass("ve-photo-used") else UI.empty,
                    span(s"${a.pixelWidth}×${a.pixelHeight}").cssClass("ve-photo-meta")
                  )
              }*
            )
      },
      button
        .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
        .onClick(ctrl.addPhotoSlot)(Icons(Icon.Plus, 14), span(ctrl.i18n.t("ve-photos-add-slot")))
    )

  // ── Elements (shapes, clipart, calendar) ─────────────────────────────────

  private def elementsPanel(ctrl: EditorController): UI =
    val shapes = List(
      ShapeKind.Rectangle -> "ve-shape-rect",
      ShapeKind.Ellipse   -> "ve-shape-ellipse",
      ShapeKind.Triangle  -> "ve-shape-triangle",
      ShapeKind.Line      -> "ve-shape-line"
    )
    div.cssClass("ve-stack")(
      panelSection(
        ctrl.i18n.t("ve-elements-shapes"),
        div.cssClass("ve-shape-grid")(
          shapes.map { case (kind, key) =>
            button
              .cssClass("ve-shape-btn")
              .aria("label", key)
              .onClick(ctrl.addShape(kind))(shapeGlyph(kind), span(ctrl.i18n.t(key)))
          }*
        )
      ),
      panelSection(
        ctrl.i18n.t("ve-elements-clipart"),
        div.cssClass("ve-clipart-grid")(
          ClipartKind.values.toList.map { kind =>
            button
              .cssClass("ve-clipart-btn")
              .aria("label", kind.toString)
              .onClick(ctrl.addClipart(kind))(
                Svg.svg
                  .viewBox(Svg.ViewBox(0, 0, 100, 100))
                  .width(34)
                  .height(34)(
                    Svg.path
                      .d(Svg.PathData.raw(Clipart.path(kind)))
                      .fill(Svg.Paint.CurrentColor)
                      .fillRule(if Clipart.evenOdd(kind) then Svg.FillRule.EvenOdd else Svg.FillRule.NonZero)
                  )
              )
          }*
        )
      ),
      panelSection(
        ctrl.i18n.t("ve-elements-calendar"),
        button
          .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
          .onClick(ctrl.addCalendar)(Icons(Icon.Calendar, 15), span(ctrl.i18n.t("ve-elements-add-calendar")))
      )
    )

  private def shapeGlyph(kind: ShapeKind): UI =
    val shape: Svg.SvgChild = kind match
      case ShapeKind.Rectangle => Svg.rect.x(4).y(8).width(32).height(24).rx(3).fill(Svg.Paint.CurrentColor)
      case ShapeKind.Ellipse   => Svg.ellipse.cx(20).cy(20).rx(16).ry(13).fill(Svg.Paint.CurrentColor)
      case ShapeKind.Triangle  =>
        Svg.polygon.points(Svg.Points((20.0, 5.0), (36.0, 34.0), (4.0, 34.0))).fill(Svg.Paint.CurrentColor)
      case ShapeKind.Line => Svg.line.x1(4).y1(20).x2(36).y2(20).stroke(Svg.Paint.CurrentColor).strokeWidth(3.0)
    Svg.svg.viewBox(Svg.ViewBox(0, 0, 40, 40)).width(30).height(30)(shape)

  // ── Background ───────────────────────────────────────────────────────────

  private val gradients: List[(String, String, Double)] = List(
    ("#1e1b4b", "#4f46e5", 35),
    ("#f97316", "#db2777", 120),
    ("#0284c7", "#14b8a6", 60),
    ("#fef3c7", "#fde68a", 90),
    ("#111827", "#374151", 90),
    ("#f5efe6", "#e7d8c2", 45)
  )

  private def backgroundPanel(ctrl: EditorController): UI =
    ctrl.currentPage.render { pageOpt =>
      val current = pageOpt.map(_.background) match
        case Some(Fill.Solid(c)) => Some(c)
        case _                   => None
      div.cssClass("ve-stack")(
        panelSection(
          ctrl.i18n.t("ve-bg-color"),
          colorPicker(current, c => ctrl.setBackground(Fill.Solid(c), allPages = false))
        ),
        panelSection(
          ctrl.i18n.t("ve-bg-gradients"),
          div.cssClass("ve-gradient-grid")(
            gradients.map { case (from, to, angle) =>
              button
                .cssClass("ve-gradient-btn")
                .aria("label", s"$from → $to")
                .style(
                  Style.bgGradient(
                    Style.GradientDirection.toBottomRight,
                    (Style.Color.hex(from).getOrElse(Style.Color.white), 0.pct),
                    (Style.Color.hex(to).getOrElse(Style.Color.black), 100.pct)
                  )
                )
                .onClick(
                  ctrl.setBackground(
                    Fill.Gradient(DesignColor.unsafe(from), DesignColor.unsafe(to), angle),
                    allPages = false
                  )
                )
            }*
          )
        ),
        div.cssClass("ve-row")(
          button
            .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
            .onClick(ctrl.setBackground(Fill.Solid(DesignColor.White), allPages = false))(ctrl.i18n.t("ve-bg-reset")),
          button
            .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
            .onClick(pageOpt.fold(Kyo.unit: Unit < Async)(p => ctrl.setBackground(p.background, allPages = true)))(
              ctrl.i18n.t("ve-bg-apply-all")
            )
        )
      )
    }

  // ── Layouts ──────────────────────────────────────────────────────────────

  private def layoutsPanel(ctrl: EditorController): UI =
    val layouts = List(
      PageLayout.FullBleed        -> "ve-layout-full",
      PageLayout.Framed           -> "ve-layout-framed",
      PageLayout.TwoColumns       -> "ve-layout-two-cols",
      PageLayout.TwoRows          -> "ve-layout-two-rows",
      PageLayout.Grid4            -> "ve-layout-grid4",
      PageLayout.PhotoWithCaption -> "ve-layout-caption"
    )
    ctrl.doc.map(_.format).render { fmt =>
      div.cssClass("ve-stack")(
        p(ctrl.i18n.t("ve-layouts-hint")).cssClass("ve-hint"),
        div.cssClass("ve-layout-grid")(
          layouts.map { case (layout, key) =>
            val b            = fmt.bleedBox
            val slots        = PageLayouts.slots(layout, fmt) ++ PageLayouts.caption(layout, fmt).toList
            val captionFrame = PageLayouts.caption(layout, fmt)
            button
              .cssClass("ve-layout-btn")
              .aria("label", key)
              .onClick(ctrl.applyLayout(layout))(
                Svg.svg
                  .viewBox(Svg.ViewBox(b.x, b.y, b.width, b.height))
                  .cssClass("ve-layout-glyph")(
                    (Svg.rect.x(b.x).y(b.y).width(b.width).height(b.height).cssClass("ve-layout-page") +:
                      slots.map { s =>
                        val isCaption = captionFrame.contains(s)
                        Svg.rect
                          .x(s.x)
                          .y(s.y)
                          .width(s.width)
                          .height(s.height)
                          .cssClass(if isCaption then "ve-layout-caption" else "ve-layout-slot")
                      })*
                  ),
                span(ctrl.i18n.t(key))
              )
          }*
        )
      )
    }
