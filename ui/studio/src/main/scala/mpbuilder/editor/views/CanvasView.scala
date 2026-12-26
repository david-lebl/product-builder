package mpbuilder.editor.views

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.editor.*

/** The interactive page canvas.
  *
  * Two stacked layers share one coordinate system (`DesignSvg.U` units per mm, bleed box as viewBox):
  *   1. **Art** — the page rendered by the shared [[DesignSvg]] renderer (exactly what previews and the print
  *      pipeline draw), injected as markup. Elements carry `data-ve-el` for hit-testing by the browser bridge.
  *   2. **Overlay** — Laminar SVG with bleed/safe/binding guides, snap lines, the selection box and its resize /
  *      rotate handles (`data-ve-handle`). It ignores pointer events except on the handles.
  */
object CanvasView:

  private val U = DesignSvg.U

  def render(ctrl: EditorController): Node =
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
      child <-- sizeSignal.map({ case ((box, clipped), zoom) =>
        div(
          cls                             := (if clipped then "ve-page-wrap ve-page-wrap-cut" else "ve-page-wrap"),
          dataAttr(EditorBridge.PageAttr) := s"${box.x} ${box.y} ${box.width} ${box.height}",
          width                           := s"${(box.width * zoom)}px",
          height                          := s"${(box.height * zoom)}px",
          child <-- artSignal.map(svg => div(cls := "ve-page-art", innerHtml := svg)),
          overlay(ctrl)
        )
      })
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

  private def overlay(ctrl: EditorController): Node =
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

    div(
      display.contents,
      child <-- state.map({ st =>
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
      })
    )

  private type Shape = SvgElement

  private def rect(r: Rect, mods: Modifier[SvgElement]*): Shape =
    svg.rect(
      svg.x      := s"${r.x * U}",
      svg.y      := s"${r.y * U}",
      svg.width  := s"${r.width * U}",
      svg.height := s"${r.height * U}",
      mods
    )

  private def path(classes: String, d: String, mods: Modifier[SvgElement]*): Shape =
    svg.path(svg.cls := classes, svg.d := d, mods)

  private def guidesLayer(f: DesignFormat, show: Boolean, px: Double): List[Shape] =
    if !show then Nil
    else
      val b       = DesignSvg.viewBox(f, clipToTrim = false)
      val t       = f.trimBox
      val binding = f.bindingZone.toList.map(z => rect(z, svg.cls := "ve-binding-zone"))
      CutGeometry.resolvePath(f).filter(_.nonEmpty) match
        case Some(cutPath) =>
          val cutD       = CutGeometry.toSvgPathD(cutPath, U)
          val outerShade = path(
            "ve-bleed-shade",
            s"M${b.x * U} ${b.y * U}h${b.width * U}v${b.height * U}h${-b.width * U}Z $cutD",
            svg.fillRule := "evenodd"
          )
          val isKiss  = f.cut.exists(_.kind == CutKind.KissCut)
          val cutLine =
            path("ve-trim-line", cutD, svg.fill := "none", if isKiss then svg.strokeDashArray := "8 5" else emptyMod)
          val backingLine =
            CutGeometry.backingRect(f).toList.map(r => rect(r, svg.cls := "ve-safe-line", svg.fill := "none"))
          List(outerShade, cutLine) ++ backingLine ++ binding
        case None =>
          val bleedShade = path(
            "ve-bleed-shade",
            s"M${b.x * U} ${b.y * U}h${b.width * U}v${b.height * U}h${-b.width * U}Z M${t.x * U} ${t.y * U}v${t.height * U}h${t.width * U}v${-t.height * U}Z",
            svg.fillRule := "evenodd"
          )
          List(
            bleedShade,
            rect(t, svg.cls         := "ve-trim-line", svg.fill := "none"),
            rect(f.safeBox, svg.cls := "ve-safe-line", svg.fill := "none", svg.strokeDashArray := "6 4")
          ) ++ binding

  private def line(classes: String, x1: Double, y1: Double, x2: Double, y2: Double): Shape =
    svg.line(svg.cls := classes, svg.x1 := s"$x1", svg.y1 := s"$y1", svg.x2 := s"$x2", svg.y2 := s"$y2")

  private def snapLayer(guides: List[SnapGuide], vb: Rect): List[Shape] =
    guides.map {
      case SnapGuide(GuideAxis.Vertical, x)   => line("ve-snap-line", x * U, vb.y * U, x * U, vb.bottom * U)
      case SnapGuide(GuideAxis.Horizontal, y) => line("ve-snap-line", vb.x * U, y * U, vb.right * U, y * U)
    }

  private def selectionLayer(frames: List[(DesignElement, Placement)], px: Double): List[Shape] =
    val outlines: List[Shape] = frames.map { case (el, fr) =>
      val pts = fr.corners.map(p => s"${p.x * U},${p.y * U}").mkString(" ")
      svg.polygon(
        svg.cls    := (if el.locked then "ve-sel-outline ve-sel-locked" else "ve-sel-outline"),
        svg.points := pts
      )
    }
    val handles: List[Shape] = frames match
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
            svg.cls := s"ve-handle ve-handle-${h.toString.toLowerCase}",
            svg.svgAttr(
              s"data-${EditorBridge.HandleAttr}",
              com.raquo.laminar.codecs.StringAsIsCodec,
              None
            )             := h.toString.toLowerCase,
            svg.x         := s"${(p.x - size / 2) * U}",
            svg.y         := s"${(p.y - size / 2) * U}",
            svg.width     := s"${size * U}",
            svg.height    := s"${size * U}",
            svg.rx        := s"${2 * px * U}",
            svg.transform := s"rotate(${fr.rotation} ${p.x * U} ${p.y * U})"
          )
        }
        val stemTop = local(0, -hh - 26 * px)
        val stemBot = local(0, -hh)
        val rotate  = List[Shape](
          line("ve-rotate-stem", stemBot.x * U, stemBot.y * U, stemTop.x * U, stemTop.y * U),
          svg.circle(
            svg.cls := "ve-handle ve-handle-rotate",
            svg.svgAttr(s"data-${EditorBridge.HandleAttr}", com.raquo.laminar.codecs.StringAsIsCodec, None) := "rotate",
            svg.cx := s"${stemTop.x * U}",
            svg.cy := s"${stemTop.y * U}",
            svg.r  := s"${6 * px * U}"
          )
        )
        squares ++ rotate
      case _ => Nil
    outlines ++ handles
