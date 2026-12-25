import { idle } from '@mpb/ui-kit'
import type { JSX } from 'solid-js'
import { render } from 'solid-js/web'
import { afterEach } from 'vitest'

export { idle }

type Field = HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement

/** A mounted view: its container and helpers to read and drive it. Driving helpers wait until the programs their
 * handlers started (`run`) are done; loads are awaited with the state's own `settled()`.
 */
export type Page = {
  readonly container: HTMLElement
  /** The rendered markup with the current values of form fields written into it (`value` / `checked` / `selected`
   * attributes, `<textarea>` text), so assertions see what the user sees.
   */
  readonly html: string
  readonly text: string
  all(selector: string): HTMLElement[]
  find(selector: string): HTMLElement | undefined
  /** The first match; throws with the page's markup when there is none. */
  get(selector: string): HTMLElement
  click(selector: string): Promise<void>
  /** Clicks the first element matching `selector` whose text contains `label`. */
  clickText(selector: string, label: string): Promise<void>
  /** Types `value` into a field (an `input` event, then `change`); picks an option of a `<select>`. */
  fill(selector: string, value: string): Promise<void>
  /** Presses `key` (`'Enter'`, `'ArrowDown'`, …) on an element. */
  press(selector: string, key: string): Promise<void>
  unmount(): void
}

const FIELDS = 'input, textarea, select, option'

function htmlOf(container: HTMLElement): string {
  const copy = container.cloneNode(true) as HTMLElement
  const clones = copy.querySelectorAll(FIELDS)
  container.querySelectorAll(FIELDS).forEach((field, i) => {
    const clone = clones[i]!
    if (field instanceof HTMLTextAreaElement) clone.textContent = field.value
    else if (field instanceof HTMLInputElement) {
      clone.setAttribute('value', field.value)
      clone.toggleAttribute('checked', field.checked)
    } else if (field instanceof HTMLOptionElement) clone.toggleAttribute('selected', field.selected)
  })
  return copy.innerHTML
}

/** There is no server behind the test page, so frames never navigate: they keep their URL in `data-test-src`, where
 * assertions find it.
 */
function keepFramesOffline(): void {
  const proto = HTMLIFrameElement.prototype
  const original = Element.prototype.setAttribute
  proto.setAttribute = function (name, value) {
    original.call(this, name === 'src' ? 'data-test-src' : name, value)
  }
  Object.defineProperty(proto, 'src', {
    configurable: true,
    get(this: HTMLIFrameElement) {
      return this.getAttribute('data-test-src') ?? ''
    },
    set(this: HTMLIFrameElement, value: string) {
      this.setAttribute('src', value)
    },
  })
}
keepFramesOffline()

const mounted = new Set<() => void>()

/** Unmounts every page still mounted; runs after each test by itself. */
export function cleanup(): void {
  for (const unmount of [...mounted]) unmount()
}
afterEach(cleanup)

/** Mounts `view` into a fresh container attached to the document:
 *
 * ```ts
 * const page = mount(() => <StorefrontApp state={state} />)
 * await page.click('button.mp-cart-btn')
 * await state.settled()
 * expect(page.html).toContain('mp-drawer')
 * ```
 */
export function mount(view: () => JSX.Element): Page {
  const container = document.body.appendChild(document.createElement('div'))
  const dispose = render(view, container)
  const unmount = () => {
    if (!mounted.delete(unmount)) return
    dispose()
    container.remove()
  }
  mounted.add(unmount)

  const all = (selector: string) => [...container.querySelectorAll<HTMLElement>(selector)]
  const fail = (what: string): never => {
    throw new Error(`${what} in:\n${htmlOf(container)}`)
  }
  const get = (selector: string) => all(selector)[0] ?? fail(`no element matches ${selector}`)
  return {
    container,
    get html() {
      return htmlOf(container)
    },
    get text() {
      return container.textContent ?? ''
    },
    all,
    find: selector => all(selector)[0],
    get,
    async click(selector) {
      get(selector).click()
      await idle()
    },
    async clickText(selector, label) {
      const element = all(selector).find(el => el.textContent?.includes(label))
      ;(element ?? fail(`no ${selector} with text '${label}'`)).click()
      await idle()
    },
    async fill(selector, value) {
      const field = get(selector) as Field
      field.value = value
      field.dispatchEvent(new Event('input', { bubbles: true }))
      field.dispatchEvent(new Event('change', { bubbles: true }))
      await idle()
    },
    async press(selector, key) {
      get(selector).dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }))
      await idle()
    },
    unmount,
  }
}

/** The markup of `view`, rendered once (mounted, read, unmounted). */
export function renderHtml(view: () => JSX.Element): string {
  const page = mount(view)
  try {
    return page.html
  } finally {
    page.unmount()
  }
}
