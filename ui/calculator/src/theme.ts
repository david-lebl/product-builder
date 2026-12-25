import { ConfiguratorTheme } from '@mpb/ui-configurator'
import { KitTheme } from '@mpb/ui-kit'
import { SharedTheme } from '@mpb/ui-shared'

const css = `.mp-calc-root { flex-direction: column; background-color: var(--mp-canvas); color: var(--mp-ink); font-family: "Inter", "InterVariable", ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif; font-size: 15px; line-height: 1.5; border-radius: 16px; border-width: 1px; border-style: solid; border-color: var(--mp-border) var(--mp-border) var(--mp-border) var(--mp-border); padding: 20px; gap: 20px; }
@media (max-width: 640px) {
.mp-calc-root { padding: 12px; border-radius: 12px; }
}
`

/** Everything the widget renders (kit, shared widgets, configurator, calculator); no `<body>` reset, no document CSS. */
const widgetCss = [KitTheme.css, SharedTheme.css, ConfiguratorTheme.css, css].join('\n')

/** CSS of the embeddable calculator widget (`mp-calc-root` card) and the full CSS the widget injects. */
export const CalculatorTheme = { css, widgetCss }
