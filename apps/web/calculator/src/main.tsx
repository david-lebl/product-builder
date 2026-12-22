import { CalculatorBoot } from '@mpb/ui-calculator'
import { ApiBase, HttpClients } from '@mpb/ui-http-client'

/** Production embeddable price calculator: prices live against the API over HTTP.
 *
 * ```js
 * MPCalculator.mount("#calculator-root", {
 *   lang: "cs",                                  // "en" | "cs" (optional)
 *   currency: "CZK",                             // "CZK" | "EUR" (optional)
 *   category: "cat-business-cards",              // optional CategoryId
 *   orderEmail: "orders@printshop.example",      // optional
 *   apiBaseUrl: "https://shop.printshop.example" // optional: defaults to `window.__API_BASE_URL__`, then the page origin
 * })
 * ```
 */
window.MPCalculator = {
  mount: (selector, options) => {
    const base = CalculatorBoot.stringOption(options, 'apiBaseUrl') ?? ApiBase.fromPage()
    void CalculatorBoot.mount(selector, options, () => HttpClients.storefront(base))
  },
}
