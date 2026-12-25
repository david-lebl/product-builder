package mpbuilder.editor.views

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{Button, Icons, TextArea}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n

/** Right-hand property inspector: the selected element(s), or the page & design when nothing is selected.
  *
  * It is rebuilt when another element is selected; edits, undo and autosave only update the mounted controls.
  */
object InspectorView:

  private enum Subject derives CanEqual:
    case Page
    case Element(id: ElementId, kind: String)
    case Many

  def render(ctrl: EditorController): Node =
    val subject = ctrl.selectedElements.map {
      case Nil       => Subject.Page
      case el :: Nil => Subject.Element(el.id, el.content.kindName)
      case _         => Subject.Many
    }.distinct
    sectionTag(
      cls := "ve-inspector",
      cls("ve-inspector-has-selection") <-- subject.map(_ != Subject.Page),
      child <-- subject.map {
        case Subject.Page           => PageInspector(ctrl).render
        case Subject.Element(id, _) =>
          ctrl.selectedElements.unsafeCurrent
            .find(_.id == id)
            .fold(emptyNode: Node)(initial => ElementInspector(ctrl, initial).render)
        case Subject.Many => SelectionInspector(ctrl).many
      }
    )

  def checksPanel(ctrl: EditorController, d: DesignDocument, lang: Language): Node =
    PageInspector(ctrl).checksPanel(d, lang)

/** What all inspectors of a selection share. */
private class SelectionInspector(ctrl: EditorController):
  protected given i18n: AppI18n[Language] = ctrl.i18n

  protected def t(key: String): Signal[String] = i18n.t(key)

  def many: HtmlElement =
    div(
      cls := "ve-stack",
      header("ve-insp-multi"),
      p(
        cls := "ve-hint",
        child.text <-- ctrl.selection.signal.flatMapSwitch(ids =>
          i18n.t("ve-insp-multi-count", Map("count" -> ids.size.toString))
        )
      ),
      arrange
    )

  protected def header(titleKey: String, tools: Node*): Node =
    div(
      cls := "ve-inspector-head",
      h3(cls := "ve-panel-title", child.text <-- t(titleKey)),
      div(
        cls := "ve-row ve-row-tight",
        tools,
        toolButton(Icon.Copy, "Duplicate", ctrl.duplicateSelected),
        toolButton(Icon.Trash, "Delete", ctrl.deleteSelected),
        toolButton(Icon.Close, "Deselect", ctrl.clearSelection)
      )
    )

  protected def arrange: Node =
    panelSection(
      t("ve-insp-arrange"),
      div(
        cls := "ve-row ve-row-wrap",
        toolButton(Icon.ChevronLeft, "Align left", ctrl.alignSelected(AlignMode.Left)),
        toolButton(Icon.Minus, "Align centre", ctrl.alignSelected(AlignMode.CenterH)),
        toolButton(Icon.ChevronRight, "Align right", ctrl.alignSelected(AlignMode.Right)),
        toolButton(Icon.ChevronDown, "Align top", ctrl.alignSelected(AlignMode.Top)),
        toolButton(Icon.Grid, "Align middle", ctrl.alignSelected(AlignMode.Middle)),
        toolButton(Icon.ChevronDown, "Align bottom", ctrl.alignSelected(AlignMode.Bottom))
      ),
      div(
        cls := "ve-row ve-row-wrap",
        Button(t("ve-insp-to-front"), ctrl.reorderSelected(LayerMove.ToFront)).small.ui,
        Button(t("ve-insp-forward"), ctrl.reorderSelected(LayerMove.Forward)).small.ui,
        Button(t("ve-insp-backward"), ctrl.reorderSelected(LayerMove.Backward)).small.ui,
        Button(t("ve-insp-to-back"), ctrl.reorderSelected(LayerMove.ToBack)).small.ui
      )
    )

