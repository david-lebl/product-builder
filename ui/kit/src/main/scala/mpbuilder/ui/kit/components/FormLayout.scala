package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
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

  /** Fields side by side, below each other where they do not fit. Use [[cell]] for fields of different width. */
  def row(fields: UI*): UI = div.cssClass("mp-form-row")(UI.fragment(fields*))

  /** A field in a [[row]] that takes `weight` times the space of the others. */
  def cell(weight: Int)(field: UI): UI =
    div.cssClass("mp-form-cell").style(_.flexGrow(weight.toDouble).flexBasis((weight * 110).px))(field)

  /** A part of a long form with a title. */
  def section(title: Prop[String], note: Prop[String] = "")(fields: UI*): UI =
    UI.section.cssClass("mp-form-section")(
      h3.cssClass("mp-form-section-title")(title.asSignal),
      UI.when(note.asSignal.map(_.nonEmpty))(p(note.asSignal).cssClass("mp-form-section-note")),
      UI.fragment(fields*)
    )

  /** The buttons at the end of a form, the main one first. */
  def actions(buttons: UI*): UI = div.cssClass("mp-form-actions")(UI.fragment(buttons*))
