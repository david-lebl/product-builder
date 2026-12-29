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
import mpbuilder.ui.kit.components.{Button, Icons, Live, SelectField, TextArea}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** Right-hand property inspector: the selected element(s), or the page & design when nothing is selected.
  *
  * Every accepted keystroke changes the document, so nothing with a field inside renders on the document: the controls
  * depend on WHICH elements are selected, and their values are bound.
  */
object InspectorView:

  def render(ctrl: EditorController): UI =
    ctrl.selectedElements
      .combineLatest(ctrl.language)
      .distinctBy((selected, lang) => (selected.map(e => (e.id, e.content.ordinal, e.locked)), lang))
      .render { (selected, lang) =>
        L.sectionTag(
          cls := (if selected.isEmpty then "ve-inspector" else "ve-inspector ve-inspector-has-selection"),
          selected match
            case Nil       => pageInspector(ctrl, lang)
            case el :: Nil => elementInspector(ctrl, el, lang)
            case many      => multiInspector(ctrl, many.size)
        )
      }

  /** The selected element as the inspector shows it: its content `C`, or the element itself. */
  final private class Selected[C](
      ctrl: EditorController,
      val id: ElementId,
      initial: C,
      read: DesignElement => Option[C]
  ):
    /** Once the element is no longer selected there is nothing to read, and this view is about to be replaced. */
    private val content: Signal[C] =
      ctrl.selectedElements.map(_.find(_.id == id).flatMap(read).getOrElse(initial))

    def apply[A](property: C => A): Signal[A] = content.mapDistinct(property)

  private def t(ctrl: EditorController, key: String): Signal[String] = ctrl.i18n.t(key)

  // ── Common ───────────────────────────────────────────────────────────────

  private def header(ctrl: EditorController, titleKey: String, locked: Option[Boolean]): UI =
    div(
      cls := "ve-inspector-head",
      h3(cls := "ve-panel-title", t(ctrl, titleKey)),
      div(
        cls := "ve-row ve-row-tight",
        locked match
          case Some(on) =>
            iconToggle(
              if on then Icon.Lock else Icon.Shield,
              if on then "Unlock" else "Lock",
              Val(on),
              ctrl.updateSelected(x => x.copy(locked = !x.locked))
            )
          case None => UI.empty
        ,
        toolButton(Icon.Copy, "Duplicate", ctrl.duplicateSelected),
        toolButton(Icon.Trash, "Delete", ctrl.deleteSelected),
        toolButton(Icon.Close, "Deselect", ctrl.clearSelection)
      )
    )

  private def arrange(ctrl: EditorController): UI =
    panelSection(
      t(ctrl, "ve-insp-arrange"),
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
        List(
          LayerMove.ToFront  -> "ve-insp-to-front",
          LayerMove.Forward  -> "ve-insp-forward",
          LayerMove.Backward -> "ve-insp-backward",
          LayerMove.ToBack   -> "ve-insp-to-back"
        ).map((move, key) => Button(t(ctrl, key))(_.small, onClick.run(ctrl.reorderSelected(move))))
      )
    )

  private def geometry(ctrl: EditorController, el: Selected[DesignElement], locked: Boolean): UI =
    given AppI18n[?] = ctrl.i18n
    def mm(id: String, labelKey: String, read: Placement => Double, min: Double = -10000)(
        set: (Placement, Double) => Placement
    ): UI =
      numberField(id, t(ctrl, labelKey), el(e => read(e.frame)), min, 10000)(v => ctrl.setSelectedPlacement(set(_, v)))(
        _.suffix   := "mm",
        _.readOnly := locked
      )
    panelSection(
      t(ctrl, "ve-insp-position"),
      div(
        cls := "ve-grid2",
        mm("ve-x", "ve-insp-x", _.x)((p, v) => p.copy(x = v)),
        mm("ve-y", "ve-insp-y", _.y)((p, v) => p.copy(y = v)),
        mm("ve-width", "ve-insp-w", _.width, min = 0.5)((p, v) => p.copy(width = v)),
        mm("ve-height", "ve-insp-h", _.height, min = 0.2)((p, v) => p.copy(height = v)),
        numberField("ve-rotation", t(ctrl, "ve-insp-rotation"), el(_.frame.rotation), -360, 360, step = 1)(v =>
          ctrl.setSelectedPlacement(_.copy(rotation = DesignGeometry.normalizeAngle(v)))
        )(_.suffix := "°", _.readOnly := locked),
        slider(t(ctrl, "ve-insp-opacity"), el(_.opacity * 100), 0, 100, 1)(v =>
          ctrl.updateSelected(_.copy(opacity = v / 100.0), Some("opacity"))
        )
      )
    )

  /** Width and colour of a border, while there is one. */
  private def strokeSettings(ctrl: EditorController, stroke: Signal[Option[Stroke]], minMm: Double, maxMm: Double)(
      set: (Stroke => Stroke, String) => UIO[Unit]
  ): UI =
    UI.when(stroke.map(_.isDefined)) {
      div(
        cls := "ve-stack",
        slider(t(ctrl, "ve-insp-border-width"), stroke.map(_.fold(minMm)(_.widthMm)), minMm, maxMm, 0.1)(v =>
          set(_.copy(widthMm = v), "border-width")
        ),
        colorPicker(stroke.map(_.map(_.color)), c => set(_.copy(color = c), "border-color"))
      )
    }

  // ── Element inspectors ───────────────────────────────────────────────────

  /** `el` is the element as it was when this view was built; its properties come from signals. */
  private def elementInspector(ctrl: EditorController, el: DesignElement, lang: Language): UI =
    def content[C](initial: C)(read: PartialFunction[ElementContent, C]): Selected[C] =
      Selected(ctrl, el.id, initial, e => read.lift(e.content))
    val (titleKey, specific) = el.content match
      case c: ElementContent.Text =>
        ("ve-insp-text", textInspector(ctrl, content(c) { case x: ElementContent.Text => x }, el.locked))
      case c: ElementContent.Image =>
        ("ve-insp-image", imageInspector(ctrl, content(c) { case x: ElementContent.Image => x }, el.locked))
      case c: ElementContent.Shape =>
        ("ve-insp-shape", shapeInspector(ctrl, content(c) { case x: ElementContent.Shape => x }))
      case c: ElementContent.Clipart =>
        ("ve-insp-clipart", clipartInspector(ctrl, content(c) { case x: ElementContent.Clipart => x }))
      case c: ElementContent.Calendar =>
        val spec = content(c.spec) { case ElementContent.Calendar(s) => s }
        ("ve-insp-calendar", calendarInspector(ctrl, spec(identity), lang, document = false, el.locked))
    div(
      cls := "ve-stack",
      header(ctrl, titleKey, Some(el.locked)),
      if el.locked then p(cls := "ve-hint", t(ctrl, "ve-insp-locked-hint")) else UI.empty,
      specific,
      geometry(ctrl, Selected(ctrl, el.id, el, Some(_)), el.locked),
      arrange(ctrl)
    )

  private def multiInspector(ctrl: EditorController, count: Int): UI =
    div(
      cls := "ve-stack",
      header(ctrl, "ve-insp-multi", None),
      p(cls := "ve-hint", ctrl.i18n.t("ve-insp-multi-count", Map("count" -> count.toString))),
      arrange(ctrl)
    )

  private def textInspector(ctrl: EditorController, text: Selected[ElementContent.Text], locked: Boolean): UI =
    given AppI18n[?]                                                                  = ctrl.i18n
    def update(f: ElementContent.Text => ElementContent.Text, key: String): UIO[Unit] =
      ctrl.updateSelectedContent(
        {
          case tx: ElementContent.Text => f(tx)
          case other                   => other
        },
        Some(key)
      )
    def setStyle(f: TextStyle => TextStyle, key: String): UIO[Unit] = update(tx => tx.copy(style = f(tx.style)), key)
    def align(glyph: String, label: String, to: TextHAlign): UI     =
      textToggle(glyph, label, text(_.style.align == to), setStyle(_.copy(align = to), "align"))
    div(
      cls := "ve-stack",
      TextArea(
        FieldPort.of(EditorBridge.TextInputId, text(_.text))(v => update(_.copy(text = v), s"text-${text.id.value}")),
        t(ctrl, "ve-insp-text")
      )(_.hideLabel, _.small, _.readOnly := locked),
      SelectField(
        FieldPort.of("ve-font", text(_.style.fontKey))(k =>
          setStyle(s => s.copy(fontKey = k, weight = FontCatalog.get(k).nearestWeight(s.weight)), "font")
        ),
        t(ctrl, "ve-insp-font")
      )(FontCatalog.all.map(_.key), FontCatalog.get(_).family)(_.small, _.readOnly := locked),
      div(
        cls := "ve-grid2",
        numberField("ve-font-size", t(ctrl, "ve-insp-size"), text(_.style.sizePt), 3, 400, step = 1)(v =>
          setStyle(_.copy(sizePt = v), "size")
        )(_.suffix := "pt", _.readOnly := locked),
        numberField(
          "ve-line-height",
          t(ctrl, "ve-insp-line-height"),
          text(_.style.lineHeight),
          0.6,
          4,
          step = 0.05,
          decimals = 2
        )(v => setStyle(_.copy(lineHeight = v), "lh"))(_.readOnly := locked)
      ),
      div(
        cls := "ve-row ve-row-wrap",
        textToggle(
          "B",
          "Bold",
          text(_.style.bold),
          setStyle(
            s => s.copy(weight = if s.bold then 400 else FontCatalog.get(s.fontKey).nearestWeight(700)),
            "bold"
          ),
          "ve-tool-bold"
        ),
        textToggle(
          "I",
          "Italic",
          text(_.style.italic),
          setStyle(s => s.copy(italic = !s.italic), "italic"),
          "ve-tool-italic"
        ),
        textToggle(
          "U",
          "Underline",
          text(_.style.underline),
          setStyle(s => s.copy(underline = !s.underline), "underline"),
          "ve-tool-underline"
        ),
        textToggle(
          "Aa",
          "Uppercase",
          text(_.style.uppercase),
          setStyle(s => s.copy(uppercase = !s.uppercase), "upper")
        ),
        span(cls := "ve-divider"),
        align("⇤", "Left", TextHAlign.Left),
        align("↔", "Centre", TextHAlign.Center),
        align("⇥", "Right", TextHAlign.Right),
        align("☰", "Justify", TextHAlign.Justify)
      ),
      SelectField(
        FieldPort.of("ve-valign", text(_.style.verticalAlign))(v => setStyle(_.copy(verticalAlign = v), "valign")),
        t(ctrl, "ve-insp-valign")
      )(
        List(TextVAlign.Top, TextVAlign.Middle, TextVAlign.Bottom),
        {
          case TextVAlign.Top    => "↑"
          case TextVAlign.Middle => "↕"
          case TextVAlign.Bottom => "↓"
        }
      )(_.small, _.readOnly := locked),
      slider(t(ctrl, "ve-insp-letter-spacing"), text(_.style.letterSpacingEm * 100), -10, 50, 1)(v =>
        setStyle(_.copy(letterSpacingEm = v / 100.0), "ls")
      ),
      panelSection(
        t(ctrl, "ve-insp-color"),
        colorPicker(text(s => Some(s.style.color)), c => setStyle(_.copy(color = c), "color"))
      )
    )

  private def imageInspector(ctrl: EditorController, image: Selected[ElementContent.Image], locked: Boolean): UI =
    given AppI18n[?]                                                                      = ctrl.i18n
    def setImage(f: ElementContent.Image => ElementContent.Image, key: String): UIO[Unit] =
      ctrl.updateSelectedContent(
        {
          case img: ElementContent.Image => f(img)
          case other                     => other
        },
        Some(key)
      )
    def setCrop(f: ImageCrop => ImageCrop, key: String): UIO[Unit] = setImage(i => i.copy(crop = f(i.crop)), key)
    def cropSlider(labelKey: String, read: ImageCrop => Double, min: Double, max: Double, step: Double, key: String)(
        set: (ImageCrop, Double) => ImageCrop
    ): UI =
      slider(t(ctrl, labelKey), image(i => read(i.crop) * 100), min, max, step)(v => setCrop(set(_, v / 100.0), key))

    /** The photo in the frame with its effective resolution. */
    val photo: Signal[Option[(String, Int)]] =
      ctrl.selectedElements.combineLatest(ctrl.doc).mapDistinct { (selected, d) =>
        for
          el    <- selected.find(_.id == image.id)
          img   <- Option(el.content).collect { case c: ElementContent.Image => c }
          asset <- img.asset.flatMap(d.asset)
        yield asset.fileName -> DesignGeometry.effectiveDpi(el.frame, img.crop, asset.pixelWidth, asset.pixelHeight)
      }

    div(
      cls := "ve-stack",
      photo.render {
        case None =>
          div(
            cls := "ve-callout",
            p(t(ctrl, "ve-insp-image-empty")),
            Button(t(ctrl, "ve-photos-upload"))(
              _.primary,
              _.small,
              _.icon := Icon.Upload,
              dataAttr(EditorBridge.UploadAttr) := "true"
            )
          )
        case Some((fileName, dpi)) =>
          div(
            cls := "ve-row ve-row-between",
            span(cls := "ve-file-name", fileName),
            span(
              cls := (if dpi < DesignPreflight.MinDpi then "ve-pill ve-pill-bad"
                      else if dpi < DesignPreflight.RecommendedDpi then "ve-pill ve-pill-warn"
                      else "ve-pill ve-pill-good"),
              s"$dpi DPI"
            )
          )
      },
      UI.when(photo.map(_.isDefined)) {
        div(
          cls := "ve-stack",
          div(
            cls := "ve-row",
            textToggle(
              "Fill",
              "Fill",
              image(_.crop.fit == ImageFit.Cover),
              setCrop(_.copy(fit = ImageFit.Cover), "fit")
            ),
            textToggle(
              "Fit",
              "Fit",
              image(_.crop.fit == ImageFit.Contain),
              setCrop(_.copy(fit = ImageFit.Contain), "fit")
            ),
            Button(t(ctrl, "ve-insp-image-remove"))(
              _.ghost,
              _.small,
              onClick.run(setImage(_.copy(asset = None), "clear"))
            )
          ),
          cropSlider("ve-insp-zoom", _.zoom, 100, 400, 5, "zoom")((c, v) => c.copy(zoom = v)),
          cropSlider("ve-insp-focus-x", _.focusX, 0, 100, 1, "fx")((c, v) => c.copy(focusX = v)),
          cropSlider("ve-insp-focus-y", _.focusY, 0, 100, 1, "fy")((c, v) => c.copy(focusY = v)),
          SelectField(
            FieldPort.of("ve-filter", image(_.filter))(v => setImage(_.copy(filter = v), "filter")),
            t(ctrl, "ve-insp-filter")
          )(
            List(ImageFilter.Original, ImageFilter.Grayscale, ImageFilter.Sepia),
            {
              case ImageFilter.Original  => "Original"
              case ImageFilter.Grayscale => "B&W"
              case ImageFilter.Sepia     => "Sepia"
            }
          )(_.small, _.readOnly := locked)
        )
      },
      slider(t(ctrl, "ve-insp-radius"), image(_.cornerRadiusMm), 0, 30, 0.5)(v =>
        setImage(_.copy(cornerRadiusMm = v), "radius")
      ),
      panelSection(
        t(ctrl, "ve-insp-border"),
        div(
          cls := "ve-row",
          textToggle("—", "No border", image(_.stroke.isEmpty), setImage(_.copy(stroke = None), "border")),
          textToggle(
            "▢",
            "Border",
            image(_.stroke.isDefined),
            setImage(i => i.copy(stroke = Some(i.stroke.getOrElse(Stroke(DesignColor.White, 1.5)))), "border")
          )
        ),
        strokeSettings(ctrl, image(_.stroke), 0.2, 8)((f, key) => setImage(i => i.copy(stroke = i.stroke.map(f)), key))
      )
    )

  private def shapeInspector(ctrl: EditorController, shape: Selected[ElementContent.Shape]): UI =
    def setShape(f: ElementContent.Shape => ElementContent.Shape, key: String): UIO[Unit] =
      ctrl.updateSelectedContent(
        {
          case s: ElementContent.Shape => f(s)
          case other                   => other
        },
        Some(key)
      )
    def withStroke(f: Stroke => Stroke): UIO[Unit] =
      setShape(s => s.copy(stroke = Some(f(s.stroke.getOrElse(Stroke(DesignColor.Ink, 0.5))))), "stroke")
    val fillColor = shape(_.fill match
      case Fill.Solid(col)          => Some(col)
      case Fill.Gradient(col, _, _) => Some(col)
      case Fill.NoFill              => None)
    div(
      cls := "ve-stack",
      panelSection(
        t(ctrl, "ve-insp-fill"),
        div(
          cls := "ve-row",
          textToggle("∅", "No fill", shape(_.fill == Fill.NoFill), setShape(_.copy(fill = Fill.NoFill), "fill"))
        ),
        colorPicker(fillColor, col => setShape(_.copy(fill = Fill.Solid(col)), "fill"))
      ),
      panelSection(
        t(ctrl, "ve-insp-border"),
        div(
          cls := "ve-row",
          textToggle("—", "No border", shape(_.stroke.isEmpty), setShape(_.copy(stroke = None), "stroke")),
          textToggle("▢", "Border", shape(_.stroke.isDefined), withStroke(identity)),
          textToggle(
            "┄",
            "Dashed",
            shape(_.stroke.exists(_.dash == StrokeDash.Dashed)),
            withStroke(_.copy(dash = StrokeDash.Dashed))
          )
        ),
        strokeSettings(ctrl, shape(_.stroke), 0.1, 6)((f, key) => setShape(s => s.copy(stroke = s.stroke.map(f)), key))
      ),
      UI.when(shape(_.kind == ShapeKind.Rectangle)) {
        slider(t(ctrl, "ve-insp-radius"), shape(_.cornerRadiusMm), 0, 40, 0.5)(v =>
          setShape(_.copy(cornerRadiusMm = v), "radius")
        )
      }
    )

  private def clipartInspector(ctrl: EditorController, clipart: Selected[ElementContent.Clipart]): UI =
    panelSection(
      t(ctrl, "ve-insp-color"),
      colorPicker(
        clipart(c => Some(c.color)),
        col =>
          ctrl.updateSelectedContent(
            {
              case cl: ElementContent.Clipart => cl.copy(color = col)
              case other                      => other
            },
            Some("clip-color")
          )
      )
    )

  /** Calendar settings; `document = true` applies to every calendar in the design (page inspector). */
  private def calendarInspector(
      ctrl: EditorController,
      spec: Signal[CalendarSpec],
      lang: Language,
      document: Boolean,
      locked: Boolean
  ): UI =
    given AppI18n[?]                                       = ctrl.i18n
    def update(f: CalendarSpec => CalendarSpec): UIO[Unit] =
      if document then ctrl.updateCalendars(f)
      else
        ctrl.updateSelectedContent(
          {
            case ElementContent.Calendar(s) => ElementContent.Calendar(f(s))
            case other                      => other
          },
          Some("calendar")
        )

    /** The month a calendar shows; for the whole design, the one it starts with. */
    def setMonth(f: CalendarSpec => CalendarSpec): UIO[Unit] =
      if document then spec.current.map(f).flatMap(s => ctrl.setCalendarStart(s.year, s.month)) else update(f)
    def choice[A](id: String, labelKey: String, read: CalendarSpec => A, options: Live[Seq[A]])(text: A => String)(
        set: A => UIO[Unit]
    ): UI =
      SelectField(FieldPort.of(id, spec.mapDistinct(read))(set), t(ctrl, labelKey))(options, text(_))(
        _.small,
        _.readOnly := locked
      )
    def toggle(glyph: String, label: String, read: CalendarSpec => Boolean)(
        set: (CalendarSpec, Boolean) => CalendarSpec
    ): UI =
      textToggle(glyph, label, spec.mapDistinct(read), update(s => set(s, !read(s))))
    def color(labelKey: String, read: CalendarSpec => DesignColor)(
        set: (CalendarSpec, DesignColor) => CalendarSpec
    ): UI =
      panelSection(
        t(ctrl, labelKey),
        colorPicker(spec.mapDistinct(s => Some(read(s))), c => update(set(_, c)))
      )

    div(
      cls := "ve-stack",
      div(
        cls := "ve-grid2",
        choice[Int]("ve-cal-month", if document then "ve-cal-start-month" else "ve-cal-month", _.month, 1 to 12)(
          CalendarMath.monthName(_, lang)
        )(m => setMonth(_.copy(month = m))),
        choice[Int]("ve-cal-year", "ve-cal-year", _.year, spec.mapDistinct(_.year).map(y => y - 2 to y + 3))(
          _.toString
        )(y => setMonth(_.copy(year = y)))
      ),
      div(
        cls := "ve-grid2",
        choice("ve-cal-language", "ve-cal-language", _.language, List(Language.Cs, Language.En))(l =>
          if l == Language.Cs then "Čeština" else "English"
        )(l => update(_.copy(language = l))),
        choice("ve-cal-week-start", "ve-cal-week-start", _.weekStart, List(WeekStart.Monday, WeekStart.Sunday)) {
          case WeekStart.Monday => if lang == Language.Cs then "Pondělí" else "Monday"
          case WeekStart.Sunday => if lang == Language.Cs then "Neděle" else "Sunday"
        }(w => update(_.copy(weekStart = w)))
      ),
      div(
        cls := "ve-row ve-row-wrap",
        toggle("CZ", "Czech holidays", _.holidays == HolidaySet.Czech)((s, on) =>
          s.copy(holidays = if on then HolidaySet.Czech else HolidaySet.NoHolidays)
        ),
        toggle("#", "Week numbers", _.showWeekNumbers)((s, on) => s.copy(showWeekNumbers = on)),
        toggle("▦", "Grid", _.showGrid)((s, on) => s.copy(showGrid = on)),
        toggle("Aa", "Header", _.showHeader)((s, on) => s.copy(showHeader = on))
      ),
      choice("ve-cal-font", "ve-insp-font", _.fontKey, FontCatalog.all.map(_.key))(FontCatalog.get(_).family)(k =>
        update(_.copy(fontKey = k))
      ),
      color("ve-cal-accent", _.headerColor)((s, c) => s.copy(headerColor = c)),
      color("ve-cal-weekend", _.weekendColor)((s, c) => s.copy(weekendColor = c))
    )

  // ── Page & design inspector ──────────────────────────────────────────────

  private def pageInspector(ctrl: EditorController, lang: Language): UI =
    div(
      cls := "ve-stack",
      ctrl.doc
        .combineLatest(ctrl.pageId)
        .mapDistinct { (d, pid) =>
          (DesignSvg.pageLabel(d, d.page(pid).getOrElse(d.pages.head), lang), d.format, d.pages.size)
        }
        .render((label, format, pages) => pageFacts(ctrl, label, format, pages, lang)),
      // The settings stay while the calendar changes, and go with the last one.
      UI.when(ctrl.doc.mapDistinct(firstCalendar(_).isDefined)) {
        val spec = ctrl.doc.mapDistinct(firstCalendar(_).getOrElse(CalendarSpec(2027, 1)))
        panelSection(t(ctrl, "ve-cal-settings"), calendarInspector(ctrl, spec, lang, document = true, locked = false))
      },
      ctrl.doc.render(checksPanel(ctrl, _, lang))
    )

  private def firstCalendar(d: DesignDocument): Option[CalendarSpec] =
    d.allElements.collectFirst { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) => s }

  private def pageFacts(ctrl: EditorController, label: String, f: DesignFormat, pages: Int, lang: Language): UI =
    UI.fragment(
      div(cls := "ve-inspector-head", h3(cls := "ve-panel-title", label)),
      div(
        cls := "ve-facts",
        fact(t(ctrl, "ve-fact-format"), s"${fmt(f.trimWidthMm)} × ${fmt(f.trimHeightMm)} mm"),
        fact(t(ctrl, "ve-fact-bleed"), s"${fmt(f.bleedMm)} mm"),
        fact(t(ctrl, "ve-fact-safe"), s"${fmt(f.safeMarginMm)} mm"),
        f.cut match
          case Some(spec) =>
            button(
              cls := "ve-fact ve-fact-btn",
              onClick.run(ctrl.panel.set(Some(LeftPanel.Cut))),
              span(cls := "ve-fact-label", t(ctrl, "ve-fact-cut")),
              span(cls := "ve-fact-value", cutSummary(spec, lang))
            )
          case None => fact(t(ctrl, "ve-fact-pages"), pages.toString)
      ),
      f.cut match
        case Some(spec) =>
          div(
            cls := "ve-legend",
            span(cls := (if spec.kind == CutKind.KissCut then "ve-legend-swatch ve-legend-kiss"
                         else "ve-legend-swatch ve-legend-bleed")),
            span(t(ctrl, if spec.kind == CutKind.KissCut then "ve-legend-kiss" else "ve-legend-cut")),
            if spec.kind == CutKind.KissCut then
              UI.fragment(span(cls := "ve-legend-swatch ve-legend-backing"), span(t(ctrl, "ve-legend-backing")))
            else UI.empty
          )
        case None =>
          div(
            cls := "ve-legend",
            span(cls := "ve-legend-swatch ve-legend-bleed"),
            span(t(ctrl, "ve-legend-bleed")),
            span(cls := "ve-legend-swatch ve-legend-safe"),
            span(t(ctrl, "ve-legend-safe"))
          )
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

  private def fact(label: Signal[String], value: String): UI =
    div(cls := "ve-fact", span(cls := "ve-fact-label", label), span(cls := "ve-fact-value", value))

  def checksPanel(ctrl: EditorController, d: DesignDocument, lang: Language): UI =
    val issues = DesignPreflight.check(d)
    panelSection(
      t(ctrl, "ve-checks-title"),
      if issues.isEmpty then
        div(cls := "ve-check ve-check-ok", Icons(Icon.CheckCircle, 16), span(t(ctrl, "ve-checks-ok")))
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
            val showIssue: UIO[Unit] =
              if issue.elementId.isDefined then
                ctrl.selectPage(issue.pageId).flatMap(_ => ctrl.select(issue.elementId.toList))
              else ctrl.selectPage(issue.pageId).flatMap(_ => ctrl.panel.set(Some(LeftPanel.Cut)))
            button(
              cls := tone,
              // The list also shows in the review dialog, which would cover what the issue is about.
              onClick.run(showIssue *> ctrl.reviewOpen.set(false)),
              Icons(if issue.severity == IssueSeverity.Error then Icon.XCircle else Icon.AlertTriangle, 15),
              span(
                cls := "ve-check-text",
                span(issueText(ctrl, issue.kind)),
                span(cls := "ve-check-page", s" · $label")
              )
            )
          }
        )
    )

  def issueText(ctrl: EditorController, kind: IssueKind): Signal[String] = kind match
    case IssueKind.VeryLowResolution(dpi)    => ctrl.i18n.t("ve-issue-very-low-res", Map("dpi" -> dpi.toString))
    case IssueKind.LowResolution(dpi)        => ctrl.i18n.t("ve-issue-low-res", Map("dpi" -> dpi.toString))
    case IssueKind.EmptyPhotoSlot            => ctrl.i18n.t("ve-issue-empty-slot")
    case IssueKind.OutsideSafeArea           => ctrl.i18n.t("ve-issue-safe-area")
    case IssueKind.ExtendToBleed             => ctrl.i18n.t("ve-issue-bleed")
    case IssueKind.InBindingZone             => ctrl.i18n.t("ve-issue-binding")
    case IssueKind.TextTooSmall(pt)          => ctrl.i18n.t("ve-issue-text-small", Map("size" -> fmt(pt)))
    case IssueKind.EmptyText                 => ctrl.i18n.t("ve-issue-empty-text")
    case IssueKind.MissingImage              => ctrl.i18n.t("ve-issue-missing-image")
    case IssueKind.NotUploaded               => ctrl.i18n.t("ve-issue-not-uploaded")
    case IssueKind.EmptyCutPath              => ctrl.i18n.t("ve-issue-empty-cut")
    case IssueKind.DisconnectedCutIslands(n) =>
      ctrl.i18n.t("ve-issue-cut-islands", Map("count" -> n.toString))
    case IssueKind.SharpCutCorners(deg) =>
      ctrl.i18n.t("ve-issue-cut-sharp", Map("angle" -> deg.toString))
