package mpbuilder.editor.views

import kyo.*
import kyo.UI.*
import mpbuilder.design.*
import mpbuilder.editor.*
import mpbuilder.editor.views.EditorWidgets.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{Button, Icons, Prop, SelectField, TextArea}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** Right-hand property inspector: the selected element(s), or the page & design when nothing is selected.
  *
  * Every accepted keystroke changes the document, so only small parts render on the document: a region with a field
  * inside depends on WHICH element is selected, never on its properties.
  */
object InspectorView:

  /** The selected elements, equal to other ones as long as the inspector consists of the same controls. */
  final private class Subject(val elements: List[DesignElement], val lang: Language):
    private val layout = (elements.map(e => (e.id, e.content.ordinal, e.locked)), lang)

    override def equals(other: Any): Boolean = other match
      case s: Subject => s.layout == layout
      case _          => false
    override def hashCode: Int = layout.hashCode
  private object Subject:
    given CanEqual[Subject, Subject] = CanEqual.derived

  def render(ctrl: EditorController): UI =
    ctrl.selectedElements.combineLatest(ctrl.language).mapDistinct(Subject(_, _)).prompt.render { subject =>
      val hasSelection = subject.elements.nonEmpty
      UI.section.cssClass(if hasSelection then "ve-inspector ve-inspector-has-selection" else "ve-inspector")(
        subject.elements match
          case Nil       => pageInspector(ctrl, subject.lang)
          case el :: Nil => elementInspector(ctrl, el, subject.lang)
          case many      => multiInspector(ctrl, many.size)
      )
    }

  /** Properties of the selected element's content `C`, or of the element itself. */
  final private class Selected[C](
      ctrl: EditorController,
      val id: ElementId,
      initial: C,
      read: DesignElement => Option[C]
  ):

    /** Nothing to read while the selection moves on to an element of another kind; this view is replaced then. */
    def apply[A](property: C => A)(using CanEqual[A, A]): Signal[A] =
      ctrl.selectedElements.mapDistinct(sel => property(sel.headOption.flatMap(read).getOrElse(initial)))

    def region[A](property: C => A)(build: A => UI)(using CanEqual[A, A]): UI = apply(property).prompt.render(build)

  private def t(ctrl: EditorController, key: String): Signal[String] = ctrl.i18n.t(key)

  // ── Common ───────────────────────────────────────────────────────────────

  private def header(ctrl: EditorController, titleKey: String, locked: Option[Boolean]): UI =
    div.cssClass("ve-inspector-head")(
      h3(t(ctrl, titleKey)).cssClass("ve-panel-title"),
      div.cssClass("ve-row ve-row-tight")(
        locked match
          case Some(on) =>
            iconToggle(
              if on then Icon.Lock else Icon.Shield,
              if on then "Unlock" else "Lock",
              on,
              ctrl.updateSelected(x => x.copy(locked = !x.locked))
            )
          case None => UI.empty,
        toolButton(Icon.Copy, "Duplicate", ctrl.duplicateSelected),
        toolButton(Icon.Trash, "Delete", ctrl.deleteSelected),
        toolButton(Icon.Close, "Deselect", ctrl.clearSelection)
      )
    )

  private def arrange(ctrl: EditorController): UI =
    panelSection(
      t(ctrl, "ve-insp-arrange"),
      div.cssClass("ve-row ve-row-wrap")(
        toolButton(Icon.ChevronLeft, "Align left", ctrl.alignSelected(AlignMode.Left)),
        toolButton(Icon.Minus, "Align centre", ctrl.alignSelected(AlignMode.CenterH)),
        toolButton(Icon.ChevronRight, "Align right", ctrl.alignSelected(AlignMode.Right)),
        toolButton(Icon.ChevronDown, "Align top", ctrl.alignSelected(AlignMode.Top)),
        toolButton(Icon.Grid, "Align middle", ctrl.alignSelected(AlignMode.Middle)),
        toolButton(Icon.ChevronDown, "Align bottom", ctrl.alignSelected(AlignMode.Bottom))
      ),
      div.cssClass("ve-row ve-row-wrap")(
        List(
          LayerMove.ToFront  -> "ve-insp-to-front",
          LayerMove.Forward  -> "ve-insp-forward",
          LayerMove.Backward -> "ve-insp-backward",
          LayerMove.ToBack   -> "ve-insp-to-back"
        ).map((move, key) => Button(t(ctrl, key)).small.onClick(ctrl.reorderSelected(move)).ui)*
      )
    )

  private def geometry(ctrl: EditorController, el: Selected[DesignElement], locked: Boolean): UI =
    given AppI18n[?] = ctrl.i18n
    def mm(id: String, labelKey: String, read: Placement => Double, min: Double = -10000)(
        set: (Placement, Double) => Placement
    ): UI =
      numberField(ctrl.numbers, el.id, id, t(ctrl, labelKey), el(e => read(e.frame)), min, 10000)(v =>
        ctrl.setSelectedPlacement(set(_, v))
      )
        .suffix("mm")
        .readOnly(locked)
        .ui
    panelSection(
      t(ctrl, "ve-insp-position"),
      div.cssClass("ve-grid2")(
        mm("ve-x", "ve-insp-x", _.x)((p, v) => p.copy(x = v)),
        mm("ve-y", "ve-insp-y", _.y)((p, v) => p.copy(y = v)),
        mm("ve-width", "ve-insp-w", _.width, min = 0.5)((p, v) => p.copy(width = v)),
        mm("ve-height", "ve-insp-h", _.height, min = 0.2)((p, v) => p.copy(height = v)),
        numberField(
          ctrl.numbers,
          el.id,
          "ve-rotation",
          t(ctrl, "ve-insp-rotation"),
          el(_.frame.rotation),
          -360,
          360,
          step = 1
        )(v => ctrl.setSelectedPlacement(_.copy(rotation = DesignGeometry.normalizeAngle(v))))
          .suffix("°")
          .readOnly(locked)
          .ui,
        slider(t(ctrl, "ve-insp-opacity"), el(_.opacity * 100).prompt, 0, 100, 1)(v =>
          ctrl.updateSelected(_.copy(opacity = v / 100.0), Some("opacity"))
        )
      )
    )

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
    div.cssClass("ve-stack")(
      header(ctrl, titleKey, Some(el.locked)),
      if el.locked then p(t(ctrl, "ve-insp-locked-hint")).cssClass("ve-hint") else UI.empty,
      specific,
      geometry(ctrl, Selected(ctrl, el.id, el, Some(_)), el.locked),
      arrange(ctrl)
    )

  private def multiInspector(ctrl: EditorController, count: Int): UI =
    div.cssClass("ve-stack")(
      header(ctrl, "ve-insp-multi", None),
      p(ctrl.i18n.t("ve-insp-multi-count", Dict("count" -> count.toString))).cssClass("ve-hint"),
      arrange(ctrl)
    )

  private def textInspector(ctrl: EditorController, text: Selected[ElementContent.Text], locked: Boolean): UI =
    given AppI18n[?]                                                                     = ctrl.i18n
    def update(f: ElementContent.Text => ElementContent.Text, key: String): Unit < Async =
      ctrl.updateSelectedContent(
        {
          case tx: ElementContent.Text => f(tx)
          case other                   => other
        },
        Some(key)
      )
    def setStyle(f: TextStyle => TextStyle, key: String): Unit < Async =
      update(tx => tx.copy(style = f(tx.style)), key)
    div.cssClass("ve-stack")(
      TextArea(
        FieldPort.of(EditorBridge.TextInputId, text(_.text), v => update(_.copy(text = v), "text")),
        t(ctrl, "ve-insp-text")
      ).hideLabel.small.readOnly(locked).ui,
      SelectField(
        FieldPort.of(
          "ve-font",
          text(_.style.fontKey),
          k => setStyle(s => s.copy(fontKey = k, weight = FontCatalog.get(k).nearestWeight(s.weight)), "font")
        ),
        t(ctrl, "ve-insp-font")
      )(FontCatalog.all.map(_.key))(FontCatalog.get(_).family).small.readOnly(locked).ui,
      div.cssClass("ve-grid2")(
        numberField(
          ctrl.numbers,
          text.id,
          "ve-font-size",
          t(ctrl, "ve-insp-size"),
          text(_.style.sizePt),
          3,
          400,
          step = 1
        )(v => setStyle(_.copy(sizePt = v), "size")).suffix("pt").readOnly(locked).ui,
        numberField(
          ctrl.numbers,
          text.id,
          "ve-line-height",
          t(ctrl, "ve-insp-line-height"),
          text(_.style.lineHeight),
          0.6,
          4,
          step = 0.05,
          decimals = 2
        )(v => setStyle(_.copy(lineHeight = v), "lh")).readOnly(locked).ui
      ),
      text.region(_.style) { st =>
        def align(glyph: String, label: String, to: TextHAlign): UI =
          textToggle(glyph, label, st.align == to, setStyle(_.copy(align = to), "align"))
        div.cssClass("ve-row ve-row-wrap")(
          textToggle(
            "B",
            "Bold",
            st.bold,
            setStyle(
              s => s.copy(weight = if s.bold then 400 else FontCatalog.get(s.fontKey).nearestWeight(700)),
              "bold"
            ),
            "ve-tool-bold"
          ),
          textToggle("I", "Italic", st.italic, setStyle(s => s.copy(italic = !s.italic), "italic"), "ve-tool-italic"),
          textToggle(
            "U",
            "Underline",
            st.underline,
            setStyle(s => s.copy(underline = !s.underline), "underline"),
            "ve-tool-underline"
          ),
          textToggle("Aa", "Uppercase", st.uppercase, setStyle(s => s.copy(uppercase = !s.uppercase), "upper")),
          span.cssClass("ve-divider"),
          align("⇤", "Left", TextHAlign.Left),
          align("↔", "Centre", TextHAlign.Center),
          align("⇥", "Right", TextHAlign.Right),
          align("☰", "Justify", TextHAlign.Justify)
        )
      },
      SelectField(
        FieldPort.of("ve-valign", text(_.style.verticalAlign), v => setStyle(_.copy(verticalAlign = v), "valign")),
        t(ctrl, "ve-insp-valign")
      )(List(TextVAlign.Top, TextVAlign.Middle, TextVAlign.Bottom)) {
        case TextVAlign.Top    => "↑"
        case TextVAlign.Middle => "↕"
        case TextVAlign.Bottom => "↓"
      }.small.readOnly(locked).ui,
      slider(t(ctrl, "ve-insp-letter-spacing"), text(_.style.letterSpacingEm * 100).prompt, -10, 50, 1)(v =>
        setStyle(_.copy(letterSpacingEm = v / 100.0), "ls")
      ),
      panelSection(
        t(ctrl, "ve-insp-color"),
        text.region(_.style.color)(color => colorPicker(Some(color), c => setStyle(_.copy(color = c), "color")))
      )
    )

  private def imageInspector(ctrl: EditorController, image: Selected[ElementContent.Image], locked: Boolean): UI =
    given AppI18n[?]                                                                         = ctrl.i18n
    def setImage(f: ElementContent.Image => ElementContent.Image, key: String): Unit < Async =
      ctrl.updateSelectedContent(
        {
          case img: ElementContent.Image => f(img)
          case other                     => other
        },
        Some(key)
      )
    def setCrop(f: ImageCrop => ImageCrop, key: String): Unit < Async = setImage(i => i.copy(crop = f(i.crop)), key)
    def cropSlider(labelKey: String, read: ImageCrop => Double, min: Double, max: Double, step: Double, key: String)(
        set: (ImageCrop, Double) => ImageCrop
    ): UI =
      slider(t(ctrl, labelKey), image(i => read(i.crop) * 100).prompt, min, max, step)(v =>
        setCrop(set(_, v / 100.0), key)
      )

    /** The photo in the frame with its effective resolution. */
    val photo: Signal[Option[(String, Int)]] =
      ctrl.selectedElements.combineLatest(ctrl.doc).mapDistinct { (selected, d) =>
        selected.headOption.flatMap { el =>
          el.content match
            case c: ElementContent.Image =>
              c.asset
                .flatMap(d.asset)
                .map(a => a.fileName -> DesignGeometry.effectiveDpi(el.frame, c.crop, a.pixelWidth, a.pixelHeight))
            case _ => None
        }
      }

    div.cssClass("ve-stack")(
      photo.prompt.render {
        case None =>
          div.cssClass("ve-callout")(
            p(t(ctrl, "ve-insp-image-empty")),
            Button(t(ctrl, "ve-photos-upload")).primary.small.icon(Icon.Upload).data(EditorBridge.UploadAttr, "true").ui
          )
        case Some((fileName, dpi)) =>
          div.cssClass("ve-row ve-row-between")(
            span(fileName).cssClass("ve-file-name"),
            span(s"$dpi DPI").cssClass(
              if dpi < DesignPreflight.MinDpi then "ve-pill ve-pill-bad"
              else if dpi < DesignPreflight.RecommendedDpi then "ve-pill ve-pill-warn"
              else "ve-pill ve-pill-good"
            )
          )
      },
      photo.mapDistinct(_.isDefined).prompt.render {
        case false => UI.empty: UI
        case true  =>
          div.cssClass("ve-stack")(
            image.region(_.crop.fit) { fit =>
              div.cssClass("ve-row")(
                textToggle("Fill", "Fill", fit == ImageFit.Cover, setCrop(_.copy(fit = ImageFit.Cover), "fit")),
                textToggle("Fit", "Fit", fit == ImageFit.Contain, setCrop(_.copy(fit = ImageFit.Contain), "fit")),
                Button(t(ctrl, "ve-insp-image-remove")).ghost.small
                  .onClick(setImage(_.copy(asset = None), "clear"))
                  .ui
              )
            },
            cropSlider("ve-insp-zoom", _.zoom, 100, 400, 5, "zoom")((c, v) => c.copy(zoom = v)),
            cropSlider("ve-insp-focus-x", _.focusX, 0, 100, 1, "fx")((c, v) => c.copy(focusX = v)),
            cropSlider("ve-insp-focus-y", _.focusY, 0, 100, 1, "fy")((c, v) => c.copy(focusY = v)),
            SelectField(
              FieldPort.of("ve-filter", image(_.filter), v => setImage(_.copy(filter = v), "filter")),
              t(ctrl, "ve-insp-filter")
            )(List(ImageFilter.Original, ImageFilter.Grayscale, ImageFilter.Sepia)) {
              case ImageFilter.Original  => "Original"
              case ImageFilter.Grayscale => "B&W"
              case ImageFilter.Sepia     => "Sepia"
            }.small.readOnly(locked).ui
          )
      },
      slider(t(ctrl, "ve-insp-radius"), image(_.cornerRadiusMm).prompt, 0, 30, 0.5)(v =>
        setImage(_.copy(cornerRadiusMm = v), "radius")
      ),
      image.region(_.stroke) { stroke =>
        panelSection(
          t(ctrl, "ve-insp-border"),
          div.cssClass("ve-row")(
            textToggle("—", "No border", stroke.isEmpty, setImage(_.copy(stroke = None), "border")),
            textToggle(
              "▢",
              "Border",
              stroke.isDefined,
              setImage(i => i.copy(stroke = Some(i.stroke.getOrElse(Stroke(DesignColor.White, 1.5)))), "border")
            )
          ),
          stroke match
            case Some(s) =>
              div.cssClass("ve-stack")(
                slider(t(ctrl, "ve-insp-border-width"), Signal.initConst(s.widthMm), 0.2, 8, 0.1)(v =>
                  setImage(i => i.copy(stroke = i.stroke.map(_.copy(widthMm = v))), "bw")
                ),
                colorPicker(
                  Some(s.color),
                  col => setImage(i => i.copy(stroke = i.stroke.map(_.copy(color = col))), "bc")
                )
              )
            case None => UI.empty
        )
      }
    )

  private def shapeInspector(ctrl: EditorController, shape: Selected[ElementContent.Shape]): UI =
    def setShape(f: ElementContent.Shape => ElementContent.Shape, key: String): Unit < Async =
      ctrl.updateSelectedContent(
        {
          case s: ElementContent.Shape => f(s)
          case other                   => other
        },
        Some(key)
      )
    div.cssClass("ve-stack")(
      shape.region(_.fill) { fill =>
        val color = fill match
          case Fill.Solid(col)          => Some(col)
          case Fill.Gradient(col, _, _) => Some(col)
          case Fill.NoFill              => None
        panelSection(
          t(ctrl, "ve-insp-fill"),
          div.cssClass("ve-row")(
            textToggle("∅", "No fill", fill == Fill.NoFill, setShape(_.copy(fill = Fill.NoFill), "fill"))
          ),
          colorPicker(color, col => setShape(_.copy(fill = Fill.Solid(col)), "fill"))
        )
      },
      shape.region(_.stroke) { stroke =>
        panelSection(
          t(ctrl, "ve-insp-border"),
          div.cssClass("ve-row")(
            textToggle("—", "No border", stroke.isEmpty, setShape(_.copy(stroke = None), "stroke")),
            textToggle(
              "▢",
              "Border",
              stroke.isDefined,
              setShape(s => s.copy(stroke = Some(s.stroke.getOrElse(Stroke(DesignColor.Ink, 0.5)))), "stroke")
            ),
            textToggle(
              "┄",
              "Dashed",
              stroke.exists(_.dash == StrokeDash.Dashed),
              setShape(
                s =>
                  s.copy(stroke =
                    Some(s.stroke.getOrElse(Stroke(DesignColor.Ink, 0.5)).copy(dash = StrokeDash.Dashed))
                  ),
                "stroke"
              )
            )
          ),
          stroke match
            case Some(s) =>
              div.cssClass("ve-stack")(
                slider(t(ctrl, "ve-insp-border-width"), Signal.initConst(s.widthMm), 0.1, 6, 0.1)(v =>
                  setShape(x => x.copy(stroke = x.stroke.map(_.copy(widthMm = v))), "sw")
                ),
                colorPicker(
                  Some(s.color),
                  col => setShape(x => x.copy(stroke = x.stroke.map(_.copy(color = col))), "sc")
                )
              )
            case None => UI.empty
        )
      },
      shape.region(_.kind) {
        case ShapeKind.Rectangle =>
          slider(t(ctrl, "ve-insp-radius"), shape(_.cornerRadiusMm).prompt, 0, 40, 0.5)(v =>
            setShape(_.copy(cornerRadiusMm = v), "radius")
          )
        case _ => UI.empty
      }
    )

  private def clipartInspector(ctrl: EditorController, clipart: Selected[ElementContent.Clipart]): UI =
    panelSection(
      t(ctrl, "ve-insp-color"),
      clipart.region(_.color) { color =>
        colorPicker(
          Some(color),
          col =>
            ctrl.updateSelectedContent(
              {
                case cl: ElementContent.Clipart => cl.copy(color = col)
                case other                      => other
              },
              Some("clip-color")
            )
        )
      }
    )

  /** Calendar settings; `document = true` applies to every calendar in the design (page inspector). */
  private def calendarInspector(
      ctrl: EditorController,
      spec: Signal[CalendarSpec],
      lang: Language,
      document: Boolean,
      locked: Boolean
  ): UI =
    given AppI18n[?]                                          = ctrl.i18n
    def update(f: CalendarSpec => CalendarSpec): Unit < Async =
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
    def setMonth(f: CalendarSpec => CalendarSpec): Unit < Async =
      if document then spec.current.map(s => ctrl.setCalendarStart(f(s).year, f(s).month)) else update(f)
    def choice[A](id: String, labelKey: String, read: CalendarSpec => A, options: Prop[Seq[A]])(text: A => String)(
        set: A => Unit < Async
    )(using CanEqual[A, A]): UI =
      SelectField(FieldPort.of(id, spec.mapDistinct(read), set), t(ctrl, labelKey))(options)(text(_)).small
        .readOnly(locked)
        .ui
    def color(labelKey: String, read: CalendarSpec => DesignColor)(
        set: (CalendarSpec, DesignColor) => CalendarSpec
    ): UI =
      panelSection(
        t(ctrl, labelKey),
        spec.mapDistinct(read).prompt.render(now => colorPicker(Some(now), c => update(set(_, c))))
      )

    div.cssClass("ve-stack")(
      div.cssClass("ve-grid2")(
        choice[Int](
          "ve-cal-month",
          if document then "ve-cal-start-month" else "ve-cal-month",
          _.month,
          1 to 12
        )(CalendarMath.monthName(_, lang))(m => setMonth(_.copy(month = m))),
        choice[Int](
          "ve-cal-year",
          "ve-cal-year",
          _.year,
          spec.mapDistinct(_.year).map(y => (y - 2 to y + 3): Seq[Int])
        )(_.toString)(y => setMonth(_.copy(year = y)))
      ),
      div.cssClass("ve-grid2")(
        choice("ve-cal-language", "ve-cal-language", _.language, List(Language.Cs, Language.En))(l =>
          if l == Language.Cs then "Čeština" else "English"
        )(l => update(_.copy(language = l))),
        choice("ve-cal-week-start", "ve-cal-week-start", _.weekStart, List(WeekStart.Monday, WeekStart.Sunday)) {
          case WeekStart.Monday => if lang == Language.Cs then "Pondělí" else "Monday"
          case WeekStart.Sunday => if lang == Language.Cs then "Neděle" else "Sunday"
        }(w => update(_.copy(weekStart = w)))
      ),
      spec.prompt.render { s =>
        div.cssClass("ve-row ve-row-wrap")(
          textToggle(
            "CZ",
            "Czech holidays",
            s.holidays == HolidaySet.Czech,
            update(s =>
              s.copy(holidays = if s.holidays == HolidaySet.Czech then HolidaySet.NoHolidays else HolidaySet.Czech)
            )
          ),
          textToggle("#", "Week numbers", s.showWeekNumbers, update(s => s.copy(showWeekNumbers = !s.showWeekNumbers))),
          textToggle("▦", "Grid", s.showGrid, update(s => s.copy(showGrid = !s.showGrid))),
          textToggle("Aa", "Header", s.showHeader, update(s => s.copy(showHeader = !s.showHeader)))
        )
      },
      choice("ve-cal-font", "ve-insp-font", _.fontKey, FontCatalog.all.map(_.key))(FontCatalog.get(_).family)(k =>
        update(_.copy(fontKey = k))
      ),
      color("ve-cal-accent", _.headerColor)((s, c) => s.copy(headerColor = c)),
      color("ve-cal-weekend", _.weekendColor)((s, c) => s.copy(weekendColor = c))
    )

  // ── Page & design inspector ──────────────────────────────────────────────

  private def pageInspector(ctrl: EditorController, lang: Language): UI =
    val current = ctrl.doc.combineLatest(ctrl.pageId)
    div.cssClass("ve-stack")(
      current
        .mapDistinct { (d, pid) =>
          (DesignSvg.pageLabel(d, d.page(pid).getOrElse(d.pages.head), lang), d.format, d.pages.size)
        }
        .prompt
        .render((label, format, pages) => pageFacts(ctrl, label, format, pages, lang)),
      // The settings stay while the calendar changes, and go with the last one.
      ctrl.doc.mapDistinct(firstCalendar(_).isDefined).render {
        case false => UI.empty: UI
        case true  =>
          val spec = ctrl.doc.map(firstCalendar(_).getOrElse(CalendarSpec(2027, 1)))
          panelSection(t(ctrl, "ve-cal-settings"), calendarInspector(ctrl, spec, lang, document = true, locked = false))
      },
      ctrl.doc.render(checksPanel(ctrl, _, lang))
    )

  private def firstCalendar(d: DesignDocument): Option[CalendarSpec] =
    d.allElements.collectFirst { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) => s }

  private def pageFacts(ctrl: EditorController, label: String, f: DesignFormat, pages: Int, lang: Language): UI =
    UI.fragment(
      div.cssClass("ve-inspector-head")(h3(label).cssClass("ve-panel-title")),
      div.cssClass("ve-facts")(
        fact(t(ctrl, "ve-fact-format"), s"${fmt(f.trimWidthMm)} × ${fmt(f.trimHeightMm)} mm"),
        fact(t(ctrl, "ve-fact-bleed"), s"${fmt(f.bleedMm)} mm"),
        fact(t(ctrl, "ve-fact-safe"), s"${fmt(f.safeMarginMm)} mm"),
        f.cut match
          case Some(spec) =>
            button
              .cssClass("ve-fact ve-fact-btn")
              .onClick(ctrl.panel.set(Some(LeftPanel.Cut)))(
                span(t(ctrl, "ve-fact-cut")).cssClass("ve-fact-label"),
                span(cutSummary(spec, lang)).cssClass("ve-fact-value")
              )
          case None => fact(t(ctrl, "ve-fact-pages"), pages.toString)
      ),
      f.cut match
        case Some(spec) =>
          div.cssClass("ve-legend")(
            span.cssClass(
              if spec.kind == CutKind.KissCut then "ve-legend-swatch ve-legend-kiss"
              else "ve-legend-swatch ve-legend-bleed"
            ),
            span(t(ctrl, if spec.kind == CutKind.KissCut then "ve-legend-kiss" else "ve-legend-cut")),
            if spec.kind == CutKind.KissCut then
              UI.fragment(span.cssClass("ve-legend-swatch ve-legend-backing"), span(t(ctrl, "ve-legend-backing")))
            else UI.empty
          )
        case None =>
          div.cssClass("ve-legend")(
            span.cssClass("ve-legend-swatch ve-legend-bleed"),
            span(t(ctrl, "ve-legend-bleed")),
            span.cssClass("ve-legend-swatch ve-legend-safe"),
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
    div.cssClass("ve-fact")(span(label).cssClass("ve-fact-label"), span(value).cssClass("ve-fact-value"))

  def checksPanel(ctrl: EditorController, d: DesignDocument, lang: Language): UI =
    val issues = DesignPreflight.check(d)
    panelSection(
      t(ctrl, "ve-checks-title"),
      if issues.isEmpty then
        div.cssClass("ve-check ve-check-ok")(Icons(Icon.CheckCircle, 16), span(t(ctrl, "ve-checks-ok")))
      else
        div.cssClass("ve-stack ve-stack-tight")(
          issues.take(30).map { issue =>
            val page  = d.page(issue.pageId)
            val label = page.map(p => DesignSvg.pageLabel(d, p, lang)).getOrElse("")
            val tone  = issue.severity match
              case IssueSeverity.Error   => "ve-check ve-check-error"
              case IssueSeverity.Warning => "ve-check ve-check-warn"
              case IssueSeverity.Info    => "ve-check ve-check-info"
            val onFix: Unit < Async =
              if issue.elementId.isDefined then
                ctrl.selectPage(issue.pageId).andThen(ctrl.select(issue.elementId.toList))
              else ctrl.selectPage(issue.pageId).andThen(ctrl.panel.set(Some(LeftPanel.Cut)))
            button
              .cssClass(tone)
              .onClick(onFix)(
                Icons(if issue.severity == IssueSeverity.Error then Icon.XCircle else Icon.AlertTriangle, 15),
                span.cssClass("ve-check-text")(
                  span(issueText(ctrl, issue.kind)),
                  span(s" · $label").cssClass("ve-check-page")
                )
              )
          }*
        )
    )

  def issueText(ctrl: EditorController, kind: IssueKind): Signal[String] = kind match
    case IssueKind.VeryLowResolution(dpi)    => ctrl.i18n.t("ve-issue-very-low-res", Dict("dpi" -> dpi.toString))
    case IssueKind.LowResolution(dpi)        => ctrl.i18n.t("ve-issue-low-res", Dict("dpi" -> dpi.toString))
    case IssueKind.EmptyPhotoSlot            => ctrl.i18n.t("ve-issue-empty-slot")
    case IssueKind.OutsideSafeArea           => ctrl.i18n.t("ve-issue-safe-area")
    case IssueKind.ExtendToBleed             => ctrl.i18n.t("ve-issue-bleed")
    case IssueKind.InBindingZone             => ctrl.i18n.t("ve-issue-binding")
    case IssueKind.TextTooSmall(pt)          => ctrl.i18n.t("ve-issue-text-small", Dict("size" -> fmt(pt)))
    case IssueKind.EmptyText                 => ctrl.i18n.t("ve-issue-empty-text")
    case IssueKind.MissingImage              => ctrl.i18n.t("ve-issue-missing-image")
    case IssueKind.NotUploaded               => ctrl.i18n.t("ve-issue-not-uploaded")
    case IssueKind.EmptyCutPath              => ctrl.i18n.t("ve-issue-empty-cut")
    case IssueKind.DisconnectedCutIslands(n) =>
      ctrl.i18n.t("ve-issue-cut-islands", Dict("count" -> n.toString))
    case IssueKind.SharpCutCorners(deg) =>
      ctrl.i18n.t("ve-issue-cut-sharp", Dict("angle" -> deg.toString))
