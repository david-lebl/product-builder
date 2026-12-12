package mpbuilder.ui.calculator

import mpbuilder.ui.configurator.ConfiguratorTheme
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.shared.theme.SharedTheme

/** CSS of the embeddable calculator widget (`mp-calc-root` card) and the full CSS the widget injects. */
object CalculatorTheme:

  val css: String =
    """.mp-calc-root { flex-direction: column; background-color: var(--mp-canvas); color: var(--mp-ink); font-family: "Inter", "InterVariable", ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif; font-size: 15px; line-height: 1.5; border-radius: 16px; border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); padding: 20px; gap: 20px; }
      |@media (max-width: 640px) {
      |.mp-calc-root { padding: 12px; border-radius: 12px; }
      |}
      |""".stripMargin

  /** Everything the widget renders (kit, shared widgets, configurator, calculator); no `<body>` reset, no document CSS. */
  val widgetCss: String =
    KitTheme.css + "\n" + SharedTheme.css + "\n" + ConfiguratorTheme.css + "\n" + css