/** Inspector of one selected element, `initial` as it was when selected. */
private final class ElementInspector(ctrl: EditorController, initial: DesignElement) extends SelectionInspector(ctrl):

  private val id     = initial.id
  private val el     = ctrl.selectedElements.lastOf(initial)(_.find(_.id == id))
  private val locked = el.map(_.locked).distinct

  def render: HtmlElement =
    val (titleKey, specific) = initial.content match
      case c: ElementContent.Text     => ("ve-insp-text", text(c))
      case c: ElementContent.Image    => ("ve-insp-image", image(c))
      case c: ElementContent.Shape    => ("ve-insp-shape", shape(c))
      case c: ElementContent.Clipart  => ("ve-insp-clipart", clipart(c))
      case c: ElementContent.Calendar => ("ve-insp-calendar", calendar(c))
    div(
      cls := "ve-stack",
      header(
        titleKey,
        iconToggle(
          locked.map(if _ then Icon.Lock else Icon.Shield),
          locked.map(if _ then "Unlock" else "Lock"),
          locked,
          ctrl.updateSelected(x => x.copy(locked = !x.locked))
        )
      ),
      child.maybe <-- locked.map(Option.when(_)(p(cls := "ve-hint", child.text <-- t("ve-insp-locked-hint")))),
      specific,
      geometry,
      arrange
    )

  /** Runs `program` only while this element is the selection: an input losing the focus because another element was
    * selected must not write to that one.
    */
  private def ifSelected(program: UIO[Unit]): UIO[Unit] =
    ctrl.selection.get.flatMap(ids => ZIO.whenDiscard(ids == List(id))(program))

  private def updateContent(key: String)(f: ElementContent => ElementContent): UIO[Unit] =
    ifSelected(ctrl.updateSelectedContent(f, Some(key)))

  private def geometry: Node =
    val frame                                         = el.map(_.frame).distinct
    def place(f: Placement => Placement)              = ifSelected(ctrl.setSelectedPlacement(f))
    def side(of: Placement => Double): Signal[Double] = frame.map(of).distinct
    panelSection(
      t("ve-insp-position"),
      div(
        cls := "ve-grid2",
        number("ve-x", t("ve-insp-x"), side(_.x), v => place(_.copy(x = v))).readOnly(locked).ui,
        number("ve-y", t("ve-insp-y"), side(_.y), v => place(_.copy(y = v))).readOnly(locked).ui,
        number("ve-width", t("ve-insp-w"), side(_.width), v => place(_.copy(width = v)), min = 0.5).readOnly(locked).ui,
        number("ve-height", t("ve-insp-h"), side(_.height), v => place(_.copy(height = v)), min = 0.2)
          .readOnly(locked)
          .ui,
        number(
          "ve-rotation",
          t("ve-insp-rotation"),
          side(_.rotation),
          v => place(_.copy(rotation = DesignGeometry.normalizeAngle(v))),
          step = 1,
          min = -360,
          max = 360
        ).readOnly(locked).ui,
        field(
          t("ve-insp-opacity"),
          slider(
            el.map(_.opacity * 100),
            0,
            100,
            1,
            v => ctrl.updateSelected(_.copy(opacity = v / 100.0), Some("opacity"))
          )
        )
      )
    )

  // ── Text ─────────────────────────────────────────────────────────────────

  private def text(initial: ElementContent.Text): HtmlElement =
    val content = el.map(_.content).lastOf(initial) { case c: ElementContent.Text => Some(c); case _ => None }
    val style   = content.map(_.style).distinct

    def update(f: ElementContent.Text => ElementContent.Text, key: String): UIO[Unit] =
      updateContent(key) {
        case tx: ElementContent.Text => f(tx)
        case other                   => other
      }
    def setStyle(f: TextStyle => TextStyle, key: String): UIO[Unit] = update(tx => tx.copy(style = f(tx.style)), key)
    def alignment(glyph: String, label: String, align: TextHAlign): Node =
      textToggle(glyph, label, style.map(_.align == align), setStyle(_.copy(align = align), "align"))

    div(
      cls := "ve-stack",
      TextArea
        .controlled(content.map(_.text), v => update(_.copy(text = v), s"text-${id.value}"), "ve-text")
        .ariaLabel(t("ve-insp-text"))
        .readOnly(locked)
        .rows(4)
        .mods(dataAttr(EditorBridge.TextInputAttr) := id.value)
        .ui,
      selectBox[String](
        "ve-font",
        t("ve-insp-font"),
        FontCatalog.all.map(_.key),
        style.map(_.fontKey),
        k => setStyle(s => s.copy(fontKey = k, weight = FontCatalog.get(k).nearestWeight(s.weight)), "font")
      )(FontCatalog.get(_).family).readOnly(locked).ui,
      div(
        cls := "ve-grid2",
        number(
          "ve-font-size",
          t("ve-insp-size"),
          style.map(_.sizePt).distinct,
          v => setStyle(_.copy(sizePt = v), "size"),
          step = 1,
          min = 3,
          max = 400
        ).readOnly(locked).ui,
        number(
          "ve-line-height",
          t("ve-insp-line-height"),
          style.map(_.lineHeight).distinct,
          v => setStyle(_.copy(lineHeight = v), "lh"),
          step = 0.05,
          min = 0.6,
          max = 4,
          decimals = 2
        ).readOnly(locked).ui
      ),
      div(
        cls := "ve-row ve-row-wrap",
        textToggle(
          "B",
          "Bold",
          style.map(_.bold),
          setStyle(
            s => s.copy(weight = if s.bold then 400 else FontCatalog.get(s.fontKey).nearestWeight(700)),
            "bold"
          ),
          "ve-tool-bold"
        ),
        textToggle(
          "I",
          "Italic",
          style.map(_.italic),
          setStyle(s => s.copy(italic = !s.italic), "italic"),
          "ve-tool-italic"
        ),
        textToggle(
          "U",
          "Underline",
          style.map(_.underline),
          setStyle(s => s.copy(underline = !s.underline), "underline"),
          "ve-tool-underline"
        ),
        textToggle(
          "Aa",
          "Uppercase",
          style.map(_.uppercase),
          setStyle(s => s.copy(uppercase = !s.uppercase), "upper")
        ),
        span(cls := "ve-divider"),
        alignment("⇤", "Left", TextHAlign.Left),
        alignment("↔", "Centre", TextHAlign.Center),
        alignment("⇥", "Right", TextHAlign.Right),
        alignment("☰", "Justify", TextHAlign.Justify)
      ),
      selectBox[TextVAlign](
        "ve-valign",
        t("ve-insp-valign"),
        List(TextVAlign.Top, TextVAlign.Middle, TextVAlign.Bottom),
        style.map(_.verticalAlign),
        v => setStyle(_.copy(verticalAlign = v), "valign")
      ) {
        case TextVAlign.Top    => "↑"
        case TextVAlign.Middle => "↕"
        case TextVAlign.Bottom => "↓"
      }.readOnly(locked).ui,
      field(
        t("ve-insp-letter-spacing"),
        slider(style.map(_.letterSpacingEm * 100), -10, 50, 1, v => setStyle(_.copy(letterSpacingEm = v / 100.0), "ls"))
      ),
      panelSection(
        t("ve-insp-color"),
        colorPicker(style.map(s => Some(s.color)), col => setStyle(_.copy(color = col), "color"))
      )
    )

  // ── Image ────────────────────────────────────────────────────────────────

  private def image(initial: ElementContent.Image): HtmlElement =
    val content = el.map(_.content).lastOf(initial) { case c: ElementContent.Image => Some(c); case _ => None }
    val asset   = content.combineWithFn(ctrl.doc.signal)((c, d) => c.asset.flatMap(d.asset)).distinct
    val dpi     = el.combineWithFn(content, asset)((e, c, photo) =>
      photo.map(a => DesignGeometry.effectiveDpi(e.frame, c.crop, a.pixelWidth, a.pixelHeight))
    )

    def update(f: ElementContent.Image => ElementContent.Image, key: String): UIO[Unit] =
      updateContent(key) {
        case img: ElementContent.Image => f(img)
        case other                     => other
      }
    def crop(f: ImageCrop => ImageCrop, key: String): UIO[Unit] = update(i => i.copy(crop = f(i.crop)), key)

    def empty: HtmlElement =
      div(
        cls := "ve-callout",
        p(child.text <-- t("ve-insp-image-empty")),
        uploadButton(t("ve-photos-upload")).small.ui
      )

    def filled: HtmlElement =
      div(
        cls := "ve-stack",
        div(
          cls := "ve-row ve-row-between",
          span(cls := "ve-file-name", child.text <-- asset.map(_.fold("")(_.fileName))),
          child.maybe <-- dpi.distinct.map(_.map { v =>
            val tone =
              if v < DesignPreflight.MinDpi then "bad"
              else if v < DesignPreflight.RecommendedDpi then "warn"
              else "good"
            span(cls := s"ve-pill ve-pill-$tone", s"$v DPI")
          })
        ),
        div(
          cls := "ve-row",
          textToggle(
            "Fill",
            "Fill",
            content.map(_.crop.fit == ImageFit.Cover),
            crop(_.copy(fit = ImageFit.Cover), "fit")
          ),
          textToggle(
            "Fit",
            "Fit",
            content.map(_.crop.fit == ImageFit.Contain),
            crop(_.copy(fit = ImageFit.Contain), "fit")
          ),
          Button(t("ve-insp-image-remove"), update(_.copy(asset = None), "clear")).ghost.small.ui
        ),
        field(
          t("ve-insp-zoom"),
          slider(content.map(_.crop.zoom * 100), 100, 400, 5, v => crop(_.copy(zoom = v / 100.0), "zoom"))
        ),
        field(
          t("ve-insp-focus-x"),
          slider(content.map(_.crop.focusX * 100), 0, 100, 1, v => crop(_.copy(focusX = v / 100.0), "fx"))
        ),
        field(
          t("ve-insp-focus-y"),
          slider(content.map(_.crop.focusY * 100), 0, 100, 1, v => crop(_.copy(focusY = v / 100.0), "fy"))
        ),
        selectBox[ImageFilter](
          "ve-filter",
          t("ve-insp-filter"),
          List(ImageFilter.Original, ImageFilter.Grayscale, ImageFilter.Sepia),
          content.map(_.filter),
          f => update(_.copy(filter = f), "filter")
        ) {
          case ImageFilter.Original  => "Original"
          case ImageFilter.Grayscale => "B&W"
          case ImageFilter.Sepia     => "Sepia"
        }.readOnly(locked).ui
      )

    div(
      cls := "ve-stack",
      child <-- asset.map(_.isDefined).distinct.map(if _ then filled else empty),
      field(
        t("ve-insp-radius"),
        slider(content.map(_.cornerRadiusMm), 0, 30, 0.5, v => update(_.copy(cornerRadiusMm = v), "radius"))
      ),
      border(content.map(_.stroke), Stroke(DesignColor.White, 1.5), 0.2, 8, dashes = false) {
        case ("toggle", f) => update(i => i.copy(stroke = f(i.stroke)), "border")
        case (key, f)      => update(i => i.copy(stroke = f(i.stroke)), s"b$key")
      }
    )

  /** Border on / off, dashes, width & colour. `update` receives what changed (`toggle`, `w`idth, `c`olour). */
  private def border(
      stroke: Signal[Option[Stroke]],
      default: Stroke,
      minWidth: Double,
      maxWidth: Double,
      dashes: Boolean
  )(update: (String, Option[Stroke] => Option[Stroke]) => UIO[Unit]): Node =
    val current = stroke.lastOf(default)(identity)
    panelSection(
      t("ve-insp-border"),
      div(
        cls := "ve-row",
        textToggle("—", "No border", stroke.map(_.isEmpty), update("toggle", _ => None)),
        textToggle("▢", "Border", stroke.map(_.isDefined), update("toggle", s => Some(s.getOrElse(default)))),
        Option.when(dashes)(
          textToggle(
            "┄",
            "Dashed",
            stroke.map(_.exists(_.dash == StrokeDash.Dashed)),
            update("toggle", s => Some(s.getOrElse(default).copy(dash = StrokeDash.Dashed)))
          )
        )
      ),
      child.maybe <-- stroke
        .map(_.isDefined)
        .distinct
        .map(
          Option.when(_)(
            div(
              cls := "ve-stack",
              field(
                t("ve-insp-border-width"),
                slider(current.map(_.widthMm), minWidth, maxWidth, 0.1, v => update("w", _.map(_.copy(widthMm = v))))
              ),
              colorPicker(current.map(s => Some(s.color)), col => update("c", _.map(_.copy(color = col))))
            )
          )
        )
    )

  // ── Shape, clipart ───────────────────────────────────────────────────────

  private def shape(initial: ElementContent.Shape): HtmlElement =
    val content = el.map(_.content).lastOf(initial) { case c: ElementContent.Shape => Some(c); case _ => None }

    def update(f: ElementContent.Shape => ElementContent.Shape, key: String): UIO[Unit] =
      updateContent(key) {
        case s: ElementContent.Shape => f(s)
        case other                   => other
      }
    val fillColor = content.map(_.fill match
      case Fill.Solid(col)          => Some(col)
      case Fill.Gradient(col, _, _) => Some(col)
      case Fill.NoFill              => None)
    div(
      cls := "ve-stack",
      panelSection(
        t("ve-insp-fill"),
        div(
          cls := "ve-row",
          textToggle("∅", "No fill", content.map(_.fill == Fill.NoFill), update(_.copy(fill = Fill.NoFill), "fill"))
        ),
        colorPicker(fillColor, col => update(_.copy(fill = Fill.Solid(col)), "fill"))
      ),
      border(content.map(_.stroke), Stroke(DesignColor.Ink, 0.5), 0.1, 6, dashes = true) {
        case ("toggle", f) => update(s => s.copy(stroke = f(s.stroke)), "stroke")
        case (key, f)      => update(s => s.copy(stroke = f(s.stroke)), s"s$key")
      },
      if initial.kind == ShapeKind.Rectangle then
        field(
          t("ve-insp-radius"),
          slider(content.map(_.cornerRadiusMm), 0, 40, 0.5, v => update(_.copy(cornerRadiusMm = v), "radius"))
        )
      else emptyNode
    )

  private def clipart(initial: ElementContent.Clipart): Node =
    val content = el.map(_.content).lastOf(initial) { case c: ElementContent.Clipart => Some(c); case _ => None }
    panelSection(
      t("ve-insp-color"),
      colorPicker(
        content.map(c => Some(c.color)),
        col =>
          updateContent("clip-color") {
            case cl: ElementContent.Clipart => cl.copy(color = col)
            case other                      => other
          }
      )
    )

  private def calendar(initial: ElementContent.Calendar): HtmlElement =
    val spec = el.map(_.content).lastOf(initial.spec) { case ElementContent.Calendar(s) => Some(s); case _ => None }
    def update(f: CalendarSpec => CalendarSpec): UIO[Unit] =
      updateContent("calendar") {
        case ElementContent.Calendar(s) => ElementContent.Calendar(f(s))
        case other                      => other
      }
    CalendarSettings.render(spec, "ve-cal-month", (year, month) => update(_.copy(year = year, month = month)), update)

