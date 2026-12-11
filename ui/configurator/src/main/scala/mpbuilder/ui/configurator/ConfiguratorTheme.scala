package mpbuilder.ui.configurator

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import kyo.Style.*
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.kit.theme.KitTheme.*

/** Stylesheet section of the product configurator: split layout, option grid, material swatches, sticky price dock,
  * re-opened cart line banner.
  */
object ConfiguratorTheme:

  import KitTheme.Palette.*

  val stylesheet: Stylesheet =
    Stylesheet
      .rule("mp-skel-btn", Style.rounded(12.px))
      .rule(
        "mp-option-grid",
        Style.row
          .flexWrap(FlexWrap.wrap)
          .gap(10.px)
          .align(Alignment.stretch)
      )
      .rule(
        "mp-option-card-active",
        Style.column
          .bg(brandSoft)
          .border(2.px, brand)
          .rounded(12.px)
          .padding(11.px, 13.px)
          .gap(4.px)
          .flexGrow(1.0)
          .flexBasis(200.px)
          .align(Alignment.stretch)
          .cursor(Cursor.pointer)
          .textAlign(TextAlign.left)
          .color(ink)
          .shadow(0.px, 0.px, 0.px, 3.px, focusRing)
      )
      .rule(
        "mp-combo-weight",
        Style
          .padding(3.px, 8.px)
          .rounded(999.px)
          .bg(surfaceAlt)
          .border(1.px, border)
          .fontSize(12.px)
          .fontWeight(FontWeight.w700)
          .color(inkSecondary)
          .whiteSpace(WhiteSpace.noWrap)
      )
      .rule(
        "mp-combo-swatch",
        Style.width(30.px).height(30.px).rounded(8.px).border(1.px, borderStrong).flexShrink(0.0)
      )
      .rule(
        "mp-swatch-uncoated",
        Style.bgGradient(
          GradientDirection.toBottomRight,
          (Color.hex("#FAFAF7").getOrElse(Color.white), 0.pct),
          (Color.hex("#E7E5DE").getOrElse(Color.white), 100.pct)
        )
      )
      .rule(
        "mp-swatch-coatedgloss",
        Style.bgGradient(
          GradientDirection.toBottomRight,
          (Color.hex("#FFFFFF").getOrElse(Color.white), 0.pct),
          (Color.hex("#C7D2FE").getOrElse(Color.white), 100.pct)
        )
      )
      .rule(
        "mp-swatch-coatedsilk",
        Style.bgGradient(
          GradientDirection.toBottomRight,
          (Color.hex("#F8FAFC").getOrElse(Color.white), 0.pct),
          (Color.hex("#DDE3EC").getOrElse(Color.white), 100.pct)
        )
      )
      .rule(
        "mp-swatch-coatedmatte",
        Style.bgGradient(
          GradientDirection.toBottomRight,
          (Color.hex("#F1F2F4").getOrElse(Color.white), 0.pct),
          (Color.hex("#D4D7DD").getOrElse(Color.white), 100.pct)
        )
      )
      .rule(
        "mp-swatch-naturaltextured",
        Style.bgGradient(
          GradientDirection.toBottomRight,
          (Color.hex("#E9D8B8").getOrElse(Color.white), 0.pct),
          (Color.hex("#B9946A").getOrElse(Color.white), 100.pct)
        )
      )
      .rule(
        "mp-swatch-transparentfilm",
        Style.bgGradient(
          GradientDirection.toBottomRight,
          (Color.hex("#E0F2FE").getOrElse(Color.white), 0.pct),
          (Color.hex("#F8FAFC").getOrElse(Color.white), 100.pct)
        )
      )
      .rule(
        "mp-swatch-metallic",
        Style.bgGradient(
          GradientDirection.toBottomRight,
          (Color.hex("#E5E7EB").getOrElse(Color.white), 0.pct),
          (Color.hex("#9CA3AF").getOrElse(Color.white), 100.pct)
        )
      )
      .rule(
        "mp-swatch-glazed",
        Style.bgGradient(
          GradientDirection.toBottomRight,
          (Color.hex("#FFFFFF").getOrElse(Color.white), 0.pct),
          (Color.hex("#BFDBFE").getOrElse(Color.white), 100.pct)
        )
      )
      .rule("mp-weight-variants", Style.row.flexWrap(FlexWrap.wrap).align(Alignment.center).gap(8.px))
      // 2-Column Responsive Split (Configurator & Checkout)
      .rule(
        "mp-split-layout",
        Style.row
          .width(100.pct)
          .gap(24.px)
          .align(Alignment.start)
      )
      .rule(
        "mp-split-main",
        Style.column
          .flexGrow(1.0)
          .flexShrink(1.0)
          .minWidth(0.px)
          .gap(20.px)
      )
      .rule(
        "mp-split-aside",
        Style.column
          .width(380.px)
          .flexShrink(0.0)
          .position(Position.sticky)
          .top(82.px)
          .gap(16.px)
      )
      // Sticky bottom dock (mobile / tablet only; shared by configurator & checkout, shown by the <= 960px media block)
      .rule("mp-dock", Style.displayNone)
      .rule("mp-dock-backdrop", Style.displayNone)
      .rule(
        "mp-dock-bar",
        Style.row
          .align(Alignment.center)
          .gap(10.px)
          .padding(8.px, 8.px, 8.px, 6.px)
          .bg(surface)
      )
      .rule(
        "mp-dock-toggle",
        Style.row
          .align(Alignment.center)
          .gap(8.px)
          .flexGrow(1.0)
          .minWidth(0.px)
          .minHeight(48.px)
          .padding(4.px, 8.px)
          .rounded(12.px)
          .bg(Color.transparent)
          .border(0.px, Color.transparent)
          .color(ink)
          .textAlign(TextAlign.left)
          .cursor(Cursor.pointer)
          .hover(Style.bg(surfaceHover))
      )
      .rule(
        "mp-dock-chevron",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(30.px)
          .height(30.px)
          .flexShrink(0.0)
          .rounded(999.px)
          .bg(surfaceAlt)
          .color(inkSecondary)
      )
      .rule(
        "mp-dock-label",
        Style.fontSize(11.px).fontWeight(FontWeight.w600).color(inkMuted).letterSpacing(0.3.px).lineHeight(1.2)
      )
      .rule(
        "mp-dock-price",
        Style.fontSize(20.px).fontWeight(FontWeight.w800).color(ink).lineHeight(1.2).letterSpacing((-0.3).px)
      )
      .rule("mp-dock-sub", Style.fontSize(12.px).fontWeight(FontWeight.w600).color(brand).lineHeight(1.2))
      .rule(
        "mp-dock-cta",
        Style.flexShrink(0.0).minHeight(48.px).padding(10.px, 18.px).rounded(12.px).fontSize(15.px)
      )
      .rule(
        "mp-dock-sheet",
        Style.column
          .gap(14.px)
          .padding(6.px, 16.px, 16.px, 16.px)
          .maxHeight(62.vh)
          .overflowY(Overflow.auto)
          .bg(surface)
          .borderBottom(1.px, border)
          .animation("mp-rise-in", 200, Easing.easeOut)
      )
      .rule(
        "mp-dock-grabber",
        Style
          .width(40.px)
          .height(4.px)
          .rounded(999.px)
          .bg(borderStrong)
          .margin(4.px, Length.Auto, 0.px, Length.Auto)
          .flexShrink(0.0)
      )
      // Configurator: re-opened cart line banner (edit / copy as alternative)
      .rule(
        "mp-cfg-line-banner",
        Style.row
          .align(Alignment.center)
          .gap(12.px)
          .padding(12.px, 14.px)
          .rounded(12.px)
          .bg(brandSoft)
          .color(brandDark)
          .border(1.px, brandBorder)
      )
      .rule(
        "mp-cfg-line-banner-icon",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(34.px)
          .height(34.px)
          .flexShrink(0.0)
          .rounded(999.px)
          .bg(surface)
          .color(brand)
      )
      // Tablet breakpoint (<= 960px)
      .media(Stylesheet.MediaQuery.maxWidth(960.px))(
        Stylesheet
          .rule("mp-split-layout", Style.column.gap(20.px))
          // Stacked asides flow below the main column at full width...
          .rule("mp-split-aside", Style.width(100.pct).position(Position.relative).top(0.px))
          // ...except docked asides (configurator & checkout), whose role is taken over by the sticky bottom dock
          .rule("mp-dock-aside", Style.displayNone)
          .rule(
            "mp-dock",
            Style
              .display(Display.flex)
              .column
              .position(Position.sticky)
              .bottom(12.px)
              .zIndex(46)
              .width(100.pct)
              .bg(surface)
              .border(1.px, border)
              .rounded(18.px)
              .overflow(Overflow.hidden)
              .shadow(0.px, 18.px, 48.px, (-12).px, shadowStrong)
          )
          .rule("mp-dock-open", Style.borderColor(brandBorder))
          .rule(
            "mp-dock-backdrop",
            Style
              .display(Display.block)
              .position(Position.fixed)
              .top(0.px)
              .left(0.px)
              .right(0.px)
              .bottom(0.px)
              .zIndex(45)
              .bg(backdrop)
              .animation("mp-fade-in", 160, Easing.easeOut)
          )
      )
      // Mobile breakpoint (<= 640px)
      .media(Stylesheet.MediaQuery.maxWidth(640.px))(
        Stylesheet
          .rule("mp-dock", Style.bottom(8.px).rounded(16.px))
          .rule("mp-dock-price", Style.fontSize(19.px))
          .rule("mp-dock-cta", Style.padding(10.px, 14.px))
          .rule("mp-option-card-active", Style.flexBasis(140.px))
      )

  /** Document-level CSS of these components (see `KitTheme.documentCss`). */
  val documentCss: String =
    """.mp-dock{margin-bottom:env(safe-area-inset-bottom)}
      |.mp-dock-toggle{-webkit-tap-highlight-color:transparent}
      |.mp-dock-chevron{transition:transform .2s ease}
      |.mp-dock-toggle:active .mp-dock-chevron{transform:scale(.9)}
      |""".stripMargin
