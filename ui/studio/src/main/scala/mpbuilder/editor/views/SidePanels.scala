package mpbuilder.editor.views

import kyo.*
import kyo.UI.*
import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{Button, Icons, SelectField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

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
            closeButton(ctrl.i18n, ctrl.panel.set(None)).ui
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
                  Button(ctrl.i18n.t("ve-templates-apply")).primary.small.onClick(ctrl.applyTemplate(key)).ui,
                  Button(ctrl.i18n.t("ve-cancel")).small.onClick(ctrl.confirmTemplate.set(None)).ui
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

  private enum StandardShape(val cs: String, val en: String) derives CanEqual:
    /** The shape is an auto-contour; choosing this changes nothing. */
    case NotStandard extends StandardShape("— Vyberte standardní tvar —", "— Choose standard shape —")
    case Circle      extends StandardShape("Kruh / elipsa", "Circle / Ellipse")
    case Rounded     extends StandardShape("Zaoblený obdélník", "Rounded rectangle")
    case Square      extends StandardShape("Čtverec / obdélník", "Square / Rectangle")
    case Pill        extends StandardShape("Pilulka", "Pill")
    case Polygon     extends StandardShape("Mnohoúhelník (šestiúhelník)", "Polygon (Hexagon)")
    case Star        extends StandardShape("Hvězda", "Star")
    case Heart       extends StandardShape("Srdce", "Heart")
    case Arch        extends StandardShape("Oblouk", "Arch")
    case Badge       extends StandardShape("Vroubkovaný odznak", "Scalloped badge")

    /** The cut this choice starts with. */
    def cut: Option[CutShape] = this match
      case NotStandard => None
      case Circle      => Some(CutShape.Ellipse)
      case Rounded     => Some(CutShape.Rectangle(8.0))
      case Square      => Some(CutShape.Rectangle(0.0))
      case Pill        => Some(CutShape.Pill)
      case Polygon     => Some(CutShape.Polygon(6, 2.0))
      case Star        => Some(CutShape.Star(5, 0.5))
      case Heart       => Some(CutShape.Heart)
      case Arch        => Some(CutShape.Arch)
      case Badge       => Some(CutShape.ScallopedBadge(12))

  private object StandardShape:
    def of(shape: CutShape): StandardShape = shape match
      case _: CutShape.AutoContour           => NotStandard
      case CutShape.Rectangle(r) if r <= 0.1 => Square
      case _: CutShape.Rectangle             => Rounded
      case CutShape.Ellipse                  => Circle
      case CutShape.Pill                     => Pill
      case _: CutShape.Polygon               => Polygon
      case _: CutShape.Star                  => Star
      case CutShape.Heart                    => Heart
      case CutShape.Arch                     => Arch
      case _: CutShape.ScallopedBadge        => Badge

  private def cutPanel(ctrl: EditorController): UI =
    val cut = ctrl.doc.mapDistinct(_.format.cut)
    div.cssClass("ve-stack")(
      cut.render(cutModeSection(ctrl, _)),
      cut.mapDistinct(_.isDefined).render {
        case false => UI.empty: UI
        case true  =>
          // The fallback is never seen: without a cut these sections are gone.
          val spec = cut.map(_.getOrElse(CutSpec(CutKind.ThruCut, CutShape.Ellipse)))
          UI.fragment(
            cutShapeSection(ctrl, spec.mapDistinct(_.shape)),
            spec.mapDistinct(_.borderFill).render(cutBorderSection(ctrl, _)),
            panelSection(
              ctrl.i18n.t("ve-cut-preview-section"),
              Button(
                ctrl.previewCut
                  .combineLatest(ctrl.i18n.t("ve-cut-preview-off"))
                  .combineLatest(ctrl.i18n.t("ve-cut-preview-on"))
                  .map { case ((on, hide), show) => if on then hide else show }
              ).small
                .icon(Icon.Eye)
                .pressed(ctrl.previewCut)
                .onClick(ctrl.togglePreviewCut)
                .ui,
              p(ctrl.i18n.t("ve-cut-preview-hint")).cssClass("ve-hint")
            )
          )
      }
    )

  /** Cut mode: none, die-cut or kiss-cut. */
  private def cutModeSection(ctrl: EditorController, cutOpt: Option[CutSpec]): UI =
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
          fixedSlider(ctrl.i18n.t("ve-cut-backing"), pad, 0, 15, 0.5, mm(1))(ctrl.setCutBackingPadding)
        case _ => UI.empty
    )

  /** Auto-contour at the top, the standard shapes in a compact select below. */
  private def cutShapeSection(ctrl: EditorController, shape: Signal[CutShape]): UI =
    given AppI18n[?]    = ctrl.i18n
    val isAuto          = shape.mapDistinct(_.isInstanceOf[CutShape.AutoContour])
    val selectedImageId = ctrl.selectedElements.mapDistinct(_.collectFirst {
      case e @ DesignElement(_, _, ElementContent.Image(Some(_), _, _, _, _), _, _, _) => e.id
    })
    val choices = isAuto.map(auto => StandardShape.values.toSeq.filter(_ != StandardShape.NotStandard || auto))
    panelSection(
      ctrl.i18n.t("ve-cut-shape"),
      isAuto.combineLatest(selectedImageId).prompt.render { (isAuto, selectedImageId) =>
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
          )
      },
      div.cssClass("ve-row ve-shape-select-row")(
        shape.render { s =>
          span.cssClass("ve-shape-preview-glyph")(
            if s.isInstanceOf[CutShape.AutoContour] then Icons(Icon.Scissors, 18) else cutShapeGlyph(s)
          )
        },
        SelectField(
          FieldPort.of(
            "ve-cut-shape",
            shape.mapDistinct(StandardShape.of),
            _.cut.fold(Kyo.unit: Unit < Async)(ctrl.setCutShape)
          ),
          ctrl.i18n.t("ve-cut-standard-shape")
        )(choices)(s => ctrl.language.map(l => if l == Language.Cs then s.cs else s.en)).small.ui
      ),
      shape
        .combineLatest(selectedImageId)
        .combineLatest(ctrl.removeSolidBg)
        .combineLatest(ctrl.autoContourStatus)
        .prompt
        .render { case (((s, imageId), stripBg), status) => cutShapeControls(ctrl, s, imageId, stripBg, status) }
    )

  private def cutBorderSection(ctrl: EditorController, fill: BorderFill): UI =
    val hintKey = fill match
      case BorderFill.Material  => "ve-cut-fill-hint-material"
      case BorderFill.FullBleed => "ve-cut-fill-hint-bleed"
      case _: BorderFill.Solid  => "ve-cut-fill-hint-solid"
    panelSection(
      ctrl.i18n.t("ve-cut-border-fill"),
      div.cssClass("ve-seg")(
        button
          .cssClass(if fill == BorderFill.Material then "ve-seg-btn ve-seg-btn-active"
          else "ve-seg-btn")
          .onClick(ctrl.setCutBorderFill(BorderFill.Material))(ctrl.i18n.t("ve-cut-fill-material")),
        button
          .cssClass(if fill == BorderFill.FullBleed then "ve-seg-btn ve-seg-btn-active"
          else "ve-seg-btn")
          .onClick(ctrl.setCutBorderFill(BorderFill.FullBleed))(ctrl.i18n.t("ve-cut-fill-bleed")),
        button
          .cssClass(if fill.isInstanceOf[BorderFill.Solid] then "ve-seg-btn ve-seg-btn-active"
          else "ve-seg-btn")
          .onClick(ctrl.setCutBorderFill(BorderFill.Solid(DesignColor.White)))(
            ctrl.i18n.t("ve-cut-fill-solid")
          )
      ),
      p(ctrl.i18n.t(hintKey)).cssClass("ve-hint"),
      fill match
        case BorderFill.Solid(c) => colorPicker(Some(c), nc => ctrl.setCutBorderFill(BorderFill.Solid(nc)))
        case _                   => UI.empty
    )

  /** A slider in a part that renders again when its value changes. */
  private def fixedSlider(
      label: Signal[String],
      value: Double,
      min: Double,
      max: Double,
      step: Double,
      text: Double => String
  )(onInput: Double => Unit < Async): UI =
    slider(label, Signal.initConst(value), min, max, step, Some(text))(onInput)

  private def mm(decimals: Int)(value: Double): String = s"${fmt(value, decimals)} mm"
  private def count(value: Double): String             = value.toInt.toString

  private def cutShapeControls(
      ctrl: EditorController,
      shape: CutShape,
      selectedImageId: Option[ElementId],
      stripBg: Boolean,
      acStatus: AutoContourStatus
  ): UI = shape match
    case CutShape.Rectangle(r) =>
      fixedSlider(ctrl.i18n.t("ve-cut-corner-radius"), r, 0, 25, 0.5, mm(1))(v =>
        ctrl.setCutShape(CutShape.Rectangle(v))
      )
    case CutShape.Polygon(sides, r) =>
      div.cssClass("ve-stack-xs")(
        fixedSlider(ctrl.i18n.t("ve-cut-sides"), sides.toDouble, 3, 12, 1, count)(v =>
          ctrl.setCutShape(CutShape.Polygon(v.toInt, r))
        ),
        fixedSlider(ctrl.i18n.t("ve-cut-corner-radius"), r, 0, 15, 0.5, mm(1))(v =>
          ctrl.setCutShape(CutShape.Polygon(sides, v))
        )
      )
    case CutShape.Star(points, inner) =>
      div.cssClass("ve-stack-xs")(
        fixedSlider(ctrl.i18n.t("ve-cut-star-points"), points.toDouble, 4, 12, 1, count)(v =>
          ctrl.setCutShape(CutShape.Star(v.toInt, inner))
        ),
        fixedSlider(ctrl.i18n.t("ve-cut-star-inner"), inner, 0.25, 0.85, 0.05, v => s"${math.round(v * 100)}%")(v =>
          ctrl.setCutShape(CutShape.Star(points, v))
        )
      )
    case CutShape.ScallopedBadge(scallops) =>
      fixedSlider(ctrl.i18n.t("ve-cut-scallops"), scallops.toDouble, 8, 24, 2, count)(v =>
        ctrl.setCutShape(CutShape.ScallopedBadge(v.toInt))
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
              Button(ctrl.i18n.t("ve-cut-auto-strip-bg")).small.icon(Icon.Wand).onClick(ctrl.setRemoveSolidBg(true)).ui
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
            Button(ctrl.i18n.t("ve-cut-auto-merge-btn")).small
              .icon(Icon.Plus)
              .onClick(ctrl.mergeAutoContourIslands)
              .ui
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
        fixedSlider(ctrl.i18n.t("ve-cut-auto-offset"), ac.offsetMm, 0, 10, 0.5, mm(1))(v =>
          ctrl.updateAutoContour(_.copy(offsetMm = v), coalesceKey = Some("ac-offset"))
        ),
        fixedSlider(ctrl.i18n.t("ve-cut-auto-bridge"), ac.bridgeGapsMm, 0, 8, 0.5, mm(1))(v =>
          ctrl.updateAutoContour(_.copy(bridgeGapsMm = v), coalesceKey = Some("ac-bridge"))
        ),
        fixedSlider(ctrl.i18n.t("ve-cut-auto-smooth"), ac.smoothingMm, 0.1, 1.5, 0.05, mm(2))(v =>
          ctrl.updateAutoContour(_.copy(smoothingMm = v), coalesceKey = Some("ac-smooth"))
        ),
        Button(ctrl.i18n.t("ve-cut-auto-holes")).small
          .icon(if ac.includeHoles then Icon.CheckCircle else Icon.Plus)
          .pressed(ac.includeHoles)
          .onClick(ctrl.updateAutoContour(a => a.copy(includeHoles = !a.includeHoles)))
          .ui,
        Button(ctrl.i18n.t("ve-cut-auto-strip-bg")).small
          .icon(if stripBg then Icon.CheckCircle else Icon.Wand)
          .pressed(stripBg)
          .onClick(ctrl.setRemoveSolidBg(!stripBg))
          .ui,
        Button(ctrl.i18n.t("ve-cut-auto-retrace")).small
          .icon(Icon.Refresh)
          .onClick(ctrl.retraceAutoContour(forceMask = true))
          .ui,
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
      Button(ctrl.i18n.t("ve-photos-upload")).primary.fullWidth
        .icon(Icon.Upload)
        .data(EditorBridge.UploadAttr, "true")
        .ui,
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
      Button(ctrl.i18n.t("ve-photos-add-slot")).small.icon(Icon.Plus).onClick(ctrl.addPhotoSlot).ui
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
        Button(ctrl.i18n.t("ve-elements-add-calendar")).small.icon(Icon.Calendar).onClick(ctrl.addCalendar).ui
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
          Button(ctrl.i18n.t("ve-bg-reset")).small
            .onClick(ctrl.setBackground(Fill.Solid(DesignColor.White), allPages = false))
            .ui,
          Button(ctrl.i18n.t("ve-bg-apply-all")).small
            .onClick(pageOpt.fold(Kyo.unit: Unit < Async)(p => ctrl.setBackground(p.background, allPages = true)))
            .ui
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
