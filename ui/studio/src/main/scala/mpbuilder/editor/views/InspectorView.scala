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

/** Right-hand property inspector: the selected element(s), or the page & design when nothing is selected. */
object InspectorView:

  def render(ctrl: EditorController): Node =
    div(
      display.contents,
      child <-- ctrl.selectedElements
        .combineLatest(ctrl.language)
        .map({ case (selected, lang) =>
          sectionTag(
            cls := (if selected.isEmpty then "ve-inspector" else "ve-inspector ve-inspector-has-selection"),
            selected match
              case Nil       => pageInspector(ctrl, lang)
              case el :: Nil => elementInspector(ctrl, el, lang)
              case many      => multiInspector(ctrl, many)
          )
        })
    )

  private def t(ctrl: EditorController, key: String): Signal[String] = ctrl.i18n.t(key)

  // ── Common ───────────────────────────────────────────────────────────────

  private def header(ctrl: EditorController, titleKey: String, el: Option[DesignElement]): Node =
    div(
      cls := "ve-inspector-head",
      h3(cls := "ve-panel-title", child.text <-- t(ctrl, titleKey)),
      div(
        cls := "ve-row ve-row-tight",
        el match
          case Some(e) =>
            iconToggle(
              if e.locked then Icon.Lock else Icon.Shield,
              if e.locked then "Unlock" else "Lock",
              e.locked,
              ctrl.updateSelected(x => x.copy(locked = !x.locked))
            )
          case None => emptyNode,
        toolButton(Icon.Copy, "Duplicate", ctrl.duplicateSelected),
        toolButton(Icon.Trash, "Delete", ctrl.deleteSelected),
        toolButton(Icon.Close, "Deselect", ctrl.clearSelection)
      )
    )

  private def arrange(ctrl: EditorController): Node =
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
        button(
          cls := "mp-btn mp-btn-secondary mp-btn-sm",
          onClick.run(ctrl.reorderSelected(LayerMove.ToFront)),
          child.text <-- t(ctrl, "ve-insp-to-front")
        ),
        button(
          cls := "mp-btn mp-btn-secondary mp-btn-sm",
          onClick.run(ctrl.reorderSelected(LayerMove.Forward)),
          child.text <-- t(ctrl, "ve-insp-forward")
        ),
        button(
          cls := "mp-btn mp-btn-secondary mp-btn-sm",
          onClick.run(ctrl.reorderSelected(LayerMove.Backward)),
          child.text <-- t(ctrl, "ve-insp-backward")
        ),
        button(
          cls := "mp-btn mp-btn-secondary mp-btn-sm",
          onClick.run(ctrl.reorderSelected(LayerMove.ToBack)),
          child.text <-- t(ctrl, "ve-insp-to-back")
        )
      )
    )

  private def geometry(ctrl: EditorController, el: DesignElement): Node =
    val fr = el.frame
    panelSection(
      t(ctrl, "ve-insp-position"),
      div(
        cls := "ve-grid2",
        field(t(ctrl, "ve-insp-x"), number(fr.x, v => ctrl.setSelectedPlacement(_.copy(x = v)))),
        field(t(ctrl, "ve-insp-y"), number(fr.y, v => ctrl.setSelectedPlacement(_.copy(y = v)))),
        field(t(ctrl, "ve-insp-w"), number(fr.width, v => ctrl.setSelectedPlacement(_.copy(width = v)), min = 0.5)),
        field(t(ctrl, "ve-insp-h"), number(fr.height, v => ctrl.setSelectedPlacement(_.copy(height = v)), min = 0.2)),
        field(
          t(ctrl, "ve-insp-rotation"),
          number(
            fr.rotation,
            v => ctrl.setSelectedPlacement(_.copy(rotation = DesignGeometry.normalizeAngle(v))),
            step = 1,
            min = -360,
            max = 360
          )
        ),
        field(
          t(ctrl, "ve-insp-opacity"),
          slider(el.opacity * 100, 0, 100, 1, v => ctrl.updateSelected(_.copy(opacity = v / 100.0), Some("opacity")))
        )
      )
    )

  // ── Element inspectors ───────────────────────────────────────────────────

  private def elementInspector(ctrl: EditorController, el: DesignElement, lang: Language): Node =
    val (titleKey, specific) = el.content match
      case c: ElementContent.Text     => ("ve-insp-text", textInspector(ctrl, el, c))
      case c: ElementContent.Image    => ("ve-insp-image", imageInspector(ctrl, el, c))
      case c: ElementContent.Shape    => ("ve-insp-shape", shapeInspector(ctrl, c))
      case c: ElementContent.Clipart  => ("ve-insp-clipart", clipartInspector(ctrl, c))
      case c: ElementContent.Calendar => ("ve-insp-calendar", calendarInspector(ctrl, c.spec, lang, document = false))
    div(
      cls := "ve-stack",
      header(ctrl, titleKey, Some(el)),
      if el.locked then p(cls := "ve-hint", child.text <-- t(ctrl, "ve-insp-locked-hint")) else emptyNode,
      specific,
      geometry(ctrl, el),
      arrange(ctrl)
    )

  private def multiInspector(ctrl: EditorController, many: List[DesignElement]): Node =
    div(
      cls := "ve-stack",
      header(ctrl, "ve-insp-multi", None),
      p(cls := "ve-hint", child.text <-- ctrl.i18n.t("ve-insp-multi-count", Map("count" -> many.size.toString))),
      arrange(ctrl)
    )

  private def textInspector(ctrl: EditorController, el: DesignElement, c: ElementContent.Text): Node =
    val st                                                          = c.style
    def setStyle(f: TextStyle => TextStyle, key: String): UIO[Unit] =
      ctrl.updateSelectedContent(
        {
          case tx: ElementContent.Text => tx.copy(style = f(tx.style))
          case other                   => other
        },
        Some(key)
      )
    val face = FontCatalog.get(st.fontKey)
    div(
      cls := "ve-stack",
      textArea(
        cls                                  := "mp-input ve-textarea",
        dataAttr(EditorBridge.TextInputAttr) := el.id.value,
        value                                := c.text,
        onInput.mapToValue.runWith(v =>
          ctrl.updateSelectedContent(
            {
              case tx: ElementContent.Text => tx.copy(text = v)
              case other                   => other
            },
            Some(s"text-${el.id.value}")
          )
        )
      ),
      field(
        t(ctrl, "ve-insp-font"),
        selectBox[String](
          FontCatalog.all.map(f => f.key -> f.family),
          st.fontKey,
          k => setStyle(s => s.copy(fontKey = k, weight = FontCatalog.get(k).nearestWeight(s.weight)), "font")
        )
      ),
      div(
        cls := "ve-grid2",
        field(
          t(ctrl, "ve-insp-size"),
          number(st.sizePt, v => setStyle(_.copy(sizePt = v), "size"), step = 1, min = 3, max = 400)
        ),
        field(
          t(ctrl, "ve-insp-line-height"),
          number(
            st.lineHeight,
            v => setStyle(_.copy(lineHeight = v), "lh"),
            step = 0.05,
            min = 0.6,
            max = 4,
            decimals = 2
          )
        )
      ),
      div(
        cls := "ve-row ve-row-wrap",
        textToggle(
          "B",
          "Bold",
          st.bold,
          setStyle(s => s.copy(weight = if s.bold then 400 else face.nearestWeight(700)), "bold"),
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
        span(cls := "ve-divider"),
        textToggle("⇤", "Left", st.align == TextHAlign.Left, setStyle(_.copy(align = TextHAlign.Left), "align")),
        textToggle("↔", "Centre", st.align == TextHAlign.Center, setStyle(_.copy(align = TextHAlign.Center), "align")),
        textToggle("⇥", "Right", st.align == TextHAlign.Right, setStyle(_.copy(align = TextHAlign.Right), "align")),
        textToggle(
          "☰",
          "Justify",
          st.align == TextHAlign.Justify,
          setStyle(_.copy(align = TextHAlign.Justify), "align")
        )
      ),
      field(
        t(ctrl, "ve-insp-valign"),
        selectBox[TextVAlign](
          List(TextVAlign.Top -> "↑", TextVAlign.Middle -> "↕", TextVAlign.Bottom -> "↓"),
          st.verticalAlign,
          v => setStyle(_.copy(verticalAlign = v), "valign")
        )
      ),
      field(
        t(ctrl, "ve-insp-letter-spacing"),
        slider(st.letterSpacingEm * 100, -10, 50, 1, v => setStyle(_.copy(letterSpacingEm = v / 100.0), "ls"))
      ),
      panelSection(t(ctrl, "ve-insp-color"), colorPicker(Some(st.color), col => setStyle(_.copy(color = col), "color")))
    )

  private def imageInspector(ctrl: EditorController, el: DesignElement, c: ElementContent.Image): Node =
    def setImage(f: ElementContent.Image => ElementContent.Image, key: String): UIO[Unit] =
      ctrl.updateSelectedContent(
        {
          case img: ElementContent.Image => f(img)
          case other                     => other
        },
        Some(key)
      )
    div(
      display.contents,
      child <-- ctrl.doc.map({ d =>
        val asset = c.asset.flatMap(d.asset)
        val dpi   = asset.map(a => DesignGeometry.effectiveDpi(el.frame, c.crop, a.pixelWidth, a.pixelHeight))
        div(
          cls := "ve-stack",
          asset match
            case None =>
              div(
                cls := "ve-callout",
                p(child.text <-- t(ctrl, "ve-insp-image-empty")),
                button(
                  cls                               := "mp-btn mp-btn-primary mp-btn-sm",
                  dataAttr(EditorBridge.UploadAttr) := "true",
                  Icons(Icon.Upload, 14),
                  span(child.text <-- t(ctrl, "ve-photos-upload"))
                )
              )
            case Some(a) =>
              div(
                cls := "ve-row ve-row-between",
                span(cls := "ve-file-name", a.fileName),
                dpi match
                  case Some(v) if v < DesignPreflight.MinDpi         => span(cls := "ve-pill ve-pill-bad", s"$v DPI")
                  case Some(v) if v < DesignPreflight.RecommendedDpi => span(cls := "ve-pill ve-pill-warn", s"$v DPI")
                  case Some(v)                                       => span(cls := "ve-pill ve-pill-good", s"$v DPI")
                  case None                                          => emptyNode
              ),
          if asset.isDefined then
            div(
              cls := "ve-stack",
              div(
                cls := "ve-row",
                textToggle(
                  ctrl_t(ctrl, "Fill"),
                  "Fill",
                  c.crop.fit == ImageFit.Cover,
                  setImage(i => i.copy(crop = i.crop.copy(fit = ImageFit.Cover)), "fit")
                ),
                textToggle(
                  ctrl_t(ctrl, "Fit"),
                  "Fit",
                  c.crop.fit == ImageFit.Contain,
                  setImage(i => i.copy(crop = i.crop.copy(fit = ImageFit.Contain)), "fit")
                ),
                button(
                  cls := "mp-btn mp-btn-ghost mp-btn-sm",
                  onClick.run(setImage(i => i.copy(asset = None), "clear")),
                  child.text <-- t(ctrl, "ve-insp-image-remove")
                )
              ),
              field(
                t(ctrl, "ve-insp-zoom"),
                slider(
                  c.crop.zoom * 100,
                  100,
                  400,
                  5,
                  v => setImage(i => i.copy(crop = i.crop.copy(zoom = v / 100.0)), "zoom")
                )
              ),
              field(
                t(ctrl, "ve-insp-focus-x"),
                slider(
                  c.crop.focusX * 100,
                  0,
                  100,
                  1,
                  v => setImage(i => i.copy(crop = i.crop.copy(focusX = v / 100.0)), "fx")
                )
              ),
              field(
                t(ctrl, "ve-insp-focus-y"),
                slider(
                  c.crop.focusY * 100,
                  0,
                  100,
                  1,
                  v => setImage(i => i.copy(crop = i.crop.copy(focusY = v / 100.0)), "fy")
                )
              ),
              field(
                t(ctrl, "ve-insp-filter"),
                selectBox[ImageFilter](
                  List(
                    ImageFilter.Original  -> "Original",
                    ImageFilter.Grayscale -> "B&W",
                    ImageFilter.Sepia     -> "Sepia"
                  ),
                  c.filter,
                  f => setImage(_.copy(filter = f), "filter")
                )
              )
            )
          else emptyNode,
          field(
            t(ctrl, "ve-insp-radius"),
            slider(c.cornerRadiusMm, 0, 30, 0.5, v => setImage(_.copy(cornerRadiusMm = v), "radius"))
          ),
          panelSection(
            t(ctrl, "ve-insp-border"),
            div(
              cls := "ve-row",
              textToggle("—", "No border", c.stroke.isEmpty, setImage(_.copy(stroke = None), "border")),
              textToggle(
                "▢",
                "Border",
                c.stroke.isDefined,
                setImage(i => i.copy(stroke = Some(i.stroke.getOrElse(Stroke(DesignColor.White, 1.5)))), "border")
              )
            ),
            c.stroke match
              case Some(s) =>
                div(
                  cls := "ve-stack",
                  field(
                    t(ctrl, "ve-insp-border-width"),
                    slider(
                      s.widthMm,
                      0.2,
                      8,
                      0.1,
                      v => setImage(i => i.copy(stroke = i.stroke.map(_.copy(widthMm = v))), "bw")
                    )
                  ),
                  colorPicker(
                    Some(s.color),
                    col => setImage(i => i.copy(stroke = i.stroke.map(_.copy(color = col))), "bc")
                  )
                )
              case None => emptyNode
          )
        )
      })
    )

  /** Static (non-reactive) label for compact toggle buttons. */
  private def ctrl_t(ctrl: EditorController, en: String): String = en

  private def shapeInspector(ctrl: EditorController, c: ElementContent.Shape): Node =
    def setShape(f: ElementContent.Shape => ElementContent.Shape, key: String): UIO[Unit] =
      ctrl.updateSelectedContent(
        {
          case s: ElementContent.Shape => f(s)
          case other                   => other
        },
        Some(key)
      )
    val fillColor = c.fill match
      case Fill.Solid(col)          => Some(col)
      case Fill.Gradient(col, _, _) => Some(col)
      case Fill.NoFill              => None
    div(
      cls := "ve-stack",
      panelSection(
        t(ctrl, "ve-insp-fill"),
        div(
          cls := "ve-row",
          textToggle("∅", "No fill", c.fill == Fill.NoFill, setShape(_.copy(fill = Fill.NoFill), "fill"))
        ),
        colorPicker(fillColor, col => setShape(_.copy(fill = Fill.Solid(col)), "fill"))
      ),
      panelSection(
        t(ctrl, "ve-insp-border"),
        div(
          cls := "ve-row",
          textToggle("—", "No border", c.stroke.isEmpty, setShape(_.copy(stroke = None), "stroke")),
          textToggle(
            "▢",
            "Border",
            c.stroke.isDefined,
            setShape(s => s.copy(stroke = Some(s.stroke.getOrElse(Stroke(DesignColor.Ink, 0.5)))), "stroke")
          ),
          textToggle(
            "┄",
            "Dashed",
            c.stroke.exists(_.dash == StrokeDash.Dashed),
            setShape(
              s =>
                s.copy(stroke = Some(s.stroke.getOrElse(Stroke(DesignColor.Ink, 0.5)).copy(dash = StrokeDash.Dashed))),
              "stroke"
            )
          )
        ),
        c.stroke match
          case Some(s) =>
            div(
              cls := "ve-stack",
              field(
                t(ctrl, "ve-insp-border-width"),
                slider(
                  s.widthMm,
                  0.1,
                  6,
                  0.1,
                  v => setShape(x => x.copy(stroke = x.stroke.map(_.copy(widthMm = v))), "sw")
                )
              ),
              colorPicker(Some(s.color), col => setShape(x => x.copy(stroke = x.stroke.map(_.copy(color = col))), "sc"))
            )
          case None => emptyNode
      ),
      if c.kind == ShapeKind.Rectangle then
        field(
          t(ctrl, "ve-insp-radius"),
          slider(c.cornerRadiusMm, 0, 40, 0.5, v => setShape(_.copy(cornerRadiusMm = v), "radius"))
        )
      else emptyNode
    )

  private def clipartInspector(ctrl: EditorController, c: ElementContent.Clipart): Node =
    panelSection(
      t(ctrl, "ve-insp-color"),
      colorPicker(
        Some(c.color),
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
  private def calendarInspector(ctrl: EditorController, spec: CalendarSpec, lang: Language, document: Boolean): Node =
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
    val months = (1 to 12).toList.map(m => m -> CalendarMath.monthName(m, lang))
    val years  = (spec.year - 2 to spec.year + 3).toList.map(y => y -> y.toString)
    div(
      cls := "ve-stack",
      div(
        cls := "ve-grid2",
        field(
          t(ctrl, if document then "ve-cal-start-month" else "ve-cal-month"),
          selectBox[Int](
            months,
            spec.month,
            m => if document then ctrl.setCalendarStart(spec.year, m) else update(_.copy(month = m))
          )
        ),
        field(
          t(ctrl, "ve-cal-year"),
          selectBox[Int](
            years,
            spec.year,
            y => if document then ctrl.setCalendarStart(y, spec.month) else update(_.copy(year = y))
          )
        )
      ),
      div(
        cls := "ve-grid2",
        field(
          t(ctrl, "ve-cal-language"),
          selectBox[Language](
            List(Language.Cs -> "Čeština", Language.En -> "English"),
            spec.language,
            l => update(_.copy(language = l))
          )
        ),
        field(
          t(ctrl, "ve-cal-week-start"),
          selectBox[WeekStart](
            List(
              WeekStart.Monday -> (if lang == Language.Cs then "Pondělí" else "Monday"),
              WeekStart.Sunday -> (if lang == Language.Cs then "Neděle" else "Sunday")
            ),
            spec.weekStart,
            w => update(_.copy(weekStart = w))
          )
        )
      ),
      div(
        cls := "ve-row ve-row-wrap",
        textToggle(
          "CZ",
          "Czech holidays",
          spec.holidays == HolidaySet.Czech,
          update(s =>
            s.copy(holidays = if s.holidays == HolidaySet.Czech then HolidaySet.NoHolidays else HolidaySet.Czech)
          )
        ),
        textToggle(
          "#",
          "Week numbers",
          spec.showWeekNumbers,
          update(s => s.copy(showWeekNumbers = !s.showWeekNumbers))
        ),
        textToggle("▦", "Grid", spec.showGrid, update(s => s.copy(showGrid = !s.showGrid))),
        textToggle("Aa", "Header", spec.showHeader, update(s => s.copy(showHeader = !s.showHeader)))
      ),
      field(
        t(ctrl, "ve-insp-font"),
        selectBox[String](FontCatalog.all.map(f => f.key -> f.family), spec.fontKey, k => update(_.copy(fontKey = k)))
      ),
      panelSection(
        t(ctrl, "ve-cal-accent"),
        colorPicker(Some(spec.headerColor), col => update(_.copy(headerColor = col)))
      ),
      panelSection(
        t(ctrl, "ve-cal-weekend"),
        colorPicker(Some(spec.weekendColor), col => update(_.copy(weekendColor = col)))
      )
    )

  // ── Page & design inspector ──────────────────────────────────────────────

  private def pageInspector(ctrl: EditorController, lang: Language): Node =
    div(
      display.contents,
      child <-- ctrl.doc
        .combineLatest(ctrl.pageId)
        .map({ case (d, pid) =>
          val page     = d.page(pid).getOrElse(d.pages.head)
          val f        = d.format
          val calendar =
            d.allElements.collectFirst { case DesignElement(_, _, ElementContent.Calendar(s), _, _, _) => s }
          div(
            cls := "ve-stack",
            div(cls := "ve-inspector-head", h3(cls := "ve-panel-title", DesignSvg.pageLabel(d, page, lang))),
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
                    span(cls := "ve-fact-label", child.text <-- t(ctrl, "ve-fact-cut")),
                    span(cls := "ve-fact-value", cutSummary(spec, lang))
                  )
                case None => fact(t(ctrl, "ve-fact-pages"), d.pages.size.toString)
            ),
            f.cut match
              case Some(spec) =>
                div(
                  cls := "ve-legend",
                  span(cls := (if spec.kind == CutKind.KissCut then "ve-legend-swatch ve-legend-kiss"
                               else "ve-legend-swatch ve-legend-bleed")),
                  span(
                    child.text <-- t(ctrl, if spec.kind == CutKind.KissCut then "ve-legend-kiss" else "ve-legend-cut")
                  ),
                  if spec.kind == CutKind.KissCut then
                    div(
                      display.contents,
                      span(cls := "ve-legend-swatch ve-legend-backing"),
                      span(child.text <-- t(ctrl, "ve-legend-backing"))
                    )
                  else emptyNode
                )
              case None =>
                div(
                  cls := "ve-legend",
                  span(cls := "ve-legend-swatch ve-legend-bleed"),
                  span(child.text <-- t(ctrl, "ve-legend-bleed")),
                  span(cls := "ve-legend-swatch ve-legend-safe"),
                  span(child.text <-- t(ctrl, "ve-legend-safe"))
                ),
            calendar match
              case Some(spec) =>
                panelSection(t(ctrl, "ve-cal-settings"), calendarInspector(ctrl, spec, lang, document = true))
              case None => emptyNode,
            checksPanel(ctrl, d, lang)
          )
        })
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

  private def fact(label: Signal[String], value: String): Node =
    div(cls := "ve-fact", span(cls := "ve-fact-label", child.text <-- label), span(cls := "ve-fact-value", value))

  def checksPanel(ctrl: EditorController, d: DesignDocument, lang: Language): Node =
    val issues = DesignPreflight.check(d)
    panelSection(
      t(ctrl, "ve-checks-title"),
      if issues.isEmpty then
        div(cls := "ve-check ve-check-ok", Icons(Icon.CheckCircle, 16), span(child.text <-- t(ctrl, "ve-checks-ok")))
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
              cls := tone,
              onClick.run(onFix),
              Icons(if issue.severity == IssueSeverity.Error then Icon.XCircle else Icon.AlertTriangle, 15),
              span(
                cls := "ve-check-text",
                span(child.text <-- issueText(ctrl, issue.kind)),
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
