package mpbuilder.editor.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{Button, Icons, RadioGroup, SelectField}
import mpbuilder.ui.kit.components.Icons.Icon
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
            span(ctrl.i18n.t(key))
          )
        }
      )
    }

  def panel(ctrl: EditorController): UI =
    ctrl.panel.render {
      case None    => UI.empty
      case Some(p) =>
        sectionTag(
          cls := "ve-panel",
          div(
            cls := "ve-panel-head",
            h3(cls := "ve-panel-title", ctrl.i18n.t(tabs.find(_._1 == p).map(_._3).getOrElse("ve-tab-text"))),
            closeButton(ctrl.i18n, ctrl.panel.set(None))()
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

  // ── Templates ────────────────────────────────────────────────────────────

  private def templatesPanel(ctrl: EditorController): UI =
    ctrl.doc.map(_.product.kind).combineLatest(ctrl.language).combineLatest(ctrl.confirmTemplate).render {
      case ((kind, lang), pending) =>
        val templates = DesignTemplates.forKind(kind)
        div(
          cls := "ve-stack",
          p(cls := "ve-hint", ctrl.i18n.t("ve-templates-hint")),
          (pending match
            case Some(key) =>
              div(
                cls := "ve-confirm",
                p(ctrl.i18n.t("ve-templates-confirm")),
                div(
                  cls := "ve-row",
                  Button(ctrl.i18n.t("ve-templates-apply"))(_.primary, _.small, onClick.run(ctrl.applyTemplate(key))),
                  Button(ctrl.i18n.t("ve-cancel"))(_.small, onClick.run(ctrl.confirmTemplate.set(None)))
                )
              )
            case None => UI.empty
          ),
          if templates.isEmpty then p(cls := "ve-hint", ctrl.i18n.t("ve-templates-none"))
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

  /** Sliders in here change the document while they are dragged, so the parts with one depend on the KIND of cut and
    * shape, and their values are bound.
    */
  private def cutPanel(ctrl: EditorController): UI =
    val cut = ctrl.doc.mapDistinct(_.format.cut)
    div(
      cls := "ve-stack",
      cut.mapDistinct(_.map(_.kind)).render(cutModeSection(ctrl, _, cut.mapDistinct(_.fold(0.0)(_.backingPaddingMm)))),
      UI.when(cut.map(_.isDefined)) {
        // The fallback is never seen: without a cut these sections are gone.
        val spec = cut.map(_.getOrElse(CutSpec(CutKind.ThruCut, CutShape.Ellipse)))
        UI.fragment(
          cutShapeSection(ctrl, spec.mapDistinct(_.shape)),
          spec.mapDistinct(_.borderFill).render(cutBorderSection(ctrl, _)),
          panelSection(
            ctrl.i18n.t("ve-cut-preview-section"),
            Button(
              ctrl.previewCut.signal
                .flatMapSwitch(on => ctrl.i18n.t(if on then "ve-cut-preview-off" else "ve-cut-preview-on"))
            )(_.small, _.icon := Icon.Eye, _.pressed <-- ctrl.previewCut, onClick.run(ctrl.togglePreviewCut)),
            p(cls := "ve-hint", ctrl.i18n.t("ve-cut-preview-hint"))
          )
        )
      }
    )

  /** Cut mode: none, die-cut or kiss-cut. */
  private def cutModeSection(ctrl: EditorController, kind: Option[CutKind], backingMm: Signal[Double]): UI =
    given AppI18n[?]                                       = ctrl.i18n
    def setKind(next: CutKind, first: CutShape): UIO[Unit] =
      if kind.isDefined then ctrl.setCutKind(next) else ctrl.setCutSpec(Some(CutSpec(next, first)))
    panelSection(
      ctrl.i18n.t("ve-cut-mode"),
      RadioGroup(
        FieldPort.of("ve-cut-mode", Val(kind)) {
          case None                  => ctrl.setCutSpec(None)
          case Some(CutKind.ThruCut) => setKind(CutKind.ThruCut, CutShape.Ellipse)
          case Some(CutKind.KissCut) => setKind(CutKind.KissCut, CutShape.Rectangle(6.0))
        },
        ctrl.i18n.t("ve-cut-mode")
      )(
        Seq(None, Some(CutKind.ThruCut), Some(CutKind.KissCut)),
        {
          case None                  => ctrl.i18n.t("ve-cut-none")
          case Some(CutKind.ThruCut) => ctrl.i18n.t("ve-cut-thru")
          case Some(CutKind.KissCut) => ctrl.i18n.t("ve-cut-kiss")
        }
      )(_.segmented, _.small, _.hideLabel, _.compact),
      p(
        cls := "ve-hint",
        ctrl.i18n.t(kind match
          case None                  => "ve-cut-mode-hint-none"
          case Some(CutKind.ThruCut) => "ve-cut-mode-hint-thru"
          case Some(CutKind.KissCut) => "ve-cut-mode-hint-kiss")
      ),
      if kind.contains(CutKind.KissCut) then
        slider(ctrl.i18n.t("ve-cut-backing"), backingMm, 0, 15, 0.5, mm(1))(ctrl.setCutBackingPadding)
      else UI.empty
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
      button(
        cls := "ve-auto-cta",
        cls("ve-auto-cta-active") <-- isAuto,
        aria.pressed <-- isAuto.map(_.toString),
        onClick.run(
          selectedImageId.current.flatMap(id =>
            ctrl.enableAutoContour(id.fold(ContourSource.WholePage)(ContourSource.Element(_)))
          )
        ),
        span(cls := "ve-auto-cta-icon", Icons(Icon.Sparkles, 18)),
        div(
          cls := "ve-auto-cta-text",
          span(cls := "ve-auto-cta-title", ctrl.i18n.t("ve-cut-shape-auto")),
          span(cls := "ve-auto-cta-sub", ctrl.i18n.t("ve-cut-auto-short"))
        )
      ),
      div(
        cls := "ve-row ve-shape-select-row",
        shape.render(s =>
          span(
            cls := "ve-shape-preview-glyph",
            if s.isInstanceOf[CutShape.AutoContour] then Icons(Icon.Scissors, 18) else cutShapeGlyph(s)
          )
        ),
        SelectField(
          FieldPort.of("ve-cut-shape", shape.mapDistinct(StandardShape.of))(_.cut.fold(ZIO.unit)(ctrl.setCutShape)),
          ctrl.i18n.t("ve-cut-standard-shape")
        )(choices, s => ctrl.language.map(l => if l == Language.Cs then s.cs else s.en))(_.small)
      ),
      shape.mapDistinct(_.ordinal).render(_ => cutShapeControls(ctrl, shape, selectedImageId))
    )

  private def cutBorderSection(ctrl: EditorController, fill: BorderFill): UI =
    given AppI18n[?] = ctrl.i18n
    val hintKey      = fill match
      case BorderFill.Material  => "ve-cut-fill-hint-material"
      case BorderFill.FullBleed => "ve-cut-fill-hint-bleed"
      case _: BorderFill.Solid  => "ve-cut-fill-hint-solid"
    panelSection(
      ctrl.i18n.t("ve-cut-border-fill"),
      RadioGroup(
        // The colour of a solid fill is chosen below.
        FieldPort.of(
          "ve-cut-fill",
          Val(fill match
            case _: BorderFill.Solid => BorderFill.Solid(DesignColor.White)
            case other               => other)
        )(ctrl.setCutBorderFill),
        ctrl.i18n.t("ve-cut-border-fill")
      )(
        Seq[BorderFill](BorderFill.Material, BorderFill.FullBleed, BorderFill.Solid(DesignColor.White)),
        {
          case BorderFill.Material  => ctrl.i18n.t("ve-cut-fill-material")
          case BorderFill.FullBleed => ctrl.i18n.t("ve-cut-fill-bleed")
          case _: BorderFill.Solid  => ctrl.i18n.t("ve-cut-fill-solid")
        }
      )(_.segmented, _.small, _.hideLabel, _.compact),
      p(cls := "ve-hint", ctrl.i18n.t(hintKey)),
      fill match
        case BorderFill.Solid(c) => colorPicker(Val(Some(c)), nc => ctrl.setCutBorderFill(BorderFill.Solid(nc)))
        case _                   => UI.empty
    )

  private def mm(decimals: Int): Option[Double => String] = Some(v => s"${fmt(v, decimals)} mm")
  private val count: Option[Double => String]             = Some(_.toInt.toString)

  /** The measures of the kind of shape that is chosen now. */
  private def cutShapeControls(
      ctrl: EditorController,
      shape: Signal[CutShape],
      selectedImageId: Signal[Option[ElementId]]
  )(using AppI18n[?]): UI =
    // The fallback is never seen: with another kind of shape this view is replaced.
    def measure(read: PartialFunction[CutShape, Double]): Signal[Double] =
      shape.mapDistinct(read.applyOrElse(_, _ => 0.0))
    shape.peek() match
      case _: CutShape.Rectangle =>
        slider(
          ctrl.i18n.t("ve-cut-corner-radius"),
          measure { case CutShape.Rectangle(r) => r },
          0,
          25,
          0.5,
          mm(1)
        )(v => ctrl.adjustCutShape("cut-radius") { case _: CutShape.Rectangle => CutShape.Rectangle(v) })
      case _: CutShape.Polygon =>
        div(
          cls := "ve-stack-xs",
          slider(
            ctrl.i18n.t("ve-cut-sides"),
            measure { case CutShape.Polygon(sides, _) => sides.toDouble },
            3,
            12,
            1,
            count
          )(v => ctrl.adjustCutShape("cut-sides") { case p: CutShape.Polygon => p.copy(sides = v.toInt) }),
          slider(
            ctrl.i18n.t("ve-cut-corner-radius"),
            measure { case CutShape.Polygon(_, r) => r },
            0,
            15,
            0.5,
            mm(1)
          )(v => ctrl.adjustCutShape("cut-radius") { case p: CutShape.Polygon => p.copy(cornerRadiusMm = v) })
        )
      case _: CutShape.Star =>
        div(
          cls := "ve-stack-xs",
          slider(
            ctrl.i18n.t("ve-cut-star-points"),
            measure { case CutShape.Star(points, _) => points.toDouble },
            4,
            12,
            1,
            count
          )(v => ctrl.adjustCutShape("cut-points") { case s: CutShape.Star => s.copy(points = v.toInt) }),
          slider(
            ctrl.i18n.t("ve-cut-star-inner"),
            measure { case CutShape.Star(_, inner) => inner },
            0.25,
            0.85,
            0.05,
            Some(v => s"${math.round(v * 100)}%")
          )(v => ctrl.adjustCutShape("cut-inner") { case s: CutShape.Star => s.copy(innerRatio = v) })
        )
      case _: CutShape.ScallopedBadge =>
        slider(
          ctrl.i18n.t("ve-cut-scallops"),
          measure { case CutShape.ScallopedBadge(n) => n.toDouble },
          8,
          24,
          2,
          count
        )(v =>
          ctrl.adjustCutShape("cut-scallops") { case _: CutShape.ScallopedBadge => CutShape.ScallopedBadge(v.toInt) }
        )
      case ac: CutShape.AutoContour => autoContourControls(ctrl, shape, ac, selectedImageId)
      case _                        => UI.empty

  private def autoContourControls(
      ctrl: EditorController,
      shape: Signal[CutShape],
      initial: CutShape.AutoContour,
      selectedImageId: Signal[Option[ElementId]]
  )(using AppI18n[?]): UI =
    def contour[A](read: CutShape.AutoContour => A): Signal[A] = shape.mapDistinct {
      case ac: CutShape.AutoContour => read(ac)
      case _                        => read(initial)
    }
    val holes   = contour(_.includeHoles)
    val stripBg = ctrl.removeSolidBg.signal
    div(
      cls := "ve-stack-xs ve-auto-box",
      RadioGroup(
        FieldPort.of("ve-contour-source", contour(_.source.isInstanceOf[ContourSource.Element])) { ofElement =>
          val source =
            if ofElement then selectedImageId.current.map(_.map(ContourSource.Element(_)))
            else ZIO.some(ContourSource.WholePage)
          source.flatMap(ZIO.foreachDiscard(_)(src => ctrl.updateAutoContour(_.copy(source = src), forceMask = true)))
        },
        ctrl.i18n.t("ve-cut-auto-source")
      )(
        Seq(false, true),
        ofElement => ctrl.i18n.t(if ofElement then "ve-cut-auto-element" else "ve-cut-auto-whole")
      )(
        _.segmented,
        _.small,
        _.hideLabel,
        _.compact,
        _.optionDisabled(ofElement => selectedImageId.mapDistinct(ofElement && _.isEmpty))
      ),
      slider(ctrl.i18n.t("ve-cut-auto-offset"), contour(_.offsetMm), 0, 10, 0.5, mm(1))(v =>
        ctrl.updateAutoContour(_.copy(offsetMm = v), coalesceKey = Some("ac-offset"))
      ),
      slider(ctrl.i18n.t("ve-cut-auto-bridge"), contour(_.bridgeGapsMm), 0, 8, 0.5, mm(1))(v =>
        ctrl.updateAutoContour(_.copy(bridgeGapsMm = v), coalesceKey = Some("ac-bridge"))
      ),
      slider(ctrl.i18n.t("ve-cut-auto-smooth"), contour(_.smoothingMm), 0.1, 1.5, 0.05, mm(2))(v =>
        ctrl.updateAutoContour(_.copy(smoothingMm = v), coalesceKey = Some("ac-smooth"))
      ),
      Button(ctrl.i18n.t("ve-cut-auto-holes"))(
        _.small,
        _.icon <-- holes.map(if _ then Icon.CheckCircle else Icon.Plus),
        _.pressed <-- holes,
        onClick.run(ctrl.updateAutoContour(a => a.copy(includeHoles = !a.includeHoles)))
      ),
      Button(ctrl.i18n.t("ve-cut-auto-strip-bg"))(
        _.small,
        _.icon <-- stripBg.map(if _ then Icon.CheckCircle else Icon.Wand),
        _.pressed <-- stripBg,
        onClick.run(ctrl.removeSolidBg.get.flatMap(on => ctrl.setRemoveSolidBg(!on)))
      ),
      Button(ctrl.i18n.t("ve-cut-auto-retrace"))(
        _.small,
        _.icon := Icon.Refresh,
        onClick.run(ctrl.retraceAutoContour(forceMask = true))
      ),
      ctrl.autoContourStatus.signal.combineLatest(stripBg).render(contourStatus(ctrl, _, _))
    )

  private def contourStatus(ctrl: EditorController, status: AutoContourStatus, stripBg: Boolean): UI = status match
    case AutoContourStatus.Idle | AutoContourStatus.Unavailable => UI.empty
    case AutoContourStatus.Tracing                              =>
      div(cls := "ve-check ve-check-info", span(ctrl.i18n.t("ve-cut-auto-status-tracing")))
    case AutoContourStatus.NoArtwork =>
      div(cls := "ve-check ve-check-warn", span(ctrl.i18n.t("ve-cut-auto-status-empty")))
    case AutoContourStatus.Ready(_, _, false) =>
      div(
        cls := "ve-stack-xs",
        div(cls := "ve-check ve-check-info", span(ctrl.i18n.t("ve-cut-auto-status-opaque"))),
        if !stripBg then
          Button(ctrl.i18n.t("ve-cut-auto-strip-bg"))(
            _.small,
            _.icon := Icon.Wand,
            onClick.run(ctrl.setRemoveSolidBg(true))
          )
        else UI.empty
      )
    case AutoContourStatus.Ready(1, _, true) =>
      div(cls := "ve-check ve-check-ok", Icons(Icon.CheckCircle, 14), span(ctrl.i18n.t("ve-cut-auto-status-ready")))
    case AutoContourStatus.Ready(n, _, true) =>
      div(
        cls := "ve-stack-xs",
        div(
          cls := "ve-check ve-check-warn",
          Icons(Icon.AlertTriangle, 14),
          span(ctrl.i18n.t("ve-cut-auto-status-islands", Map("count" -> n.toString)))
        ),
        Button(ctrl.i18n.t("ve-cut-auto-merge-btn"))(
          _.small,
          _.icon := Icon.Plus,
          onClick.run(ctrl.mergeAutoContourIslands)
        )
      )

  private def cutShapeGlyph(shape: CutShape): UI =
    val path = CutGeometry.shapePath(shape, Rect(4, 4, 32, 32))
    val d    = CutGeometry.toSvgPathD(path, scale = 1.0)
    svg.svg(
      svg.viewBox := "0 0 40 40",
      svg.width   := "22",
      svg.height  := "22",
      svg.path(svg.d := d, svg.fill := "none", svg.stroke := "currentColor", svg.strokeWidth := "2.4")
    )

  // ── Text ─────────────────────────────────────────────────────────────────

  private def textPanel(ctrl: EditorController): UI =
    div(
      cls := "ve-stack",
      button(
        cls := "ve-text-preset ve-text-preset-h",
        onClick.run(ctrl.addText(TextPreset.Heading)),
        ctrl.i18n.t("ve-text-add-heading")
      ),
      button(
        cls := "ve-text-preset ve-text-preset-s",
        onClick.run(ctrl.addText(TextPreset.Subheading)),
        ctrl.i18n.t("ve-text-add-subheading")
      ),
      button(
        cls := "ve-text-preset ve-text-preset-b",
        onClick.run(ctrl.addText(TextPreset.Body)),
        ctrl.i18n.t("ve-text-add-body")
      ),
      button(
        cls := "ve-text-preset ve-text-preset-script",
        onClick.run(ctrl.addText(TextPreset.Script)),
        ctrl.i18n.t("ve-text-add-script")
      ),
      p(cls := "ve-hint", ctrl.i18n.t("ve-text-hint"))
    )

  // ── Photos ───────────────────────────────────────────────────────────────

  private def photosPanel(ctrl: EditorController): UI =
    div(
      cls := "ve-stack",
      Button(ctrl.i18n.t("ve-photos-upload"))(
        _.primary,
        _.fullWidth,
        _.icon := Icon.Upload,
        dataAttr(EditorBridge.UploadAttr) := "true"
      ),
      p(cls := "ve-hint", ctrl.i18n.t("ve-photos-hint")),
      ctrl.doc.map(_.assets).combineLatest(ctrl.assetUrls).combineLatest(ctrl.doc.map(_.usedAssetIds)).render {
        case ((assets, urls), used) =>
          if assets.isEmpty then div(cls := "ve-empty-photos", Icons(Icon.Image, 28), p(ctrl.i18n.t("ve-photos-empty")))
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
                  (url match
                    case Some(u) => img(src := u, alt := a.fileName, cls := "ve-photo-img")
                    case None    => Icons(Icon.Image, 20)
                  ),
                  if used.contains(a.id) then span(cls := "ve-photo-used", Icons(Icon.Check, 12)) else UI.empty,
                  span(cls := "ve-photo-meta", s"${a.pixelWidth}×${a.pixelHeight}")
                )
              }
            )
      },
      Button(ctrl.i18n.t("ve-photos-add-slot"))(_.small, _.icon := Icon.Plus, onClick.run(ctrl.addPhotoSlot))
    )

  // ── Elements (shapes, clipart, calendar) ─────────────────────────────────

  private def elementsPanel(ctrl: EditorController): UI =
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
              span(ctrl.i18n.t(key))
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
        Button(ctrl.i18n.t("ve-elements-add-calendar"))(
          _.small,
          _.icon := Icon.Calendar,
          onClick.run(ctrl.addCalendar)
        )
      )
    )

  private def shapeGlyph(kind: ShapeKind): UI =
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

  private def backgroundPanel(ctrl: EditorController): UI =
    ctrl.currentPage.render { pageOpt =>
      val current = pageOpt.map(_.background) match
        case Some(Fill.Solid(c)) => Some(c)
        case _                   => None
      div(
        cls := "ve-stack",
        panelSection(
          ctrl.i18n.t("ve-bg-color"),
          colorPicker(Val(current), c => ctrl.setBackground(Fill.Solid(c), allPages = false))
        ),
        panelSection(
          ctrl.i18n.t("ve-bg-gradients"),
          div(
            cls := "ve-gradient-grid",
            gradients.map { case (from, to, angle) =>
              button(
                cls        := "ve-gradient-btn",
                aria.label := s"$from → $to",
                background := s"linear-gradient(to bottom right, $from 0%, $to 100%)",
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
          Button(ctrl.i18n.t("ve-bg-reset"))(
            _.small,
            onClick.run(ctrl.setBackground(Fill.Solid(DesignColor.White), allPages = false))
          ),
          Button(ctrl.i18n.t("ve-bg-apply-all"))(
            _.small,
            onClick.run(pageOpt.fold(ZIO.unit)(p => ctrl.setBackground(p.background, allPages = true)))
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
      div(
        cls := "ve-stack",
        p(cls := "ve-hint", ctrl.i18n.t("ve-layouts-hint")),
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
                ((b.x, b.y, b.width, b.height) +: slots.map(s => (s.x, s.y, s.width, s.height))).zipWithIndex.map {
                  (box, i) =>
                    val (x, y, w, h) = box
                    val classes      =
                      if i == 0 then "ve-layout-page"
                      else if captionFrame.exists(c => (c.x, c.y, c.width, c.height) == box) then "ve-layout-caption"
                      else "ve-layout-slot"
                    svg.rect(
                      svg.x      := x.toString,
                      svg.y      := y.toString,
                      svg.width  := w.toString,
                      svg.height := h.toString,
                      svg.cls    := classes
                    )
                }
              ),
              span(ctrl.i18n.t(key))
            )
          }
        )
      )
    }
