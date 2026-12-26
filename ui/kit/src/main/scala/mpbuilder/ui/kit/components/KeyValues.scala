package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*

/** One line of [[KeyValues]]. */
final case class KeyValue private (label: Prop[String], value: UI, valueTone: Tone, isStrong: Boolean)
    extends ToneBuilder[KeyValue]:
  def tone(value: Tone): KeyValue = copy(valueTone = value)

  /** For the total of a list of amounts. */
  def strong: KeyValue = copy(isStrong = true)

object KeyValue:
  def apply(label: Prop[String], value: UI): KeyValue = new KeyValue(label, value, Tone.Neutral, isStrong = false)

/** Labels with their values, for facts that are read and not edited.
  *
  * {{{
  * KeyValues(KeyValue(t("iban"), iban), KeyValue(t("amount"), "1 290 Kč").strong).ui
  * KeyValues(...).columns.ui
  * }}}
  *
  * By default each line has the label at the left and the value at the right, as in a bill.
  */
final case class KeyValues private (items: Seq[KeyValue], form: String):
  /** Lines between the items. */
  def lined: KeyValues = copy(form = "lined")

  /** The label above its value, for longer values. */
  def stacked: KeyValues = copy(form = "stacked")

  /** [[stacked]] and next to each other where they fit. */
  def columns: KeyValues = copy(form = "columns")

  def ui: UI =
    ul.cssClass(s"mp-kv mp-kv-$form")(
      items.map(item =>
        li.cssClass(if item.isStrong then "mp-kv-item mp-kv-strong" else "mp-kv-item")(
          span.cssClass("mp-kv-label")(item.label.asText),
          span.cssClass(s"mp-kv-value mp-kv-value-${item.valueTone.css}")(item.value)
        )
      )*
    )

object KeyValues:
  def apply(items: KeyValue*): KeyValues = new KeyValues(items, "rows")
