import { createShowcaseRuntime } from '@mpb/showcase'
import { CalculatorBoot } from '@mpb/ui-calculator'

/** Static-demo price calculator (GitHub Pages `/calculator/`): prices in the browser against the in-memory showcase.
 * Same JS API as the production widget, minus `apiBaseUrl`:
 *
 * ```js
 * MPCalculator.mount("#calculator-root", { lang: "cs", currency: "CZK", category: "cat-business-cards", orderEmail: "…" })
 * ```
 */
window.MPCalculator = {
  mount: (selector, options) =>
    void CalculatorBoot.mount(selector, options, async () => (await createShowcaseRuntime()).storefront),
}
