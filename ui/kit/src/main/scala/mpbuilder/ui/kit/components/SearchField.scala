package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n

/** Search box: icon, clear button, and Escape clears. The label is for screen readers only; show an example of what can
  * be searched as `placeholder`. A search that does not follow the typing runs with `onEnter.run(…)`.
  *
  * {{{
  * SearchField(FieldPort.over("order-search", state.query), t("orders-search"))(_.placeholder := "ORD-2026…", _.small)
  * }}}
  */
object SearchField:

  final case class Options private[SearchField] (
      private[SearchField] val field: FieldConfig = FieldConfig()
  ) extends FieldOptions[Options]:
    protected def withField(change: FieldConfig => FieldConfig): Options = copy(field = change(field))

  def apply(port: FieldPort[String], label: Live[String])(mods: KitMod[Options]*)(using AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options().hideLabel.compact.icon := Icon.Search, mods)
    val name       = label.signal
    FieldChrome.shell(
      port,
      name,
      o.field,
      control = input(
        typ  := "text",
        role := "searchbox",
        FieldChrome.control(port, name, o.field),
        FieldChrome.text(port, o.field),
        // A dialog around it closes on Escape only once the box is empty.
        onKeyDown
          .filter(e => e.key == "Escape" && !isComposing(e) && port.raw.peek().nonEmpty)
          .compose(_.filterWith(FieldChrome.editable(o.field))) --> { e =>
          e.stopPropagation()
          port.edit("")
        },
        extra
      ),
      trailing = FieldChrome.clearButton(port, name, o.field)
    )
end SearchField
