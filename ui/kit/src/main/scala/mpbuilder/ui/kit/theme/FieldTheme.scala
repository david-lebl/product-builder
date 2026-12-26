package mpbuilder.ui.kit.theme

import kyo.*
import kyo.Style.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Styles of the field and form components (`FieldChrome`, `TextField`, ...) and tooltips; part of `KitTheme.stylesheet`.
  *
  * The box takes its colours from the attributes of the input inside it (`:has(...)`), so a changing state never
  * re-renders the box.
  */
object FieldTheme:

  private val box: Selector                  = Selector.cls("mp-input-box")
  private def boxHas(inner: String)          = box.pseudo(s"has($inner)")
  private def tone(color: Color): Style      = Style.borderColor(color)
  private def ring(color: Color): Style      = Style.shadow(0.px, 0.px, 0.px, 3.px, color)
  private val invalid                        = boxHas("""[aria-invalid="true"]""")
  private def message(name: String): String  = s"mp-field-msg-$name"
  private def inBox(cls: String, in: String) = Selector.cls(cls).descendant(Selector.cls(in))

  val stylesheet: Stylesheet =
    Stylesheet
      .rule("mp-form", Style.column.gap(10.px).width(100.pct))
      .rule("mp-field-head", Style.row.align(Alignment.center).gap(5.px))
      .rule(
        "mp-field-label",
        Style.row.gap(3.px).fontSize(13.px).fontWeight(FontWeight.w600).color(inkSecondary).lineHeight(1.35)
      )
      .rule("mp-field-star", Style.color(rose))
      // ── Box ────────────────────────────────────────────────────────────────
      .rule(
        "mp-input-box",
        Style.row
          .align(Alignment.center)
          .gap(8.px)
          .width(100.pct)
          .minHeight(40.px)
          .padding(0.px, 11.px)
          .rounded(10.px)
          .border(1.px, borderStrong)
          .bg(surface)
          .color(ink)
          .transition(TransitionProperty.all, 120, Easing.easeOut)
          .hover(Style.borderColor(inkMuted))
      )
      .rule(box.pseudo("focus-within"), tone(brand) ++ ring(focusRing))
      .rule("mp-input-box-sm", Style.minHeight(32.px).padding(0.px, 9.px).rounded(8.px).gap(6.px))
      .rule(boxHas("""[data-tone="success"]"""), tone(emerald))
      .rule(boxHas("""[data-tone="warning"]"""), tone(amber))
      .rule(boxHas("""[data-tone="warning"]""").pseudo("focus-within"), ring(amberRing))
      .rule(invalid, tone(rose))
      .rule(invalid.pseudo("focus-within"), ring(roseRing))
      .rule(boxHas(".mp-input-native:read-only:not(select)"), Style.borderStyle(BorderStyle.dashed).bg(surfaceAlt))
      .rule(
        boxHas(".mp-input-native:disabled"),
        Style
          .borderStyle(BorderStyle.solid)
          .borderColor(KitTheme.Palette.border)
          .bg(surfaceAlt)
          .opacity(0.65)
          .cursor(Cursor.notAllowed)
      )
      .rule(
        "mp-input-native",
        Style
          .flexGrow(1.0)
          .flexShrink(1.0)
          .flexBasis(0.px)
          .minWidth(0.px)
          .padding(9.px, 0.px)
          .border(0.px, BorderStyle.none, Color.transparent)
          .bg(Color.transparent)
          .color(ink)
          .fontSize(14.px)
          .lineHeight(1.4)
      )
      .rule(Selector.cls("mp-input-native").pseudo("disabled"), Style.cursor(Cursor.notAllowed))
      .rule(inBox("mp-input-box-sm", "mp-input-native"), Style.padding(5.px, 0.px).fontSize(13.px))
      .rule(
        "mp-input-addon",
        Style.row
          .align(Alignment.center)
          .gap(6.px)
          .flexShrink(0.0)
          .color(inkMuted)
          .fontSize(13.px)
          .fontWeight(FontWeight.w600)
          .whiteSpace(WhiteSpace.noWrap)
      )
      .rule(
        "mp-input-action",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(24.px)
          .height(24.px)
          .flexShrink(0.0)
          .padding(0.px)
          .rounded(6.px)
          .border(0.px, BorderStyle.none, Color.transparent)
          .bg(Color.transparent)
          .color(inkMuted)
          .cursor(Cursor.pointer)
          .hover(Style.bg(surfaceHover).color(ink))
      )
      .rule("mp-input-box-area", Style.align(Alignment.start))
      .rule("mp-input-steps", Style.row.gap(2.px).flexShrink(0.0))
      .rule("mp-input-chevron", Style.row.flexShrink(0.0).color(inkMuted))
      // ── Form ───────────────────────────────────────────────────────────────
      .rule("mp-form-row", Style.row.flexWrap(_.wrap).gap(14.px).width(100.pct))
      .rule("mp-form-cell", Style.column.minWidth(0.px))
      .rule(
        "mp-form-section",
        Style.column.gap(10.px).width(100.pct)
      )
      .rule("mp-form-section-title", Style.fontSize(15.px).fontWeight(FontWeight.w700).color(ink))
      .rule("mp-form-section-note", Style.fontSize(13.px).lineHeight(1.5).color(inkSecondary))
      .rule(
        "mp-form-actions",
        Style.row.flexWrap(_.wrap).align(Alignment.center).gap(10.px).margin(6.px, 0.px, 0.px, 0.px)
      )
      .rule(
        "mp-error-summary",
        Style.column
          .gap(8.px)
          .padding(12.px, 14.px)
          .rounded(12.px)
          .border(1.px, rose)
          .bg(roseSoft)
          .color(roseInk)
          .fontSize(13.px)
      )
      .rule("mp-error-summary-title", Style.row.align(Alignment.center).gap(7.px).fontWeight(FontWeight.w700))
      .rule("mp-error-summary-list", Style.column.gap(4.px).padding(0.px).margin(0.px))
      .rule(
        "mp-error-summary-link",
        Style.row
          .flexWrap(_.wrap)
          .gap(6.px)
          .padding(2.px, 0.px)
          .border(0.px, BorderStyle.none, Color.transparent)
          .bg(Color.transparent)
          .color(roseInk)
          .fontSize(13.px)
          .cursor(Cursor.pointer)
      )
      .rule("mp-error-summary-name", Style.fontWeight(FontWeight.w700))
      // ── Footer ─────────────────────────────────────────────────────────────
      .rule("mp-field-foot", Style.row.align(Alignment.start).justify(Justification.spaceBetween).gap(8.px))
      .rule("mp-field-foot-reserved", Style.minHeight(17.px))
      .rule("mp-field-msgs", Style.column.gap(2.px).flexGrow(1.0).minWidth(0.px).fontSize(12.px).lineHeight(1.4))
      .rule("mp-field-help", Style.color(inkMuted))
      .rule("mp-field-msg", Style.row.align(Alignment.center).gap(5.px).fontWeight(FontWeight.w600))
      .rule(message("error"), Style.color(roseInk))
      .rule(message("warning"), Style.color(amberInk))
      .rule(message("success"), Style.color(emeraldInk))
      .rule(message("info"), Style.color(inkSecondary).fontWeight(FontWeight.normal))
      .rule("mp-field-count", Style.fontSize(11.px).lineHeight(1.5).flexShrink(0.0).color(inkMuted))
      .rule("mp-field-count-near", Style.color(amberInk).fontWeight(FontWeight.w600))
      .rule("mp-field-count-over", Style.color(roseInk).fontWeight(FontWeight.w700))
      // ── Tooltip ────────────────────────────────────────────────────────────
      .rule("mp-tooltip", Style.position(Position.relative).display(Display.inlineFlex).flexShrink(0.0))
      .rule(
        "mp-tooltip-bubble",
        Style.displayNone
          .position(Position.absolute)
          .bottom(Length.Calc("100% + 7px"))
          .left(50.pct)
          .translate((-50).pct, 0.px)
          .zIndex(75)
          .padding(6.px, 10.px)
          .rounded(8.px)
          .bg(inverseBg)
          .color(inverseInk)
          .fontSize(12.px)
          .fontWeight(FontWeight.w500)
          .lineHeight(1.4)
          .shadow(0.px, 10.px, 24.px, (-6).px, shadowStrong)
      )
      .rule(
        Selector.cls("mp-tooltip").pseudo("hover").child(Selector.cls("mp-tooltip-bubble")),
        Style.display(Display.block)
      )
      .rule(
        Selector.cls("mp-tooltip").pseudo("focus-within").child(Selector.cls("mp-tooltip-bubble")),
        Style.display(Display.block)
      )
      .rule(
        "mp-tooltip-hint",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(18.px)
          .height(18.px)
          .padding(0.px)
          .rounded(999.px)
          .border(0.px, BorderStyle.none, Color.transparent)
          .bg(Color.transparent)
          .color(inkMuted)
          .cursor(Cursor.pointer)
          .hover(Style.color(brand))
          .focus(Style.color(brand))
      )

  /** The few declarations `kyo.Style` has no property for. Unlike `KitTheme.documentCss` this touches only the kit's own
    * classes, so embeds such as the calculator widget inject it too.
    */
  // An empty line for messages gives back the gap above it: a search box would sit too high next to buttons.
  // A click on a label or icon INSIDE a submit button does not submit in kyo-ui, so clicks must hit the button itself.
  val css: String =
    ChoiceTheme.css + """.mp-btn>*,.mp-icon-btn>*{pointer-events:none}
      |.mp-btn{font-family:inherit}
      |.mp-input-native{outline:none;font-family:inherit}
      |.mp-field-count{font-variant-numeric:tabular-nums}
      |.mp-field-foot:not(.mp-field-foot-reserved):not(:has(.mp-field-msg,.mp-field-help,.mp-field-count)){margin-top:-6px}
      |.mp-field-msg>.mp-icon{flex-shrink:0}
      |.mp-form-row{row-gap:10px}
      |.mp-form-row>*{flex:1 1 170px;min-width:0}
      |.mp-error-summary-list{list-style:none}
      |.mp-error-summary-link{text-align:left}
      |.mp-error-summary-link:hover{text-decoration:underline}
      |.mp-input-number{font-variant-numeric:tabular-nums}
      |.mp-input-code{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:12px;line-height:1.5}
      |textarea.mp-input-native{resize:vertical;min-height:2.9em}
      |select.mp-input-native{appearance:none;-webkit-appearance:none;cursor:pointer;text-overflow:ellipsis;padding-right:26px;margin-right:-30px}
      |select.mp-input-native option{background:var(--mp-surface);color:var(--mp-ink)}
      |.mp-input-chevron{pointer-events:none}
      |.mp-input-box-select:has([readonly]) .mp-input-chevron{display:none}
      |.mp-tooltip-bubble{width:max-content;max-width:min(260px,80vw);pointer-events:none}
      |.mp-spinner{width:14px;height:14px;flex-shrink:0;border-radius:50%;border:2px solid;border-color:currentColor transparent currentColor currentColor;opacity:.7;animation:mp-spin .8s linear infinite}
      |.mp-btn[aria-disabled="true"]{opacity:.65;cursor:default}
      |.mp-btn:not(.mp-btn-primary):not(.mp-btn-success) .mp-count-pill{background:var(--mp-brand-soft);color:var(--mp-brand-ink)}
      |.mp-icon-btn-on{background:var(--mp-brand-soft);color:var(--mp-brand-ink)}
      |.mp-toast-close,.mp-toast-close:hover{color:inherit;opacity:.75}
      |.mp-toast-close:hover{background:rgba(255,255,255,.12);opacity:1}
      |@keyframes mp-spin{to{transform:rotate(360deg)}}
      |""".stripMargin
