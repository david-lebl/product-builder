package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.mapDistinct
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** Search box: icon, clear button, and Escape clears. The label is for screen readers only; show an example of what can
  * be searched as `placeholder`.
  *
  * {{{
  * SearchField(FieldPort.over("order-search", state.query), t("orders-search")).placeholder("ORD-2026…").small.ui
  * }}}
  */
final case class SearchField private (
    port: FieldPort[String],
    options: FieldOptions,
    enterAction: Unit < Async
) extends FieldBuilder[SearchField]:

  protected def withOptions(change: FieldOptions => FieldOptions): SearchField = copy(options = change(options))

  /** Runs on Enter, for searches that do not follow the typing. */
  def onEnter(action: => Unit < Async): SearchField = copy(enterAction = Sync.defer(action))

  def ui(using AppI18n[?]): UI =
    FieldChrome.shell(port, options, control, FieldChrome.clearButton(port, options))

  /** Without label and messages, for a field that has its own. */
  private[components] def bare(using AppI18n[?]): UI =
    FieldChrome.box(options, control, FieldChrome.clearButton(port, options))

  private def control: UI =
    FieldChrome.control(port, options) { s =>
      val e = input.value(s.value).placeholder(s.placeholder).disabled(s.disabled).readOnly(s.readOnly)
      FieldChrome.onKeys(
        FieldChrome.wire(e.onInput(port.edit), port, options, s).role("searchbox").onBlur(port.blur)
      ) {
        // Not `if s.value.nonEmpty`: that is the rendered value, which may be older than the typed one.
        case Keyboard.Escape if !s.readOnly => port.edit("")
        case Keyboard.Enter                 => enterAction
      }
    }
end SearchField

object SearchField:
  def apply(port: FieldPort[String], label: Prop[String]): SearchField =
    new SearchField(port, FieldOptions(label), Kyo.unit).hideLabel.compact.icon(Icon.Search)
