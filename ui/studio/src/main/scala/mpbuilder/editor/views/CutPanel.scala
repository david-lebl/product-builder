package mpbuilder.editor.views

import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{Button, Icons, SelectField}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n

/** Panel of the cut line: die-cut, kiss-cut & auto-contour. */
private object CutPanel:

  def render(ctrl: EditorController): Node = CutPanel(ctrl).render

  private enum StandardShape(val shape: CutShape, val en: String, val cs: String) derives CanEqual:
    case Circle  extends StandardShape(CutShape.Ellipse, "Circle / Ellipse", "Kruh / elipsa")
    case Rounded extends StandardShape(CutShape.Rectangle(8.0), "Rounded rectangle", "Zaoblený obdélník")
    case Square  extends StandardShape(CutShape.Rectangle(0.0), "Square / Rectangle", "Čtverec / obdélník")
    case Pill    extends StandardShape(CutShape.Pill, "Pill", "Pilulka")
    case Polygon extends StandardShape(CutShape.Polygon(6, 2.0), "Polygon (Hexagon)", "Mnohoúhelník (šestiúhelník)")
    case Star    extends StandardShape(CutShape.Star(5, 0.5), "Star", "Hvězda")
    case Heart   extends StandardShape(CutShape.Heart, "Heart", "Srdce")
    case Arch    extends StandardShape(CutShape.Arch, "Arch", "Oblouk")
    case Badge   extends StandardShape(CutShape.ScallopedBadge(12), "Scalloped badge", "Vroubkovaný odznak")

  /** The standard shape `shape` is a variant of; an auto-contour is none. */
  private def standardShape(shape: CutShape): Option[StandardShape] = shape match
    case _: CutShape.AutoContour           => None
    case CutShape.Rectangle(r) if r <= 0.1 => Some(StandardShape.Square)
    case _: CutShape.Rectangle             => Some(StandardShape.Rounded)
    case CutShape.Ellipse                  => Some(StandardShape.Circle)
    case CutShape.Pill                     => Some(StandardShape.Pill)
    case _: CutShape.Polygon               => Some(StandardShape.Polygon)
    case _: CutShape.Star                  => Some(StandardShape.Star)
    case CutShape.Heart                    => Some(StandardShape.Heart)
    case CutShape.Arch                     => Some(StandardShape.Arch)
    case _: CutShape.ScallopedBadge        => Some(StandardShape.Badge)

