import type { Language } from '@mpb/shared'
import type { StorefrontFacade } from '@mpb/storefront-api'
import { render } from 'solid-js/web'
import { type CalculatorOptions, parseConfig, stringOption } from './calculator-config.ts'
import { CalculatorState } from './calculator-state.ts'
import { CalculatorView } from './calculator-view.tsx'
import { calculatorI18n } from './i18n/index.ts'
import { CalculatorTheme } from './theme.ts'

/** What the widget's script assigns to `window.MPCalculator`. */
export type CalculatorWidget = { mount: (selector: string, options?: CalculatorOptions) => void }

declare global {
  interface Window {
    MPCalculator?: CalculatorWidget
  }
}

let stylesheetInjected = false

/** One stylesheet per page, however many calculators it embeds. */
function injectStylesheet(): void {
  if (stylesheetInjected) return
  stylesheetInjected = true
  const style = document.createElement('style')
  style.textContent = CalculatorTheme.widgetCss
  document.head.appendChild(style)
}

/** The clipboard is missing on insecure pages and may refuse: the summary stays selectable in the dialog. */
async function copyToClipboard(text: string): Promise<void> {
  try {
    await (navigator.clipboard as Clipboard | undefined)?.writeText(text)
  } catch (e) {
    console.warn('MPCalculator could not copy:', e)
  }
}

function openMailto(to: string, subject: string, body: string): void {
  window.location.href = `mailto:${to}?subject=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`
}

const bootFailure: Record<Language, string> = {
  Cs: 'Cenovou kalkulačku se nepodařilo načíst. Zkuste prosím stránku načíst znovu.',
  En: 'The price calculator could not be loaded. Please reload the page to try again.',
}

function showBootFailure(selector: string, lang: Language, failure: unknown): void {
  console.error('MPCalculator failed to start:', failure)
  const message = document.createElement('p')
  message.setAttribute('role', 'alert')
  message.textContent = bootFailure[lang]
  document.querySelector(selector)?.replaceChildren(message)
}

/** Mounts the embeddable price calculator into a host page: the body of `MPCalculator.mount(selector, options)`. The
 * web app decides what it prices against (HTTP or the in-memory showcase).
 *
 * Options (all optional): `lang` (`"en"` | `"cs"`), `currency` (`"CZK"` | `"EUR"`), `category` (a `CategoryId`) and
 * `orderEmail`. Widgets may read further options themselves (`apiBaseUrl`, see `stringOption`).
 */
export const CalculatorBoot = {
  stringOption,
  parseConfig,

  /** Starts the calculator in the element matching `selector`; resolves once it is shown. A failed boot (the API is
   * unreachable, …) replaces the host's placeholder with a plain message instead of leaving a spinner forever.
   */
  mount: async (
    selector: string,
    options: CalculatorOptions,
    client: () => StorefrontFacade | Promise<StorefrontFacade>,
  ): Promise<void> => {
    const config = parseConfig(options)
    try {
      const target = document.querySelector(selector)
      if (!target) throw new Error(`No element matches '${selector}'`)
      const state = await CalculatorState.init(await client(), calculatorI18n(config.initialLanguage), config)
      injectStylesheet()
      target.replaceChildren()
      render(() => <CalculatorView state={state} onCopyText={copyToClipboard} onOpenMailto={openMailto} />, target)
    } catch (e) {
      showBootFailure(selector, config.initialLanguage, e)
    }
  },
}