/** Calendar settings of one month grid, or of every calendar in the design. */
private object CalendarSettings:

  def render(
      spec: Signal[CalendarSpec],
      monthKey: String,
      setStart: (Int, Int) => UIO[Unit],
      update: (CalendarSpec => CalendarSpec) => UIO[Unit]
  )(using i18n: AppI18n[Language]): HtmlElement =
    div(
      cls := "ve-stack",
      div(
        cls := "ve-grid2",
        selectBox[Int](
          "ve-cal-month",
          i18n.t(monthKey),
          (1 to 12).toList,
          spec.map(_.month),
          m => ZIO.suspendSucceed(setStart(spec.unsafeCurrent.year, m))
        )(m => i18n.language.map(CalendarMath.monthName(m, _))).ui,
        selectBox[Int](
          "ve-cal-year",
          i18n.t("ve-cal-year"),
          spec.map(s => (s.year - 2 to s.year + 3).toList).distinct,
          spec.map(_.year),
          y => ZIO.suspendSucceed(setStart(y, spec.unsafeCurrent.month))
        )(_.toString).ui
      ),
      div(
        cls := "ve-grid2",
        selectBox[Language](
          "ve-cal-language",
          i18n.t("ve-cal-language"),
          List(Language.Cs, Language.En),
          spec.map(_.language),
          l => update(_.copy(language = l))
        )(l => if l == Language.Cs then "Čeština" else "English").ui,
        selectBox[WeekStart](
          "ve-cal-week-start",
          i18n.t("ve-cal-week-start"),
          List(WeekStart.Monday, WeekStart.Sunday),
          spec.map(_.weekStart),
          w => update(_.copy(weekStart = w))
        )(day =>
          i18n.language.map(lang =>
            (day, lang) match
              case (WeekStart.Monday, Language.Cs) => "Pondělí"
              case (WeekStart.Monday, _)           => "Monday"
              case (WeekStart.Sunday, Language.Cs) => "Neděle"
              case (WeekStart.Sunday, _)           => "Sunday"
          )
        ).ui
      ),
      div(
        cls := "ve-row ve-row-wrap",
        textToggle(
          "CZ",
          "Czech holidays",
          spec.map(_.holidays == HolidaySet.Czech),
          update(s =>
            s.copy(holidays = if s.holidays == HolidaySet.Czech then HolidaySet.NoHolidays else HolidaySet.Czech)
          )
        ),
        textToggle(
          "#",
          "Week numbers",
          spec.map(_.showWeekNumbers),
          update(s => s.copy(showWeekNumbers = !s.showWeekNumbers))
        ),
        textToggle("▦", "Grid", spec.map(_.showGrid), update(s => s.copy(showGrid = !s.showGrid))),
        textToggle("Aa", "Header", spec.map(_.showHeader), update(s => s.copy(showHeader = !s.showHeader)))
      ),
      selectBox[String](
        "ve-cal-font",
        i18n.t("ve-insp-font"),
        FontCatalog.all.map(_.key),
        spec.map(_.fontKey),
        k => update(_.copy(fontKey = k))
      )(FontCatalog.get(_).family).ui,
      panelSection(
        i18n.t("ve-cal-accent"),
        colorPicker(spec.map(s => Some(s.headerColor)), col => update(_.copy(headerColor = col)))
      ),
      panelSection(
        i18n.t("ve-cal-weekend"),
        colorPicker(spec.map(s => Some(s.weekendColor)), col => update(_.copy(weekendColor = col)))
      )
    )