private final class CutPanel(ctrl: EditorController):
  import CutPanel.*

  private given i18n: AppI18n[Language] = ctrl.i18n

  private val cut: Signal[Option[CutSpec]] = ctrl.doc.mapDistinct(_.format.cut)

  /** The selected photo, which an auto-contour can trace. */
  private val selectedImage: Signal[Option[ElementId]] =
    ctrl.selectedElements
      .map(_.collectFirst { case DesignElement(id, _, ElementContent.Image(Some(_), _, _, _, _), _, _, _) => id })
      .distinct

  def render: Node =
    div(
      cls := "ve-stack",
      mode,
      child.maybe <-- cut
        .map(_.isDefined)
        .distinct
        .map(
          Option.when(_) {
            val spec = cut.lastOf(CutSpec())(identity)
            div(
              display.contents,
              shape(spec.map(_.shape).distinct),
              borderFill(spec.map(_.borderFill).distinct),
              preview
            )
          }
        )
    )

  // ── Cut mode (None / Die-cut / Kiss-cut) ─────────────────────────────────

  private def mode: Node =
    val kind                                                  = cut.map(_.map(_.kind)).distinct
    def switchTo(next: CutKind, initial: CutShape): UIO[Unit] =
      ctrl.doc.get.flatMap(d =>
        if d.format.cut.isDefined then ctrl.setCutKind(next) else ctrl.setCutSpec(Some(CutSpec(next, initial)))
      )
    panelSection(
      i18n.t("ve-cut-mode"),
      div(
        cls := "ve-seg",
        segment(i18n.t("ve-cut-none"), kind.map(_.isEmpty))(ctrl.setCutSpec(None)),
        segment(i18n.t("ve-cut-thru"), kind.map(_.contains(CutKind.ThruCut)))(
          switchTo(CutKind.ThruCut, CutShape.Ellipse)
        ),
        segment(i18n.t("ve-cut-kiss"), kind.map(_.contains(CutKind.KissCut)))(
          switchTo(CutKind.KissCut, CutShape.Rectangle(6.0))
        )
      ),
      p(
        cls := "ve-hint",
        child.text <-- kind.flatMapSwitch {
          case None                  => i18n.t("ve-cut-mode-hint-none")
          case Some(CutKind.ThruCut) => i18n.t("ve-cut-mode-hint-thru")
          case Some(CutKind.KissCut) => i18n.t("ve-cut-mode-hint-kiss")
        }
      ),
      child.maybe <-- kind.map(current =>
        Option.when(current.contains(CutKind.KissCut))(
          field(
            i18n.t("ve-cut-backing"),
            valueSlider(cut.lastOf(CutSpec())(identity).map(_.backingPaddingMm), 0, 15, 0.5, mm)(
              ctrl.setCutBackingPadding
            )
          )
        )
      )
    )

  // ── Cut shape: auto-contour first, standard shapes as a compact selector below ──

  private def shape(current: Signal[CutShape]): Node =
    val auto = current.map(_.isInstanceOf[CutShape.AutoContour]).distinct
    panelSection(
      i18n.t("ve-cut-shape"),
      button(
        typ := "button",
        cls := "ve-auto-cta",
        cls("ve-auto-cta-active") <-- auto,
        aria.pressed <-- auto.map(_.toString),
        onClick.run(
          selectedImage.current.flatMap(id =>
            ctrl.enableAutoContour(id.fold(ContourSource.WholePage)(ContourSource.Element(_)))
          )
        ),
        span(cls := "ve-auto-cta-icon", Icons(Icon.Sparkles, 18)),
        div(
          cls := "ve-auto-cta-text",
          span(cls := "ve-auto-cta-title", child.text <-- i18n.t("ve-cut-shape-auto")),
          span(cls := "ve-auto-cta-sub", child.text <-- i18n.t("ve-cut-auto-short"))
        )
      ),
      div(
        cls := "ve-row ve-shape-select-row",
        span(
          cls := "ve-shape-preview-glyph",
          child <-- current.map {
            case _: CutShape.AutoContour => Icons(Icon.Scissors, 18)
            case standard                => glyph(standard)
          }
        ),
        SelectField
          .controlled[StandardShape](
            current.map(standardShape),
            chosen => ZIO.foreachDiscard(chosen)(s => ctrl.setCutShape(s.shape)),
            "ve-cut-standard-shape",
            StandardShape.values.toSeq
          )(s => ctrl.language.map(lang => if lang == Language.Cs then s.cs else s.en))
          .placeholder(
            ctrl.language.map(lang =>
              if lang == Language.Cs then "— Vyberte standardní tvar —" else "— Choose standard shape —"
            )
          )
          .label(i18n.t("ve-cut-standard-shape"))
          .small
          .ui
      ),
      child <-- current.distinctBy(_.ordinal).map(controls(_, current))
    )

  private def mm(v: Double): String = s"${fmt(v)} mm"

  /** The settings of one kind of shape, `initial` when it was chosen. */
  private def controls(initial: CutShape, current: Signal[CutShape]): Node = initial match
    case first: CutShape.Rectangle =>
      field(
        i18n.t("ve-cut-corner-radius"),
        valueSlider(
          current.lastOf(first) { case r: CutShape.Rectangle => Some(r); case _ => None }.map(_.cornerRadiusMm),
          0,
          25,
          0.5,
          mm
        )(v => ctrl.setCutShape(CutShape.Rectangle(v)))
      )
    case first: CutShape.Polygon =>
      val polygon = current.lastOf(first) { case p: CutShape.Polygon => Some(p); case _ => None }
      div(
        cls := "ve-stack-xs",
        field(
          i18n.t("ve-cut-sides"),
          valueSlider(polygon.map(_.sides.toDouble), 3, 12, 1, whole)(v =>
            ZIO.suspendSucceed(ctrl.setCutShape(polygon.unsafeCurrent.copy(sides = v.toInt)))
          )
        ),
        field(
          i18n.t("ve-cut-corner-radius"),
          valueSlider(polygon.map(_.cornerRadiusMm), 0, 15, 0.5, mm)(v =>
            ZIO.suspendSucceed(ctrl.setCutShape(polygon.unsafeCurrent.copy(cornerRadiusMm = v)))
          )
        )
      )
    case first: CutShape.Star =>
      val star = current.lastOf(first) { case s: CutShape.Star => Some(s); case _ => None }
      div(
        cls := "ve-stack-xs",
        field(
          i18n.t("ve-cut-star-points"),
          valueSlider(star.map(_.points.toDouble), 4, 12, 1, whole)(v =>
            ZIO.suspendSucceed(ctrl.setCutShape(star.unsafeCurrent.copy(points = v.toInt)))
          )
        ),
        field(
          i18n.t("ve-cut-star-inner"),
          valueSlider(star.map(_.innerRatio), 0.25, 0.85, 0.05, v => s"${math.round(v * 100)}%")(v =>
            ZIO.suspendSucceed(ctrl.setCutShape(star.unsafeCurrent.copy(innerRatio = v)))
          )
        )
      )
    case first: CutShape.ScallopedBadge =>
      field(
        i18n.t("ve-cut-scallops"),
        valueSlider(
          current.lastOf(first) { case b: CutShape.ScallopedBadge => Some(b); case _ => None }.map(_.scallops.toDouble),
          8,
          24,
          2,
          whole
        )(v => ctrl.setCutShape(CutShape.ScallopedBadge(v.toInt)))
      )
    case first: CutShape.AutoContour =>
      autoContour(current.lastOf(first) { case ac: CutShape.AutoContour => Some(ac); case _ => None })
    case _ => emptyNode

  private def whole(v: Double): String = v.toInt.toString

  private def autoContour(ac: Signal[CutShape.AutoContour]): HtmlElement =
    val stripBg = ctrl.removeSolidBg.signal
    val holes   = ac.map(_.includeHoles).distinct
    val element = ac.map(_.source.isInstanceOf[ContourSource.Element]).distinct
    div(
      cls := "ve-stack-xs ve-auto-box",
      div(
        cls := "ve-seg",
        segment(i18n.t("ve-cut-auto-whole"), element.map(!_))(
          ctrl.updateAutoContour(_.copy(source = ContourSource.WholePage), forceMask = true)
        ),
        segment(
          i18n.t("ve-cut-auto-element"),
          element,
          disabled = selectedImage.combineWithFn(element)((image, on) => image.isEmpty && !on)
        )(
          selectedImage.current.flatMap(
            ZIO.foreachDiscard(_)(id =>
              ctrl.updateAutoContour(_.copy(source = ContourSource.Element(id)), forceMask = true)
            )
          )
        )
      ),
      field(
        i18n.t("ve-cut-auto-offset"),
        valueSlider(ac.map(_.offsetMm), 0, 10, 0.5, mm)(v =>
          ctrl.updateAutoContour(_.copy(offsetMm = v), coalesceKey = Some("ac-offset"))
        )
      ),
      field(
        i18n.t("ve-cut-auto-bridge"),
        valueSlider(ac.map(_.bridgeGapsMm), 0, 8, 0.5, mm)(v =>
          ctrl.updateAutoContour(_.copy(bridgeGapsMm = v), coalesceKey = Some("ac-bridge"))
        )
      ),
      field(
        i18n.t("ve-cut-auto-smooth"),
        valueSlider(ac.map(_.smoothingMm), 0.1, 1.5, 0.05, v => s"${fmt(v, 2)} mm")(v =>
          ctrl.updateAutoContour(_.copy(smoothingMm = v), coalesceKey = Some("ac-smooth"))
        )
      ),
      toggleRow("ve-cut-auto-holes", holes, Icon.Plus)(
        ctrl.updateAutoContour(a => a.copy(includeHoles = !a.includeHoles))
      ),
      toggleRow("ve-cut-auto-strip-bg", stripBg, Icon.Wand)(
        ctrl.removeSolidBg.get.flatMap(on => ctrl.setRemoveSolidBg(!on))
      ),
      Button(i18n.t("ve-cut-auto-retrace"), ctrl.retraceAutoContour(forceMask = true)).small.icon(Icon.Refresh).ui,
      child <-- ctrl.autoContourStatus.combineLatest(stripBg).map(status)
    )

  /** A setting that is on or off; `offIcon` invites to turn it on. */
  private def toggleRow(labelKey: String, on: Signal[Boolean], offIcon: Icon)(toggle: => UIO[Unit]): Node =
    button(
      typ := "button",
      cls := "mp-btn mp-btn-secondary mp-btn-sm ve-toggle-row",
      cls("ve-toggle-on") <-- on,
      aria.pressed <-- on.map(_.toString),
      onClick.run(toggle),
      child <-- on.map(active => Icons(if active then Icon.CheckCircle else offIcon, 13)),
      span(child.text <-- i18n.t(labelKey))
    )

  private def status(current: AutoContourStatus, stripBg: Boolean): Node = current match
    case AutoContourStatus.Idle | AutoContourStatus.Unavailable => emptyNode
    case AutoContourStatus.Tracing                              =>
      div(cls := "ve-check ve-check-info", span(child.text <-- i18n.t("ve-cut-auto-status-tracing")))
    case AutoContourStatus.NoArtwork =>
      div(cls := "ve-check ve-check-warn", span(child.text <-- i18n.t("ve-cut-auto-status-empty")))
    case AutoContourStatus.Ready(_, _, false) =>
      div(
        cls := "ve-stack-xs",
        div(cls := "ve-check ve-check-info", span(child.text <-- i18n.t("ve-cut-auto-status-opaque"))),
        if !stripBg then Button(i18n.t("ve-cut-auto-strip-bg"), ctrl.setRemoveSolidBg(true)).small.icon(Icon.Wand).ui
        else emptyNode
      )
    case AutoContourStatus.Ready(1, _, true) =>
      div(
        cls := "ve-check ve-check-ok",
        Icons(Icon.CheckCircle, 14),
        span(child.text <-- i18n.t("ve-cut-auto-status-ready"))
      )
    case AutoContourStatus.Ready(n, _, true) =>
      div(
        cls := "ve-stack-xs",
        div(
          cls := "ve-check ve-check-warn",
          Icons(Icon.AlertTriangle, 14),
          span(child.text <-- i18n.t("ve-cut-auto-status-islands", Map("count" -> n.toString)))
        ),
        Button(i18n.t("ve-cut-auto-merge-btn"), ctrl.mergeAutoContourIslands).small.icon(Icon.Plus).ui
      )

  private def glyph(shape: CutShape): Node =
    val path = CutGeometry.shapePath(shape, Rect(4, 4, 32, 32))
    val d    = CutGeometry.toSvgPathD(path, scale = 1.0)
    svg.svg(
      svg.viewBox := "0 0 40 40",
      svg.width   := "22",
      svg.height  := "22",
      svg.path(svg.d := d, svg.fill := "none", svg.stroke := "currentColor", svg.strokeWidth := "2.4")
    )

  // ── Border fill & preview ────────────────────────────────────────────────

  private def borderFill(fill: Signal[BorderFill]): Node =
    val solid = fill.map(_.isInstanceOf[BorderFill.Solid]).distinct
    panelSection(
      i18n.t("ve-cut-border-fill"),
      div(
        cls := "ve-seg",
        segment(i18n.t("ve-cut-fill-material"), fill.map(_ == BorderFill.Material))(
          ctrl.setCutBorderFill(BorderFill.Material)
        ),
        segment(i18n.t("ve-cut-fill-bleed"), fill.map(_ == BorderFill.FullBleed))(
          ctrl.setCutBorderFill(BorderFill.FullBleed)
        ),
        segment(i18n.t("ve-cut-fill-solid"), solid)(ctrl.setCutBorderFill(BorderFill.Solid(DesignColor.White)))
      ),
      p(
        cls := "ve-hint",
        child.text <-- fill.flatMapSwitch {
          case BorderFill.Material  => i18n.t("ve-cut-fill-hint-material")
          case BorderFill.FullBleed => i18n.t("ve-cut-fill-hint-bleed")
          case _: BorderFill.Solid  => i18n.t("ve-cut-fill-hint-solid")
        }
      ),
      child.maybe <-- solid.map(
        Option.when(_)(
          colorPicker(
            fill.map { case BorderFill.Solid(c) => Some(c); case _ => None },
            c => ctrl.setCutBorderFill(BorderFill.Solid(c))
          )
        )
      )
    )

  private def preview: Node =
    val shown = ctrl.previewCut.signal
    panelSection(
      i18n.t("ve-cut-preview-section"),
      button(
        typ := "button",
        cls := "mp-btn mp-btn-sm ve-toggle-row",
        cls <-- shown.map(if _ then "mp-btn-primary" else "mp-btn-secondary"),
        aria.pressed <-- shown.map(_.toString),
        onClick.run(ctrl.togglePreviewCut),
        Icons(Icon.Eye, 15),
        span(child.text <-- shown.flatMapSwitch(on => i18n.t(if on then "ve-cut-preview-off" else "ve-cut-preview-on")))
      ),
      p(cls := "ve-hint", child.text <-- i18n.t("ve-cut-preview-hint"))
    )
