package kyo.mpkit

import kyo.*

/** The kit's only access to kyo-ui internals: `jsProp` (`private[kyo]` in 1.0.0-RC7) sets a DOM property on the rendered
  * element. The kit needs it for what kyo-ui has no API for: `type="button"`, `autocomplete`, and the `checked` state of
  * a focused checkbox.
  *
  * Property names are lower-cased by the browser, so only all-lower-case properties work (`autocomplete`, `name`,
  * `type`, `checked`; not `maxLength` or `inputMode`). An empty value means `false` for boolean properties.
  *
  * A Kyo upgrade may break this file; `scripts/kit-browser-check.scala` covers what it does in a real browser.
  */
extension (e: UI.Ast.Element) private[mpkit] def rawProp(name: String, value: String): e.Self = e.jsProp(name, value)

extension [E <: UI.Ast.Element { type Self = E }](e: E)

  /** Sets the DOM property `name` (all lower case) of the rendered element. */
  def domProp(name: String, value: String): E = e.rawProp(name, value)

extension (b: UI.Ast.Button)

  /** A button that never submits its form. Every kyo-ui button is `type="submit"`, so without this Enter in a form
    * clicks the form's FIRST button, whatever it does. kyo-ui also runs the form's `onSubmit` for a click on ANY button
    * inside it, whatever its type, so the click must not reach the form either.
    */
  def notSubmit: UI.Ast.Button = b.rawProp("type", "button").stopPropagation(true)