/** Page & design inspector, shown while nothing is selected. */
private final class PageInspector(ctrl: EditorController):
  private given i18n: AppI18n[Language] = ctrl.i18n

  private def t(key: String): Signal[String] = i18n.t(key)

  def render: HtmlElement =
    val doc = ctrl.doc.signal
    val cut = ctrl.doc.mapDistinct(_.format.cut)

    val calendar =
      doc.map(_.allElements.collectFirst { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) => s })
    div(
      cls := "ve-stack",
      div(
        cls := "ve-inspector-head",
        h3(
          cls := "ve-panel-title",
          child.text <-- doc.combineWithFn(ctrl.pageId.signal, ctrl.language)((d, pid, lang) =>
            DesignSvg.pageLabel(d, d.page(pid).getOrElse(d.pages.head), lang)
          )
        )
      ),
      div(
        cls := "ve-facts",
        fact(t("ve-fact-format"), doc.map(d => s"${fmt(d.format.trimWidthMm)} × ${fmt(d.format.trimHeightMm)} mm")),
        fact(t("ve-fact-bleed"), doc.map(d => s"${fmt(d.format.bleedMm)} mm")),
        fact(t("ve-fact-safe"), doc.map(d => s"${fmt(d.format.safeMarginMm)} mm")),
        child <-- cut
          .map(_.isDefined)
          .distinct
          .map {
            case true =>
              button(
                typ := "button",
                cls := "ve-fact ve-fact-btn",
                onClick.run(ctrl.panel.set(Some(LeftPanel.Cut))),
                span(cls := "ve-fact-label", child.text <-- t("ve-fact-cut")),
                span(
                  cls := "ve-fact-value",
                  child.text <-- cut.combineWithFn(ctrl.language)((spec, lang) => spec.fold("")(cutSummary(_, lang)))
                )
              )
            case false => fact(t("ve-fact-pages"), doc.map(_.pages.size.toString))
          }
      ),
      child <-- cut.map(_.map(_.kind)).distinct.map(legend),
      child.maybe <-- calendar
        .map(_.isDefined)
        .distinct
        .map(
          Option.when(_)(
            panelSection(
              t("ve-cal-settings"),
              CalendarSettings.render(
                calendar.lastOf(calendar.unsafeCurrent.get)(identity),
                "ve-cal-start-month",
                ctrl.setCalendarStart,
                ctrl.updateCalendars
              )
            )
          )
        ),
      child <-- doc.combineWithFn(ctrl.language)(checksPanel)
    )

  private def legend(cut: Option[CutKind]): Node = cut match
    case Some(kind) =>
      val kiss = kind == CutKind.KissCut
      div(
        cls := "ve-legend",
        span(cls := (if kiss then "ve-legend-swatch ve-legend-kiss" else "ve-legend-swatch ve-legend-bleed")),
        span(child.text <-- t(if kiss then "ve-legend-kiss" else "ve-legend-cut")),
        if kiss then
          div(
            display.contents,
            span(cls := "ve-legend-swatch ve-legend-backing"),
            span(child.text <-- t("ve-legend-backing"))
          )
        else emptyNode
      )
    case None =>
      div(
        cls := "ve-legend",
        span(cls := "ve-legend-swatch ve-legend-bleed"),
        span(child.text <-- t("ve-legend-bleed")),
        span(cls := "ve-legend-swatch ve-legend-safe"),
        span(child.text <-- t("ve-legend-safe"))
      )

  private def cutSummary(spec: CutSpec, lang: Language): String =
    val cs    = lang == Language.Cs
    val shape = spec.shape match
      case CutShape.AutoContour(_, _, _, _, _, _) => if cs then "Auto-obrys" else "Auto-contour"
      case CutShape.Rectangle(r) if r <= 0.1      => if cs then "Čtverec" else "Square"
      case CutShape.Rectangle(_)                  => if cs then "Zaoblený" else "Rounded"
      case CutShape.Ellipse                       => if cs then "Kruh" else "Circle"
      case CutShape.Pill                          => if cs then "Pilulka" else "Pill"
      case CutShape.Polygon(_, _)                 => if cs then "Mnohoúhelník" else "Polygon"
      case CutShape.Star(_, _)                    => if cs then "Hvězda" else "Star"
      case CutShape.Heart                         => if cs then "Srdce" else "Heart"
      case CutShape.Arch                          => if cs then "Oblouk" else "Arch"
      case CutShape.ScallopedBadge(_)             => if cs then "Odznak" else "Badge"
    val kind = spec.kind match
      case CutKind.ThruCut => if cs then "Výsek" else "Die-cut"
      case CutKind.KissCut => if cs then "Nářez" else "Kiss-cut"
    s"$kind · $shape"

  private def fact(label: Signal[String], value: Signal[String]): Node =
    div(
      cls := "ve-fact",
      span(cls := "ve-fact-label", child.text <-- label),
      span(cls := "ve-fact-value", child.text <-- value)
    )

  def checksPanel(d: DesignDocument, lang: Language): Node =
    val issues = DesignPreflight.check(d)
    panelSection(
      t("ve-checks-title"),
      if issues.isEmpty then
        div(cls := "ve-check ve-check-ok", Icons(Icon.CheckCircle, 16), span(child.text <-- t("ve-checks-ok")))
      else
        div(
          cls := "ve-stack ve-stack-tight",
          issues.take(30).map { issue =>
            val page  = d.page(issue.pageId)
            val label = page.map(p => DesignSvg.pageLabel(d, p, lang)).getOrElse("")
            val tone  = issue.severity match
              case IssueSeverity.Error   => "ve-check ve-check-error"
              case IssueSeverity.Warning => "ve-check ve-check-warn"
              case IssueSeverity.Info    => "ve-check ve-check-info"
            val onFix: UIO[Unit] =
              if issue.elementId.isDefined then ctrl.selectPage(issue.pageId) *> ctrl.select(issue.elementId.toList)
              else ctrl.selectPage(issue.pageId) *> ctrl.panel.set(Some(LeftPanel.Cut))
            button(
              typ := "button",
              cls := tone,
              onClick.run(onFix),
              Icons(if issue.severity == IssueSeverity.Error then Icon.XCircle else Icon.AlertTriangle, 15),
              span(
                cls := "ve-check-text",
                span(child.text <-- issueText(issue.kind)),
                span(cls := "ve-check-page", s" · $label")
              )
            )
          }
        )
    )

  private def issueText(kind: IssueKind): Signal[String] = kind match
    case IssueKind.VeryLowResolution(dpi)    => i18n.t("ve-issue-very-low-res", Map("dpi" -> dpi.toString))
    case IssueKind.LowResolution(dpi)        => i18n.t("ve-issue-low-res", Map("dpi" -> dpi.toString))
    case IssueKind.EmptyPhotoSlot            => i18n.t("ve-issue-empty-slot")
    case IssueKind.OutsideSafeArea           => i18n.t("ve-issue-safe-area")
    case IssueKind.ExtendToBleed             => i18n.t("ve-issue-bleed")
    case IssueKind.InBindingZone             => i18n.t("ve-issue-binding")
    case IssueKind.TextTooSmall(pt)          => i18n.t("ve-issue-text-small", Map("size" -> fmt(pt)))
    case IssueKind.EmptyText                 => i18n.t("ve-issue-empty-text")
    case IssueKind.MissingImage              => i18n.t("ve-issue-missing-image")
    case IssueKind.NotUploaded               => i18n.t("ve-issue-not-uploaded")
    case IssueKind.EmptyCutPath              => i18n.t("ve-issue-empty-cut")
    case IssueKind.DisconnectedCutIslands(n) =>
      i18n.t("ve-issue-cut-islands", Map("count" -> n.toString))
    case IssueKind.SharpCutCorners(deg) =>
      i18n.t("ve-issue-cut-sharp", Map("angle" -> deg.toString))
