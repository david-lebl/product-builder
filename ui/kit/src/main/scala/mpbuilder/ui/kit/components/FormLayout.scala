package mpbuilder.ui.kit.components

import kyo.*
import mpbuilder.ui.kit.dom.KitDom

/** The structure of a form around its fields. */
object FormLayout:

  /** A `<form>`: Enter in a field and its submit button run `onSubmit`. The browser's own validation messages are off,
    * because the fields show theirs. Use it instead of `UI.form`, whose `onSubmit` misses buttons that re-render.
    */
  def form(onSubmit: => Unit < Async)(content: UI*): UI =
    EventRoot {
      KitDom.silenceNativeValidation()
      UI.form.cssClass("mp-form").onSubmit(onSubmit)(UI.fragment(content*))
    }
