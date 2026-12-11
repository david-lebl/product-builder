package mpbuilder.ui.calculator

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import kyo.Style.*
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.configurator.ConfiguratorTheme
import mpbuilder.ui.shared.theme.SharedTheme

/** Stylesheet of the embeddable calculator widget (`mp-calc-root` card) and the full sheet the widget injects. */
object CalculatorTheme:

  import KitTheme.Palette.*

  val stylesheet: Stylesheet =
    Stylesheet
      .rule(
        "mp-calc-root",
        Style.column
          .bg(canvas)
          .color(ink)
          .fontFamily(fontStack)
          .fontSize(15.px)
          .lineHeight(1.5)
          .rounded(16.px)
          .border(1.px, border)
          .padding(20.px)
          .gap(20.px)
      )
      // Mobile breakpoint (<= 640px)
      .media(Stylesheet.MediaQuery.maxWidth(640.px))(
        Stylesheet
          .rule("mp-calc-root", Style.padding(12.px).rounded(12.px))
      )

  /** Everything the widget renders (kit, shared widgets, configurator, calculator); no `<body>` reset, no document CSS. */
  val widgetStylesheet: Stylesheet =
    KitTheme.stylesheet ++ SharedTheme.stylesheet ++ ConfiguratorTheme.stylesheet ++ stylesheet
