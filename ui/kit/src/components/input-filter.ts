import type { JSX } from 'solid-js'

/** Characters a text input accepts: a keystroke (or paste) adding anything else is dropped before it lands. Numeric
 * fields use text inputs with a filter rather than `<input type="number">`, so the caret stays where the user typed.
 */
export type InputFilter = {
  /** Whether `next` (the value the edit would produce) is acceptable. */
  accepts(next: string): boolean
  /** The `inputmode` hint for on-screen keyboards. */
  inputMode: 'numeric' | 'decimal' | 'text'
  /** Spread on an `<input>` to enforce the filter: `<input {...InputFilter.Digits.props} />`. */
  props: Pick<JSX.InputHTMLAttributes<HTMLInputElement>, 'inputmode' | 'onBeforeInput'>
}

const filter = (inputMode: InputFilter['inputMode'], accepts: (next: string) => boolean): InputFilter => ({
  accepts,
  inputMode,
  props: {
    inputmode: inputMode,
    onBeforeInput: ev => {
      if (ev.data === null || ev.data === undefined) return
      const { value, selectionStart, selectionEnd } = ev.currentTarget
      const next = value.slice(0, selectionStart ?? value.length) + ev.data + value.slice(selectionEnd ?? value.length)
      if (!accepts(next)) ev.preventDefault()
    },
  },
})

export const InputFilter = {
  /** `0-9` only. */
  Digits: filter('numeric', next => /^\d*$/.test(next)),
  /** Digits plus at most one `.` or `,` decimal separator. */
  Decimal: filter('decimal', next => /^\d*[.,]?\d*$/.test(next)),
  /** An explicit set of characters. */
  Allowed: (chars: string): InputFilter => filter('text', next => [...next].every(c => chars.includes(c))),
}
