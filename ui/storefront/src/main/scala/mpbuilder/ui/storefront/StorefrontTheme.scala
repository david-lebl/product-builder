package mpbuilder.ui.storefront

import kyo.*
import kyo.Style.*
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.configurator.ConfiguratorTheme
import mpbuilder.ui.shared.theme.SharedTheme

/** Stylesheet section of the storefront (header, hero, catalog grid, product detail, Design Studio promo, cart drawer)
  * and the full stylesheet of the storefront page.
  *
  * Mobile-first breakpoints:
  *   - Desktop: > 960px (2-column configurator/checkout with sticky side summary, 3-col catalog cards)
  *   - Tablet:  <= 960px (stacked configurator/checkout, 2-col catalog cards, compact header)
  *   - Mobile:  <= 640px (single-column cards, full-width drawer/modal, touch-friendly >= 40px targets)
  */
object StorefrontTheme:

  import KitTheme.Palette.*

  val stylesheet: Stylesheet =
    Stylesheet
      // Root containers
      .rule(
        "mp-app",
        Style.column
          .minHeight(100.vh)
          .bg(canvas)
          .color(ink)
          .fontFamily(fontStack)
          .fontSize(15.px)
          .lineHeight(1.55)
      )
      .rule(
        "mp-container",
        Style.column
          .width(100.pct)
          .maxWidth(1240.px)
          .margin(0.px, Length.Auto)
          .padding(0.px, 24.px)
      )
      .rule(
        "mp-main",
        Style.padding(28.px, 24.px, 56.px, 24.px).flexGrow(1.0)
      )
      // Sticky Header
      .rule(
        "mp-header",
        Style
          .position(Position.sticky)
          .top(0.px)
          .zIndex(40)
          .width(100.pct)
          .bg(glassHeader)
          .borderBottom(1.px, border)
      )
      .rule(
        "mp-header-inner",
        Style.row
          .width(100.pct)
          .maxWidth(1240.px)
          .margin(0.px, Length.Auto)
          .padding(10.px, 24.px)
          .minHeight(64.px)
          .align(Alignment.center)
          .justify(Justification.spaceBetween)
          .gap(16.px)
      )
      .rule(
        "mp-desktop-nav",
        Style.row.gap(4.px).align(Alignment.center)
      )
      .rule(
        "mp-mobile-menu",
        Style.column
          .width(100.pct)
          .bg(surface)
          .borderTop(1.px, border)
          .padding(12.px, 20.px)
          .gap(8.px)
          .maxHeight(80.vh)
          .overflowY(Overflow.auto)
      )
      // Hero Banner
      .rule(
        "mp-hero",
        Style.column
          .width(100.pct)
          .padding(44.px, 40.px)
          .rounded(24.px)
          .bgGradient(
            GradientDirection.toBottomRight,
            (brandDeep, 0.pct),
            (brandStatic, 55.pct),
            (violetStatic, 100.pct)
          )
          .color(Color.white)
          .gap(16.px)
          .overflow(Overflow.hidden)
          .shadow(0.px, 18.px, 40.px, (-12).px, Color.rgba(79, 70, 229, 0.45))
      )
      .rule(
        "mp-hero-title",
        Style.fontSize(36.px).fontWeight(FontWeight.w800).lineHeight(1.15).letterSpacing((-0.6).px).color(Color.white)
      )
      .rule(
        "mp-card-product",
        Style.column
          .bg(surface)
          .border(1.px, border)
          .rounded(18.px)
          .padding(0.px)
          .gap(0.px)
          .flexGrow(1.0)
          .flexShrink(1.0)
          .flexBasis(300.px)
          .maxWidth(420.px)
          .overflow(Overflow.hidden)
          .shadow(0.px, 1.px, 2.px, 0.px, shadowSubtle)
          .cursor(Cursor.pointer)
          .transition(TransitionProperty.all, 180, Easing.easeOut)
          .hover(
            Style.borderColor(brandBorder).translate(0.px, (-3).px).shadow(0.px, 14.px, 30.px, (-8).px, shadowMedium)
          )
      )
      .rule(
        "mp-card-grid",
        Style.row
          .flexWrap(FlexWrap.wrap)
          .gap(18.px)
          .align(Alignment.stretch)
      )
      .rule(
        "mp-dock-error",
        Style.row
          .align(Alignment.center)
          .gap(8.px)
          .padding(8.px, 14.px)
          .bg(roseSoft)
          .color(roseInk)
          .borderBottom(1.px, roseBorder)
          .fontSize(12.px)
          .fontWeight(FontWeight.w600)
          .lineHeight(1.35)
      )
      // Cart line actions (edit / copy as alternative / remove)
      .rule("mp-cart-line-actions", Style.row.flexWrap(FlexWrap.wrap).align(Alignment.center).gap(4.px))
      .rule(
        "mp-drawer",
        Style.column
          .width(460.px)
          .maxWidth(100.pct)
          .height(100.pct)
          .bg(surface)
          .borderLeft(1.px, border)
          .shadow((-12).px, 0.px, 40.px, 0.px, shadowStrong)
          .animation("mp-slide-in-right", 220, Easing.easeOut)
          .overflow(Overflow.hidden)
      )
      .rule("mp-drawer-grabber", Style.displayNone)
      .rule(
        "mp-drawer-header",
        rowBetween
          .padding(18.px, 20.px)
          .borderBottom(1.px, border)
          .bg(surface)
          .flexShrink(0.0)
      )
      .rule(
        "mp-drawer-body",
        Style.column
          .gap(16.px)
          .padding(18.px, 20.px)
          .flexGrow(1.0)
          .minHeight(0.px)
          .overflowY(Overflow.auto)
      )
      .rule(
        "mp-drawer-footer",
        Style.column
          .gap(10.px)
          .padding(14.px, 20.px, 16.px, 20.px)
          .borderTop(1.px, border)
          .bg(surface)
          .flexShrink(0.0)
          .shadow(0.px, (-8).px, 24.px, (-12).px, shadowMedium)
      )
      .rule("mp-drawer-cta", Style.minHeight(48.px))
      // ── Assistant chat (launcher bubble, chat window, messages, proposal card) ──
      .rule(
        "mp-assistant-launcher",
        Style.row
          .position(Position.fixed)
          .right(24.px)
          .bottom(24.px)
          .zIndex(60)
          .align(Alignment.center)
          .gap(8.px)
          .padding(12.px, 18.px)
          .rounded(999.px)
          .border(0.px, Color.transparent)
          .bg(brand)
          .color(Color.white)
          .fontSize(14.px)
          .fontWeight(FontWeight.w700)
          .cursor(Cursor.pointer)
          .shadow(0.px, 12.px, 28.px, (-8).px, shadowStrong)
          .hover(Style.bg(brandHover))
      )
      .rule(
        "mp-assistant-launcher-open",
        Style.justify(Justification.center).width(56.px).height(56.px).padding(0.px)
      )
      // The chat window floats above the launcher; the page behind it stays usable.
      .rule(
        "mp-assistant-window",
        Style.column
          .position(Position.fixed)
          .right(24.px)
          .bottom(92.px)
          .zIndex(61)
          .width(380.px)
          .height(600.px)
          .maxHeight(78.vh)
          .bg(surface)
          .border(1.px, border)
          .rounded(18.px)
          .shadow(0.px, 24.px, 60.px, (-12).px, shadowStrong)
          .overflow(Overflow.hidden)
          .animation("mp-rise-in", 180, Easing.easeOut)
      )
      .rule(
        "mp-assistant-header",
        rowBetween
          .gap(10.px)
          .padding(12.px, 12.px, 12.px, 16.px)
          .borderBottom(1.px, border)
          .flexShrink(0.0)
      )
      .rule("mp-assistant-title", Style.margin(0.px).fontSize(15.px).fontWeight(FontWeight.w800).color(ink))
      .rule(
        "mp-assistant-avatar",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(36.px)
          .height(36.px)
          .flexShrink(0.0)
          .rounded(10.px)
          .bg(brandSoft)
          .color(brand)
      )
      .rule(
        "mp-assistant-badge",
        Style
          .fontSize(11.px)
          .fontWeight(FontWeight.w800)
          .letterSpacing(0.6.px)
          .textTransform(TextTransform.uppercase)
          .color(violet)
      )
      .rule(
        "mp-assistant-disclosure",
        Style
          .padding(6.px, 16.px)
          .fontSize(12.px)
          .lineHeight(1.45)
          .color(inkMuted)
          .bg(surfaceAlt)
          .borderBottom(1.px, border)
          .flexShrink(0.0)
      )
      .rule(
        "mp-assistant-gate",
        Style.column
          .flexGrow(1.0)
          .align(Alignment.center)
          .justify(Justification.center)
          .textAlign(TextAlign.center)
          .gap(12.px)
          .padding(20.px)
      )
      .rule(
        "mp-assistant-gate-icon",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(48.px)
          .height(48.px)
          .rounded(999.px)
          .bg(brandSoft)
          .color(brand)
      )
      // Newest message at the bottom, kept in view as the thread grows (no scripted scrolling).
      .rule(
        "mp-assistant-body",
        Style.columnReverse.flexGrow(1.0).minHeight(0.px).overflowY(Overflow.auto).padding(14.px, 14.px)
      )
      .rule(
        "mp-assistant-footer",
        Style.column.padding(10.px, 12.px).borderTop(1.px, border).bg(surface).flexShrink(0.0)
      )
      .rule("mp-assistant-thread", Style.column.gap(10.px))
      .rule(
        "mp-assistant-msg",
        Style.column
          .gap(10.px)
          .maxWidth(90.pct)
          .padding(10.px, 14.px)
          .fontSize(14.px)
          .lineHeight(1.5)
      )
      .rule(
        "mp-assistant-msg-shopper",
        Style.alignSelf(Alignment.end).bg(brand).color(Color.white).rounded(14.px, 14.px, 4.px, 14.px)
      )
      .rule(
        "mp-assistant-msg-bot",
        Style
          .alignSelf(Alignment.start)
          .bg(surfaceAlt)
          .color(ink)
          .border(1.px, border)
          .rounded(14.px, 14.px, 14.px, 4.px)
      )
      .rule("mp-assistant-chips", Style.row.flexWrap(FlexWrap.wrap).gap(6.px).alignSelf(Alignment.start))
      .rule(
        "mp-assistant-chip",
        Style
          .padding(6.px, 12.px)
          .rounded(999.px)
          .border(1.px, brandBorder)
          .bg(surface)
          .color(brandDark)
          .fontSize(13.px)
          .fontWeight(FontWeight.w600)
          .cursor(Cursor.pointer)
          .hover(Style.bg(brandSoft))
      )
      .rule("mp-assistant-typing", Style.row.gap(5.px).align(Alignment.center).padding(14.px, 16.px))
      .rule(
        "mp-assistant-failed",
        Style.row.flexWrap(FlexWrap.wrap).gap(8.px).align(Alignment.center).fontSize(13.px).color(roseInk)
      )
      .rule(
        "mp-assistant-proposal",
        Style.column.gap(10.px).padding(14.px).rounded(12.px).bg(surface).border(1.px, brandBorder).minWidth(0.px)
      )
      .rule("mp-assistant-proposal-head", Style.column.gap(2.px))
      .rule(
        "mp-assistant-proposal-price",
        Style.row
          .justify(Justification.spaceBetween)
          .align(Alignment.end)
          .gap(10.px)
          .padding(10.px, 0.px, 0.px, 0.px)
          .borderTop(1.px, border)
      )
      .rule("mp-assistant-proposal-total", Style.fontSize(20.px).fontWeight(FontWeight.w800).color(ink))
      .rule(
        "mp-assistant-proposal-speed",
        Style
          .padding(3.px, 9.px)
          .rounded(999.px)
          .bg(brandSoft)
          .color(brandDark)
          .fontSize(12.px)
          .fontWeight(FontWeight.w700)
      )
      .rule("mp-assistant-apply", Style.width(100.pct))
      .rule("mp-assistant-compose", Style.row.gap(8.px).align(Alignment.center))
      .rule("mp-assistant-input", Style.flexGrow(1.0).minWidth(0.px))
      .rule("mp-assistant-send", Style.flexShrink(0.0).padding(10.px, 14.px))
      // ── Search Field with Leading Icon ─────────────────────────────────────
      .rule(
        "mp-search",
        Style
          .position(Position.relative)
          .row
          .align(Alignment.center)
          .width(100.pct)
          .minWidth(0.px)
      )
      .rule(
        "mp-search-icon",
        Style
          .position(Position.absolute)
          .left(12.px)
          .top(0.px)
          .bottom(0.px)
          .row
          .align(Alignment.center)
          .color(inkMuted)
      )
      .rule(
        "mp-search-input",
        Style.padding(10.px, 12.px, 10.px, 38.px)
      )
      // ── Product Card Anatomy ───────────────────────────────────────────────
      .rule(
        "mp-product-visual",
        Style.row
          .position(Position.relative)
          .align(Alignment.center)
          .justify(Justification.spaceBetween)
          .gap(12.px)
          .height(104.px)
          .padding(18.px, 20.px)
          .overflow(Overflow.hidden)
          .borderBottom(1.px, border)
      )
      .rule(
        "mp-product-visual-img",
        Style
          .height(176.px)
          .padding(0.px)
          .bg(surfaceAlt)
      )
      .rule(
        "mp-product-glyph",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(56.px)
          .height(56.px)
          .rounded(16.px)
          .bg(surface)
          .border(1.px, border)
          .shadow(0.px, 6.px, 16.px, (-6).px, shadowMedium)
      )
      .rule(
        "mp-product-body",
        Style.column
          .gap(10.px)
          .padding(16.px, 20.px, 20.px, 20.px)
          .flexGrow(1.0)
      )
      .rule(
        "mp-chip",
        Style
          .display(Display.inlineFlex)
          .align(Alignment.center)
          .gap(5.px)
          .padding(3.px, 9.px)
          .rounded(999.px)
          .bg(surfaceAlt)
          .color(inkSecondary)
          .border(1.px, border)
          .fontSize(12.px)
          .fontWeight(FontWeight.w600)
          .lineHeight(1.2)
          .whiteSpace(WhiteSpace.noWrap)
      )
      // ── Product Detail (e-shop layout) ─────────────────────────────────────
      .rule(
        "mp-pd-breadcrumb",
        Style.row.flexWrap(FlexWrap.wrap).align(Alignment.center).gap(8.px).fontSize(13.px)
      )
      .rule(
        "mp-pd-crumb",
        Style.row
          .align(Alignment.center)
          .gap(6.px)
          .padding(4.px, 8.px)
          .rounded(8.px)
          .bg(Color.transparent)
          .border(1.px, Color.transparent)
          .color(inkSecondary)
          .fontSize(13.px)
          .fontWeight(FontWeight.w600)
          .cursor(Cursor.pointer)
          .hover(Style.bg(surfaceHover).color(ink))
      )
      .rule(
        "mp-pd-top",
        Style.row.align(Alignment.start).gap(36.px).width(100.pct)
      )
      .rule(
        "mp-pd-gallery",
        Style.column
          .gap(12.px)
          .flexGrow(1.0)
          .flexShrink(1.0)
          .flexBasis(0.px)
          .minWidth(0.px)
          .position(Position.sticky)
          .top(82.px)
      )
      .rule(
        "mp-pd-media",
        Style.row
          .position(Position.relative)
          .align(Alignment.center)
          .justify(Justification.center)
          .width(100.pct)
          .height(460.px)
          .rounded(22.px)
          .overflow(Overflow.hidden)
          .bg(surfaceAlt)
          .border(1.px, border)
          .shadow(0.px, 18.px, 40.px, (-24).px, shadowMedium)
      )
      .rule(
        "mp-pd-buy",
        Style.column
          .gap(22.px)
          .flexGrow(1.0)
          .flexShrink(1.0)
          .flexBasis(0.px)
          .minWidth(0.px)
          .maxWidth(560.px)
      )
      .rule(
        "mp-pd-title",
        Style
          .margin(0.px)
          .fontSize(34.px)
          .fontWeight(FontWeight.w800)
          .letterSpacing((-0.6).px)
          .lineHeight(1.15)
          .color(ink)
      )
      .rule("mp-pd-preset-list", Style.column.gap(8.px))
      .rule(
        "mp-pd-preset",
        Style.row
          .align(Alignment.center)
          .gap(12.px)
          .width(100.pct)
          .padding(12.px, 14.px)
          .rounded(14.px)
          .bg(surface)
          .border(1.px, border)
          .color(ink)
          .textAlign(TextAlign.left)
          .cursor(Cursor.pointer)
          .transition(TransitionProperty.all, 140, Easing.easeOut)
          .hover(Style.borderColor(brandBorder).bg(surfaceAlt))
      )
      .rule(
        "mp-pd-preset-active",
        Style
          .bg(brandSoft)
          .borderColor(brand)
          .shadow(0.px, 0.px, 0.px, 3.px, focusRing)
          .hover(Style.bg(brandSoft).borderColor(brand))
      )
      .rule(
        "mp-pd-radio",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(18.px)
          .height(18.px)
          .flexShrink(0.0)
          .rounded(999.px)
          .border(2.px, borderStrong)
          .bg(surface)
      )
      .rule(Selector.cls("mp-pd-preset-active").descendant(Selector.cls("mp-pd-radio")), Style.borderColor(brand))
      .rule("mp-pd-radio-dot", Style.width(8.px).height(8.px).rounded(999.px).bg(brand))
      .rule(
        "mp-pd-price-box",
        Style.column
          .gap(10.px)
          .padding(18.px, 20.px)
          .rounded(16.px)
          .bg(surface)
          .border(1.px, border)
          .shadow(0.px, 1.px, 2.px, 0.px, shadowSubtle)
      )
      .rule(
        "mp-pd-price",
        Style.fontSize(26.px).fontWeight(FontWeight.w800).letterSpacing((-0.6).px).lineHeight(1.1).color(ink)
      )
      .rule("mp-pd-paths", Style.column.gap(10.px))
      .rule(
        "mp-pd-path",
        Style.row
          .align(Alignment.center)
          .gap(14.px)
          .width(100.pct)
          .padding(16.px, 18.px)
          .rounded(16.px)
          .border(1.px, Color.transparent)
          .color(Color.white)
          .textAlign(TextAlign.left)
          .textDecoration(TextDecoration.none)
          .cursor(Cursor.pointer)
          .transition(TransitionProperty.all, 160, Easing.easeOut)
          .active(Style.translate(0.px, 1.px))
      )
      .rule(
        "mp-pd-path-primary",
        Style
          .bg(brand)
          .shadow(0.px, 10.px, 24.px, (-10).px, Color.rgba(79, 70, 229, 0.55))
          .hover(
            Style
              .bg(brandHover)
              .shadow(0.px, 14.px, 30.px, (-10).px, Color.rgba(79, 70, 229, 0.7))
              .translate(0.px, (-1).px)
          )
      )
      .rule(
        "mp-pd-path-studio",
        Style
          .bgGradient(GradientDirection.toRight, (brandDeep, 0.pct), (violetStatic, 100.pct))
          .shadow(0.px, 10.px, 24.px, (-10).px, Color.rgba(124, 58, 237, 0.55))
          .hover(Style.shadow(0.px, 14.px, 30.px, (-10).px, Color.rgba(124, 58, 237, 0.75)).translate(0.px, (-1).px))
      )
      .rule(
        "mp-pd-path-icon",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(44.px)
          .height(44.px)
          .flexShrink(0.0)
          .rounded(12.px)
          .bg(Color.rgba(255, 255, 255, 0.18))
      )
      .rule("mp-pd-path-copy", Style.column.gap(3.px).flexGrow(1.0).minWidth(0.px))
      .rule("mp-pd-path-title", Style.fontSize(16.px).fontWeight(FontWeight.w700).lineHeight(1.25))
      .rule(
        "mp-pd-path-desc",
        Style.fontSize(13.px).fontWeight(FontWeight.w400).lineHeight(1.45).color(Color.rgba(255, 255, 255, 0.86))
      )
      .rule("mp-pd-path-arrow", Style.row.align(Alignment.center).flexShrink(0.0).opacity(0.85))
      .rule(
        "mp-pd-link",
        Style
          .bg(Color.transparent)
          .border(0.px, BorderStyle.none, Color.transparent)
          .padding(0.px)
          .fontSize(13.px)
          .fontWeight(FontWeight.w600)
          .color(brand)
          .cursor(Cursor.pointer)
          .textDecoration(TextDecoration.underline)
          .hover(Style.color(brandHover))
      )
      .rule("mp-pd-qty", Style.column.gap(8.px).padding(0.px, 0.px, 12.px, 0.px).borderBottom(1.px, border))
      .rule("mp-pd-qty-row", Style.row.flexWrap(FlexWrap.wrap).align(Alignment.center).gap(6.px))
      .rule("mp-pd-qty-input", Style.width(96.px).padding(6.px, 10.px).fontSize(13.px))
      .rule(
        "mp-pd-quick",
        Style.column
          .gap(14.px)
          .padding(18.px)
          .rounded(18.px)
          .bg(surfaceAlt)
          .border(1.px, border)
      )
      .rule(
        "mp-pd-trust",
        Style.row
          .flexWrap(FlexWrap.wrap)
          .gap(1.px)
          .rounded(16.px)
          .overflow(Overflow.hidden)
          .bg(border)
          .border(1.px, border)
      )
      .rule(
        "mp-pd-trust-item",
        Style.row
          .align(Alignment.center)
          .gap(12.px)
          .padding(16.px, 18.px)
          .bg(surface)
          .flexGrow(1.0)
          .flexBasis(220.px)
      )
      .rule(
        "mp-pd-trust-icon",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(38.px)
          .height(38.px)
          .flexShrink(0.0)
          .rounded(12.px)
          .bg(brandSoft)
          .color(brand)
      )
      .rule("mp-pd-details", Style.row.align(Alignment.start).gap(24.px).width(100.pct))
      .rule(
        "mp-pd-details-main",
        Style.column.gap(24.px).flexGrow(1.0).flexShrink(1.0).flexBasis(0.px).minWidth(0.px)
      )
      .rule("mp-pd-details-aside", Style.column.gap(24.px).width(360.px).flexShrink(0.0))
      .rule("mp-pd-compare", Style.row.flexWrap(FlexWrap.wrap).gap(14.px).align(Alignment.stretch))
      .rule(
        "mp-pd-compare-card",
        Style.column
          .gap(12.px)
          .padding(16.px, 18.px)
          .rounded(16.px)
          .bg(surface)
          .border(1.px, border)
          .flexGrow(1.0)
          .flexShrink(1.0)
          .flexBasis(240.px)
          .minWidth(0.px)
          .transition(TransitionProperty.all, 140, Easing.easeOut)
          .hover(Style.borderColor(brandBorder))
      )
      .rule("mp-pd-compare-card-active", Style.borderColor(brand).shadow(0.px, 0.px, 0.px, 3.px, focusRing))
      .rule(
        "mp-pd-spec-row",
        Style.row
          .justify(Justification.spaceBetween)
          .align(Alignment.start)
          .gap(16.px)
          .padding(10.px, 0.px)
          .borderBottom(1.px, border)
      )
      .rule(
        "mp-pd-step-num",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(24.px)
          .height(24.px)
          .flexShrink(0.0)
          .rounded(999.px)
          .bg(brandSoft)
          .color(brand)
          .fontSize(12.px)
          .fontWeight(FontWeight.w800)
      )
      // ── Design Studio promo band ───────────────────────────────────────────
      .rule(
        "mp-studio-promo",
        Style.row
          .align(Alignment.center)
          .gap(32.px)
          .width(100.pct)
          .padding(36.px, 40.px)
          .rounded(24.px)
          .overflow(Overflow.hidden)
          .color(Color.white)
          .bgGradient(
            GradientDirection.toBottomRight,
            (violetStatic, 0.pct),
            (brandStatic, 60.pct),
            (brandDeep, 100.pct)
          )
          .shadow(0.px, 18.px, 40.px, (-14).px, Color.rgba(124, 58, 237, 0.45))
      )
      .rule("mp-studio-copy", Style.column.gap(14.px).flexGrow(1.0).flexShrink(1.0).flexBasis(0.px).minWidth(0.px))
      .rule(
        "mp-studio-eyebrow",
        Style.row
          .align(Alignment.center)
          .alignSelf(Alignment.start)
          .gap(6.px)
          .padding(5.px, 12.px)
          .rounded(999.px)
          .bg(Color.rgba(255, 255, 255, 0.16))
          .border(1.px, Color.rgba(255, 255, 255, 0.24))
          .fontSize(12.px)
          .fontWeight(FontWeight.w700)
          .letterSpacing(0.4.px)
      )
      .rule(
        "mp-studio-title",
        Style
          .margin(0.px)
          .fontSize(28.px)
          .fontWeight(FontWeight.w800)
          .letterSpacing((-0.5).px)
          .lineHeight(1.2)
          .color(Color.white)
      )
      .rule(
        "mp-studio-feat-icon",
        Style.row
          .align(Alignment.center)
          .justify(Justification.center)
          .width(26.px)
          .height(26.px)
          .flexShrink(0.0)
          .rounded(8.px)
          .bg(Color.rgba(255, 255, 255, 0.16))
      )
      .rule(
        "mp-studio-cta",
        Style
          .bg(Color.white)
          .color(brandDeep)
          .padding(12.px, 20.px)
          .rounded(12.px)
          .fontWeight(FontWeight.w700)
          .shadow(0.px, 8.px, 20.px, (-6).px, Color.rgba(15, 23, 42, 0.35))
          .hover(Style.bg(Color.hex("#EEF2FF").getOrElse(Color.white)))
      )
      .rule("mp-studio-visual", Style.row.justify(Justification.center).flexShrink(0.0).width(380.px))
      .rule(
        "mp-studio-window",
        Style.column
          .width(100.pct)
          .rounded(16.px)
          .overflow(Overflow.hidden)
          .bg(Color.rgba(255, 255, 255, 0.10))
          .border(1.px, Color.rgba(255, 255, 255, 0.28))
          .shadow(0.px, 24.px, 48.px, (-16).px, Color.rgba(15, 23, 42, 0.55))
      )
      .rule(
        "mp-studio-window-bar",
        Style.row
          .gap(6.px)
          .padding(10.px, 12.px)
          .bg(Color.rgba(255, 255, 255, 0.12))
          .borderBottom(1.px, Color.rgba(255, 255, 255, 0.18))
      )
      .rule("mp-studio-window-body", Style.row.align(Alignment.stretch).height(210.px))
      .rule(
        "mp-studio-tools",
        Style.column
          .gap(10.px)
          .padding(12.px, 10.px)
          .borderRight(1.px, Color.rgba(255, 255, 255, 0.18))
          .color(Color.rgba(255, 255, 255, 0.9))
      )
      .rule(
        "mp-studio-canvas",
        Style.row.align(Alignment.center).justify(Justification.center).flexGrow(1.0).padding(18.px)
      )
      .rule(
        "mp-studio-card",
        Style.row
          .gap(12.px)
          .align(Alignment.center)
          .width(230.px)
          .height(132.px)
          .padding(14.px)
          .rounded(8.px)
          .bg(Color.white)
          .shadow(0.px, 14.px, 28.px, (-10).px, Color.rgba(15, 23, 42, 0.5))
      )
      .rule(
        "mp-studio-card-photo",
        Style
          .width(80.px)
          .height(100.px)
          .flexShrink(0.0)
          .rounded(6.px)
          .bgGradient(
            GradientDirection.toBottomRight,
            (Color.hex("#F472B6").getOrElse(Color.white), 0.pct),
            (Color.hex("#6366F1").getOrElse(Color.white), 100.pct)
          )
      )
      .rule("mp-studio-card-lines", Style.column.gap(8.px).flexGrow(1.0))
      // ── Section Header & Empty State ───────────────────────────────────────
      .rule(
        "mp-eyebrow",
        Style
          .fontSize(11.px)
          .fontWeight(FontWeight.w800)
          .letterSpacing(0.8.px)
          .textTransform(TextTransform.uppercase)
          .color(brand)
      )
      // Compact desktop (<= 1200px): header nav collapses to icon-only buttons
      .media(Stylesheet.MediaQuery.maxWidth(1200.px))(
        Stylesheet.rule("mp-nav-label", visuallyHidden)
      )
      // Tablet breakpoint (<= 960px)
      .media(Stylesheet.MediaQuery.maxWidth(960.px))(
        Stylesheet
          .rule("mp-desktop-nav", Style.displayNone)
          .rule("mp-hero-title", Style.fontSize(28.px))
          .rule("mp-pd-top", Style.column.gap(24.px))
          .rule("mp-pd-gallery", Style.width(100.pct).flexBasis(Length.Auto).position(Position.relative).top(0.px))
          .rule("mp-pd-buy", Style.width(100.pct).flexBasis(Length.Auto).maxWidth(100.pct))
          .rule("mp-pd-media", Style.height(360.px))
          .rule("mp-pd-details", Style.column)
          .rule("mp-pd-details-main", Style.width(100.pct).flexBasis(Length.Auto))
          .rule("mp-pd-details-aside", Style.width(100.pct))
          .rule("mp-studio-promo", Style.column.align(Alignment.stretch).padding(28.px, 24.px))
          .rule("mp-studio-visual", Style.width(100.pct))
          // Above the configurator's sticky price dock
          .rule("mp-assistant-launcher", Style.bottom(128.px).right(16.px))
          .rule("mp-assistant-window", Style.bottom(196.px).right(16.px).maxHeight(62.vh))
      )
      // Mobile breakpoint (<= 640px)
      .media(Stylesheet.MediaQuery.maxWidth(640.px))(
        Stylesheet
          .rule("mp-container", Style.padding(0.px, 14.px))
          .rule("mp-main", Style.padding(18.px, 14.px, 40.px, 14.px))
          .rule("mp-product-visual", Style.height(88.px))
          .rule("mp-product-visual-img", Style.height(148.px))
          // Phones: the cart rises from the bottom edge as a sheet (continuing the configurator's price dock)
          .rule("mp-cart-backdrop", Style.column.justify(Justification.end))
          .rule(
            "mp-drawer",
            Style
              .width(100.pct)
              .height(Length.Auto)
              .maxHeight(92.pct)
              .borderLeft(1.px, Color.transparent)
              .borderTop(1.px, border)
              .rounded(20.px, 20.px, 0.px, 0.px)
              .shadow(0.px, (-12).px, 40.px, 0.px, shadowStrong)
              .animation("mp-slide-up", 240, Easing.easeOut)
          )
          .rule(
            "mp-drawer-grabber",
            Style
              .display(Display.block)
              .width(40.px)
              .height(4.px)
              .rounded(999.px)
              .bg(borderStrong)
              .margin(10.px, Length.Auto, 2.px, Length.Auto)
              .flexShrink(0.0)
          )
          .rule("mp-drawer-header", Style.padding(10.px, 16.px, 12.px, 16.px))
          .rule("mp-drawer-body", Style.padding(14.px, 16.px))
          .rule("mp-drawer-footer", Style.padding(12.px, 16.px, 14.px, 16.px))
          .rule("mp-header-inner", Style.padding(10.px, 14.px).gap(8.px))
          .rule("mp-hero", Style.padding(28.px, 20.px).rounded(18.px))
          .rule("mp-hero-title", Style.fontSize(24.px))
          .rule("mp-pd-media", Style.height(260.px).rounded(16.px))
          .rule("mp-pd-title", Style.fontSize(26.px))
          .rule("mp-pd-price", Style.fontSize(24.px))
          .rule("mp-pd-path", Style.padding(14.px).gap(12.px))
          .rule("mp-pd-quick", Style.padding(14.px))
          .rule("mp-studio-promo", Style.padding(24.px, 18.px).rounded(18.px))
          .rule("mp-studio-title", Style.fontSize(22.px))
          .rule("mp-studio-visual", Style.displayNone)
          .rule("mp-card-product", Style.flexBasis(100.pct).maxWidth(100.pct))
          // Phones: the chat window becomes a full-screen sheet (over its launcher), the launcher a round button
          .rule(
            "mp-assistant-window",
            Style
              .top(0.px)
              .right(0.px)
              .bottom(0.px)
              .left(0.px)
              .width(100.pct)
              .maxWidth(100.pct)
              .height(100.pct)
              .maxHeight(100.pct)
              .rounded(0.px)
              .border(0.px, Color.transparent)
              .animation("mp-slide-up", 240, Easing.easeOut)
          )
          .rule("mp-assistant-launcher", Style.padding(14.px))
          .rule("mp-assistant-launcher-label", visuallyHidden)
      )

  /** Document-level CSS of these components (see `KitTheme.documentCss`). */
  val documentCss: String =
    """.mp-hero{position:relative;isolation:isolate}
      |.mp-hero::before{content:"";position:absolute;width:520px;height:520px;right:-140px;top:-220px;border-radius:50%;background:radial-gradient(closest-side,rgba(255,255,255,.22),rgba(255,255,255,0));z-index:-1;pointer-events:none}
      |.mp-hero::after{content:"";position:absolute;inset:0;background-image:radial-gradient(rgba(255,255,255,.14) 1px,transparent 1px);background-size:18px 18px;-webkit-mask-image:linear-gradient(to left,#000,transparent 70%);mask-image:linear-gradient(to left,#000,transparent 70%);z-index:-1;pointer-events:none}
      |.mp-product-visual:not(.mp-product-visual-img)::after{content:"";position:absolute;inset:0;background-image:radial-gradient(currentColor 1px,transparent 1px);background-size:14px 14px;opacity:.12;-webkit-mask-image:linear-gradient(to left,#000,transparent 75%);mask-image:linear-gradient(to left,#000,transparent 75%);pointer-events:none}
      |.mp-product-img{width:100%;height:100%;object-fit:cover;display:block}
      |.mp-pd-bullets,.mp-pd-facts,.mp-pd-steps,.mp-studio-feats{list-style:none;margin:0;padding:0;display:flex;flex-direction:column}
      |.mp-pd-facts{gap:7px;flex-grow:1}.mp-pd-facts li{display:flex;flex-direction:row;align-items:flex-start;gap:8px;font-size:13px;line-height:1.4;color:var(--mp-ink-secondary)}
      |.mp-pd-steps{gap:12px}.mp-pd-steps li{display:flex;flex-direction:row;align-items:flex-start;gap:12px}
      |.mp-studio-feats{flex-direction:row;flex-wrap:wrap;gap:10px 18px}.mp-studio-feats li{display:flex;flex-direction:row;align-items:center;gap:8px;font-size:14px;font-weight:600;color:#fff}
      |.mp-pd-spec-row:last-child{border-bottom:0}
      |.mp-pd-media-glyph::after{content:"";position:absolute;inset:0;background-image:radial-gradient(currentColor 1px,transparent 1px);background-size:16px 16px;opacity:.14;pointer-events:none}
      |.mp-studio-promo{position:relative;isolation:isolate}
      |.mp-studio-promo::after{content:"";position:absolute;inset:0;background-image:radial-gradient(rgba(255,255,255,.14) 1px,transparent 1px);background-size:18px 18px;-webkit-mask-image:linear-gradient(to right,#000,transparent 65%);mask-image:linear-gradient(to right,#000,transparent 65%);z-index:-1;pointer-events:none}
      |.mp-studio-window-bar span{width:9px;height:9px;border-radius:50%;background:rgba(255,255,255,.45)}
      |.mp-studio-tools span{display:flex;align-items:center;justify-content:center;width:28px;height:28px;border-radius:8px;background:rgba(255,255,255,.12)}.mp-studio-tools span:first-child{background:#fff;color:#4F46E5}
      |.mp-studio-card{outline:1px dashed rgba(236,72,153,.7);outline-offset:6px}
      |.mp-studio-card-lines span{display:block;height:8px;border-radius:4px;background:#E2E8F0}.mp-studio-card-lines span:first-child{height:12px;width:85%;background:#312E81}.mp-studio-card-lines span:nth-child(2){width:65%}.mp-studio-card-lines span:nth-child(3){width:45%;background:#C4B5FD}
      |.mp-drawer-footer{padding-bottom:calc(16px + env(safe-area-inset-bottom))}
      |@media (max-width:640px){.mp-assistant-footer{padding-bottom:calc(10px + env(safe-area-inset-bottom))}}
      |.mp-assistant-proposal-specs{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:3px;font-size:13px;line-height:1.4;color:var(--mp-ink-secondary)}
      |.mp-assistant-typing span{width:7px;height:7px;border-radius:50%;background:var(--mp-ink-muted);animation:mp-assistant-dot 1.2s ease-in-out infinite}
      |.mp-assistant-typing span:nth-child(2){animation-delay:.15s}.mp-assistant-typing span:nth-child(3){animation-delay:.3s}
      |@keyframes mp-assistant-dot{0%,80%,100%{opacity:.3;transform:translateY(0)}40%{opacity:1;transform:translateY(-3px)}}
      |""".stripMargin

  /** Everything the storefront page renders: `<body>` reset, kit, shared widgets, configurator and storefront. */
  val pageStylesheet: Stylesheet =
    KitTheme.bodyStylesheet ++ KitTheme.stylesheet ++ SharedTheme.stylesheet ++ ConfiguratorTheme.stylesheet ++ stylesheet

  /** Document-level CSS of the storefront page (kit + shared + configurator + storefront). */
  val pageDocumentCss: String =
    KitTheme.documentCss + SharedTheme.documentCss + ConfiguratorTheme.documentCss + documentCss
