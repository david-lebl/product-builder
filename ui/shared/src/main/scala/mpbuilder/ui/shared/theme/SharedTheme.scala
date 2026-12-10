package mpbuilder.ui.shared.theme

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import kyo.Style.*
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.kit.theme.KitTheme.*

/** Stylesheet section of the domain widgets shared by several apps: artwork drop zones & previews, upload progress,
  * price matrix, order progress stepper, company lookup, detail headers, option cards.
  */
object SharedTheme:

  import KitTheme.Palette.*

  val stylesheet: Stylesheet =
    Stylesheet
      .rule("mp-skel-cell", Style.column.gap(6.px).align(Alignment.center).width(100.pct).padding(10.px, 6.px))
      // File upload progress (drop zones): determinate fill width set inline; the indeterminate sweep is in documentCss.
      .rule(
        "mp-upload-status",
        Style.column
          .gap(6.px)
          .width(100.pct)
          .padding(8.px, 10.px)
          .rounded(10.px)
          .bg(surface)
          .border(1.px, Palette.border)
      )
      .rule(
        "mp-upload-track",
        Style
          .width(100.pct)
          .height(6.px)
          .rounded(999.px)
          .bg(brandSoft)
          .overflow(Overflow.hidden)
          .position(Position.relative)
      )
      .rule("mp-upload-fill", Style.height(100.pct).bg(brand).rounded(999.px))
      .rule("mp-upload-fill-indeterminate", Style.width(40.pct))
      .rule(
        "mp-upload-preview",
        Style.width(40.px).height(40.px).minWidth(40.px).rounded(6.px).border(1.px, Palette.border).flexShrink(0.0)
      )
      .rule(
        "mp-option-card",
        Style.column
          .bg(surface)
          .border(1.px, border)
          .rounded(12.px)
          .padding(12.px, 14.px)
          .gap(4.px)
          .flexGrow(1.0)
          .flexBasis(200.px)
          .align(Alignment.stretch)
          .cursor(Cursor.pointer)
          .textAlign(TextAlign.left)
          .color(ink)
          .transition(TransitionProperty.all, 140, Easing.easeOut)
          .hover(Style.borderColor(brandBorder).bg(surfaceAlt))
      )
      // IČO field with its "Load from ARES" button (CompanyLookup)
      .rule("mp-lookup-row", Style.row.align(Alignment.center).gap(8.px).width(100.pct))
      .rule("mp-lookup-btn", Style.flexShrink(0.0).whiteSpace(WhiteSpace.noWrap))
      // Drawer & Modal Overlays
      .rule(
        "mp-backdrop",
        Style
          .position(Position.fixed)
          .top(0.px)
          .left(0.px)
          .right(0.px)
          .bottom(0.px)
          .zIndex(80)
          .bg(backdrop)
          .animation("mp-fade-in", 160, Easing.easeOut)
          .row
          .justify(Justification.end)
      )
      // Corner Action Bar & ActionMenu Dropdown
      .rule(
        "mp-action-bar",
        Style.row
          .flexWrap(FlexWrap.wrap)
          .align(Alignment.center)
          .justify(Justification.end)
          .gap(8.px)
          .flexShrink(0.0)
      )
      // Detail Header Helpers (Headline + Actions on 1 line; Tags cleanly below)
      .rule(
        "mp-detail-head",
        Style.column
          .gap(8.px)
          .width(100.pct)
          .padding(0.px, 0.px, 12.px, 0.px)
          .borderBottom(1.px, border)
      )
      .rule(
        "mp-detail-head-row",
        Style.row
          .align(Alignment.center)
          .justify(Justification.spaceBetween)
          .gap(12.px)
          .width(100.pct)
      )
      .rule(
        "mp-detail-tags-row",
        Style.row
          .flexWrap(FlexWrap.wrap)
          .align(Alignment.center)
          .gap(6.px)
          .width(100.pct)
      )
      // Order Progress Stepper
      .rule(
        "mp-stepper",
        Style.row
          .align(Alignment.start)
          .justify(Justification.spaceBetween)
          .width(100.pct)
          .gap(4.px)
          .padding(10.px, 4.px, 6.px, 4.px)
      )
      .rule(
        "mp-stepper-step",
        Style.column
          .align(Alignment.center)
          .gap(6.px)
          .flexGrow(1.0)
          .flexBasis(0.px)
          .textAlign(TextAlign.center)
      )
      // Artwork Drag & Drop Upload Zones, Thumbnails & Lightbox Preview
      .rule(
        "mp-dropzone",
        Style.column
          .align(Alignment.center)
          .justify(Justification.center)
          .width(100.pct)
          .padding(18.px, 16.px)
          .rounded(12.px)
          .bg(surfaceAlt)
          .border(2.px, BorderStyle.dashed, borderStrong)
          .cursor(Cursor.pointer)
          .transition(TransitionProperty.all, 140, Easing.easeOut)
          .hover(Style.borderColor(brand).bg(brandSoft))
      )
      .rule(
        "mp-dropzone-compact",
        Style
          .padding(11.px, 12.px)
          .rounded(10.px)
      )
      .rule(
        "mp-dropzone-active",
        Style
          .borderColor(brand)
          .bg(brandSoft)
          .shadow(0.px, 0.px, 0.px, 3.px, brandBorder)
      )
      .rule(
        "mp-art-thumb",
        Style
          .transition(TransitionProperty.all, 140, Easing.easeOut)
          .hover(Style.borderColor(brand).shadow(0.px, 2.px, 8.px, 0.px, shadowSubtle))
      )
      .rule(
        "mp-art-preview-modal",
        Style
          .maxWidth(780.px)
          .width(100.pct)
      )
      .rule(
        "mp-art-preview-frame",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(100.pct)
          .minHeight(240.px)
          .padding(16.px)
          .rounded(12.px)
          .bg(canvas)
          .border(1.px, border)
      )
      // ── Brand Mark ─────────────────────────────────────────────────────────
      .rule(
        "mp-logo-mark",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(34.px)
          .height(34.px)
          .flexShrink(0.0)
          .rounded(10.px)
          .bgGradient(GradientDirection.toBottomRight, (brandStatic, 0.pct), (violetStatic, 100.pct))
          .color(Color.white)
          .shadow(0.px, 4.px, 12.px, (-2).px, Color.rgba(79, 70, 229, 0.45))
      )
      .rule(Selector.cls("mp-option-card").pseudo("focus-visible"), focusVisibleRing)
      .rule(Selector.cls("mp-matrix-cell-btn").pseudo("focus-visible"), focusVisibleRing)
      // Quantity & Speed Price Matrix (Tier Table)
      .rule(
        "mp-matrix-modal",
        Style.width(680.px)
      )
      .rule(
        "mp-matrix-scroll",
        Style.width(100.pct).overflowX(Overflow.auto)
      )
      .rule(
        "mp-matrix-grid",
        Style.column.width(100.pct).minWidth(480.px).gap(6.px)
      )
      .rule(
        "mp-matrix-header",
        Style.row
          .align(Alignment.center)
          .gap(8.px)
          .padding(0.px, 4.px, 6.px, 4.px)
          .borderBottom(1.px, border)
      )
      .rule(
        "mp-matrix-row",
        Style.row
          .align(Alignment.stretch)
          .gap(8.px)
          .padding(4.px)
          .rounded(12.px)
          .transition(TransitionProperty.backgroundColor, 140, Easing.easeOut)
      )
      .rule(
        "mp-matrix-row-active",
        Style.bg(surfaceAlt)
      )
      .rule(
        "mp-matrix-qty-col",
        Style.column
          .justify(Justification.center)
          .align(Alignment.start)
          .gap(3.px)
          .width(136.px)
          .flexShrink(0.0)
          .padding(6.px, 8.px)
      )
      .rule(
        "mp-matrix-speed-col",
        Style.column
          .align(Alignment.center)
          .justify(Justification.center)
          .flexGrow(1.0)
          .flexBasis(110.px)
          .minWidth(100.px)
      )
      .rule(
        "mp-matrix-cell-btn",
        Style.column
          .align(Alignment.center)
          .justify(Justification.center)
          .gap(2.px)
          .width(100.pct)
          .padding(9.px, 10.px)
          .rounded(10.px)
          .bg(surface)
          .border(1.px, border)
          .color(ink)
          .cursor(Cursor.pointer)
          .textAlign(TextAlign.center)
          .transition(TransitionProperty.all, 140, Easing.easeOut)
          .hover(Style.borderColor(brandBorder).bg(surfaceAlt))
      )
      .rule(
        "mp-matrix-cell-active",
        Style
          .bg(brandSoft)
          .border(1.px, brand)
          .shadow(0.px, 0.px, 0.px, 2.px, focusRing)
          .hover(Style.bg(brandSoft).borderColor(brand))
      )
      .rule(
        "mp-matrix-cell-disabled",
        Style
          .bg(surfaceAlt)
          .border(1.px, border)
          .color(inkMuted)
          .opacity(0.6)
          .cursor(Cursor.notAllowed)
          .hover(Style.borderColor(border).bg(surfaceAlt))
      )
      .rule(
        "mp-matrix-unit",
        Style.fontSize(13.px).fontWeight(FontWeight.w700).color(ink).lineHeight(1.2)
      )
      .rule(
        "mp-matrix-unit-active",
        Style.color(brandDark)
      )
      .rule(
        "mp-matrix-total",
        Style.fontSize(11.px).color(inkMuted).lineHeight(1.25)
      )
      // Mobile breakpoint (<= 640px)
      .media(Stylesheet.MediaQuery.maxWidth(640.px))(
        Stylesheet
          .rule("mp-option-card", Style.flexBasis(140.px))
      )

  /** Document-level CSS of these components (see `KitTheme.documentCss`). */
  val documentCss: String =
    """.mp-header,.mp-admin-topbar{-webkit-backdrop-filter:saturate(180%) blur(14px);backdrop-filter:saturate(180%) blur(14px)}
      |.mp-dock-sheet,.mp-drawer-body{overscroll-behavior:contain}
      |.mp-upload-fill{transition:width .2s ease-out}.mp-upload-preview{object-fit:cover}
      |""".stripMargin
