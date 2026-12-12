package mpbuilder.editor.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import com.raquo.laminar.codecs.StringAsIsCodec
import mpbuilder.design.*
import mpbuilder.editor.*

/** The interactive page canvas.
  *
  * Two stacked layers share one coordinate system (`DesignSvg.U` units per mm, bleed box as viewBox):
  *   1. **Art** — the page rendered by the shared [[DesignSvg]] renderer (exactly what previews and the print
  *      pipeline draw), injected as markup. Elements carry `data-ve-el` for hit-testing by the browser bridge.
  *   2. **Overlay** — SVG with bleed/safe/binding guides, snap lines, the selection box and its resize /
  *      rotate handles (`data-ve-handle`). It ignores pointer events except on the handles.
  */
object CanvasView:

  private val U = DesignSvg.U

  def render(ctrl: EditorController): UI =
    val artSignal =
      ctrl.doc
        .combineLatest(ctrl.pageId)
        .combineLatest(ctrl.assetUrls)
        .combineLatest(ctrl.language)
        .combineLatest(ctrl.previewCut)
        .map { case ((((d, pid), urls), lang), clipCut) =>
          val page        = d.page(pid).getOrElse(d.pages.head)
          val placeholder = if lang == mpbuilder.shared.Language.Cs then "Klikněte pro fotku" else "Add a photo"
          val clipped     = clipCut && d.format.cut.isDefined
          val mode        = if clipped then RenderMode.Preview else RenderMode.Editor
          DesignSvg.renderPage(
            d,
            page,
            RenderOptions(urls.get, mode, idPrefix = "cv", clipToTrim = clipped, placeholderLabel = placeholder)
          )
        }

    val sizeSignal = ctrl.doc
      .combineLatest(ctrl.previewCut)
      .map { case (d, clipCut) =>
        val clipped = clipCut && d.format.cut.isDefined
        (DesignSvg.viewBox(d.format, clipToTrim = clipped), clipped)
      }
      .combineLatest(ctrl.zoom)

    div(
      cls                               := "ve-canvas",
      dataAttr(EditorBridge.CanvasAttr) := "true",
      sizeSignal.render { case ((box, clipped), zoom) =>
        div(
          cls                             := (if clipped then "ve-page-wrap ve-page-wrap-cut" else "ve-page-wrap"),
          dataAttr(EditorBridge.PageAttr) := s"${box.x} ${box.y} ${box.width} ${box.height}",
          width                           := s"${(box.width * zoom)}px",
          height                          := s"${(box.height * zoom)}px",
          artSignal.render(svg => div(cls := "ve-page-art", rawHtml(svg))),
          overlay(ctrl)
        )
      }
    )

  private final case class OverlayState(
      doc: DesignDocument,
      pageId: PageId,
      selection: List[ElementId],
      preview: List[GesturePreview],
      guides: List[SnapGuide],
      zoom: Double,
      showGuides: Boolean,
      previewCut: Boolean
  ) derives CanEqual

  private def overlay(ctrl: EditorController): UI =
    val state =
      ctrl.doc
        .combineLatest(ctrl.pageId)
        .combineLatest(ctrl.selection)
        .combineLatest(ctrl.preview)
        .combineLatest(ctrl.guides)
        .combineLatest(ctrl.zoom)
        .combineLatest(ctrl.showGuides)
        .combineLatest(ctrl.previewCut)
        .map { case (((((((d, pid), sel), prev), gd), z), sg), pc) => OverlayState(d, pid, sel, prev, gd, z, sg, pc) }

    state.render { st =>
      val f                                        = st.doc.format
      val clipped                                  = st.previewCut && f.cut.isDefined
      val vb                                       = DesignSvg.viewBox(f, clipToTrim = clipped)
      val px                                       = 1.0 / math.max(0.1, st.zoom) // one screen pixel in mm
      val page                                     = st.doc.page(st.pageId).getOrElse(st.doc.pages.head)
      val frames: List[(DesignElement, Placement)] =
        st.selection.flatMap(id => page.element(id)).map { el =>
          el -> st.preview.find(_.id == el.id).map(_.current).getOrElse(el.frame)
        }
      svg.svg(
        svg.cls                 := "ve-overlay",
        svg.viewBox             := s"${vb.x * U} ${vb.y * U} ${vb.width * U} ${vb.height * U}",
        svg.preserveAspectRatio := "xMidYMid",
        guidesLayer(f, st.showGuides && !clipped, px) ++ snapLayer(st.guides, vb) ++ selectionLayer(frames, px)
      )
    }

  private type SvgChild = SvgElement

  private def svgData(name: String) = svg.svgAttr(s"data-$name", StringAsIsCodec, namespace = None)

  private def rect(r: Rect, mods: Modifier[SvgElement]*): SvgChild =
    svg.rect(
      svg.x      := (r.x * U).toString,
      svg.y      := (r.y * U).toString,
      svg.width  := (r.width * U).toString,
      svg.height := (r.height * U).toString,
      mods
    )

  private def guidesLayer(f: DesignFormat, show: Boolean, px: Double): List[SvgChild] =
    if !show then Nil
    else
      val b       = DesignSvg.viewBox(f, clipToTrim = false)
      val t       = f.trimBox
      val binding = f.bindingZone.toList.map(z => rect(z, svg.cls := "ve-binding-zone"))
      CutGeometry.resolvePath(f).filter(_.nonEmpty) match
        case Some(cutPath) =>
          val cutD       = CutGeometry.toSvgPathD(cutPath, U)
          val outerShade = svg.path(
            svg.cls      := "ve-bleed-shade",
            svg.fillRule := "evenodd",
            svg.d        := s"M${b.x * U} ${b.y * U}h${b.width * U}v${b.height * U}h${-b.width * U}Z $cutD"
          )
          val isKiss  = f.cut.exists(_.kind == CutKind.KissCut)
          val cutLine = svg.path(
            svg.cls  := "ve-trim-line",
            svg.fill := "none",
            svg.d    := cutD,
            if isKiss then svg.strokeDashArray := "8 5" else emptyMod
          )
          val backingLine =
            CutGeometry.backingRect(f).toList.map(r => rect(r, svg.cls := "ve-safe-line", svg.fill := "none"))
          List(outerShade, cutLine) ++ backingLine ++ binding
        case None =>
          val bleedShade = svg.path(
            svg.cls      := "ve-bleed-shade",
            svg.fillRule := "evenodd",
            svg.d := s"M${b.x * U} ${b.y * U}h${b.width * U}v${b.height * U}h${-b.width * U}Z M${t.x * U} ${t.y * U}v${t.height * U}h${t.width * U}v${-t.height * U}Z"
          )
          List(
            bleedShade,
            rect(t, svg.cls         := "ve-trim-line", svg.fill := "none"),
            rect(f.safeBox, svg.cls := "ve-safe-line", svg.fill := "none", svg.strokeDashArray := "6 4")
          ) ++ binding

  private def line(classes: String, x1: Double, y1: Double, x2: Double, y2: Double): SvgChild =
    svg.line(
      svg.cls := classes,
      svg.x1  := x1.toString,
      svg.y1  := y1.toString,
      svg.x2  := x2.toString,
      svg.y2  := y2.toString
    )

  private def snapLayer(guides: List[SnapGuide], vb: Rect): List[SvgChild] =
    guides.map {
      case SnapGuide(GuideAxis.Vertical, x)   => line("ve-snap-line", x * U, vb.y * U, x * U, vb.bottom * U)
      case SnapGuide(GuideAxis.Horizontal, y) => line("ve-snap-line", vb.x * U, y * U, vb.right * U, y * U)
    }

  private def selectionLayer(frames: List[(DesignElement, Placement)], px: Double): List[SvgChild] =
    val outlines: List[SvgChild] = frames.map { case (el, fr) =>
      val pts = fr.corners.map(p => s"${p.x * U},${p.y * U}").mkString(" ")
      svg.polygon(
        svg.cls    := (if el.locked then "ve-sel-outline ve-sel-locked" else "ve-sel-outline"),
        svg.points := pts
      )
    }
    val handles: List[SvgChild] = frames match
      case (el, fr) :: Nil if !el.locked =>
        val size   = 9 * px
        val c      = fr.center
        val local  = (dx: Double, dy: Double) => DesignGeometry.rotateAround(Point(c.x + dx, c.y + dy), c, fr.rotation)
        val hw     = fr.width / 2
        val hh     = fr.height / 2
        val isLine = el.content match
          case ElementContent.Shape(ShapeKind.Line, _, _, _) => true
          case _                                             => false
        val positions = List(
          Handle.NW -> (-hw, -hh),
          Handle.N  -> (0.0, -hh),
          Handle.NE -> (hw, -hh),
          Handle.E  -> (hw, 0.0),
          Handle.SE -> (hw, hh),
          Handle.S  -> (0.0, hh),
          Handle.SW -> (-hw, hh),
          Handle.W  -> (-hw, 0.0)
        ).filter { case (h, _) => !isLine || h == Handle.E || h == Handle.W }
        val squares = positions.map { case (h, (dx, dy)) =>
          val p = local(dx, dy)
          svg.rect(
            svg.cls                          := s"ve-handle ve-handle-${h.toString.toLowerCase}",
            svgData(EditorBridge.HandleAttr) := h.toString.toLowerCase,
            svg.x                            := ((p.x - size / 2) * U).toString,
            svg.y                            := ((p.y - size / 2) * U).toString,
            svg.width                        := (size * U).toString,
            svg.height                       := (size * U).toString,
            svg.rx                           := (2 * px * U).toString,
            svg.transform                    := s"rotate(${fr.rotation} ${p.x * U} ${p.y * U})"
          )
        }
        val stemTop = local(0, -hh - 26 * px)
        val stemBot = local(0, -hh)
        val rotate  = List[SvgChild](
          line("ve-rotate-stem", stemBot.x * U, stemBot.y * U, stemTop.x * U, stemTop.y * U),
          svg.circle(
            svg.cls                          := "ve-handle ve-handle-rotate",
            svgData(EditorBridge.HandleAttr) := "rotate",
            svg.cx                           := (stemTop.x * U).toString,
            svg.cy                           := (stemTop.y * U).toString,
            svg.r                            := (6 * px * U).toString
          )
        )
        squares ++ rotate
      case _ => Nil
    outlines ++ handles
