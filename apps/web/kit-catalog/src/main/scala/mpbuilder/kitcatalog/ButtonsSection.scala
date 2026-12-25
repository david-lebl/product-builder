package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.{Button, ButtonGroup, FieldSize}
import mpbuilder.ui.kit.reactive.*
import zio.*

object ButtonsSection extends CatalogSection:

  val id   = "buttons"
  val icon = Icon.Zap

  def demos(using I18n): Seq[HtmlElement] =
    Seq(variants, icons, loading, disabled, tooltip, count, group)

  private def variants(using i18n: I18n): HtmlElement =
    Demo(
      "buttons-variants",
      """Button("Primary", action).primary
        |Button("Secondary", action)          // the default
        |Button("Ghost", action).ghost.small
        |Button("Danger", action).danger.large
        |Button("Success", action).success.fullWidth""",
      None,
      Some("buttons-variants-note")
    )(
      div(
        cls := "kc-stack",
        Button.Variant.values.toSeq.map { variant =>
          Demo.row(
            FieldSize.values.toSeq.map(size => Button(variant.toString, ZIO.unit).variant(variant).size(size).ui)
          )
        }
      )
    )

  private def icons(using i18n: I18n): HtmlElement =
    val last = VarRef("")
    Demo(
      "buttons-icons",
      """Button("Checkout", action).primary.icon(Icon.ArrowRight)
        |Button("Download", action).icon(Icon.Download).iconEnd(Icon.ChevronDown)
        |Button.icon(Icon.Trash, i18n.t("remove"), action).small   // aria-label is required""",
      Some(last.signal.map(v => s"clicked=\"$v\"")),
      None
    )(
      Demo.row(
        Button(i18n.t("btn-checkout"), last.set("checkout")).primary.iconEnd(Icon.ArrowRight).ui,
        Button(i18n.t("btn-download"), last.set("download")).icon(Icon.Download).ui,
        Button.icon(Icon.Trash, i18n.t("btn-remove"), last.set("trash")).ui,
        Button.icon(Icon.Pencil, i18n.t("btn-edit"), last.set("edit")).small.ui,
        Button.icon(Icon.Plus, i18n.t("btn-add"), last.set("add")).primary.ui,
        Button.icon(Icon.Trash, i18n.t("btn-remove"), last.set("danger")).danger.ui
      )
    )

  private def loading(using i18n: I18n): HtmlElement =
    val busy = VarRef(false)
    Demo(
      "buttons-loading",
      """val busy = VarRef(false)
        |Button("Save", busy.set(true) *> ZIO.sleep(1500.millis) *> busy.set(false))
        |  .primary.loading(busy.signal)   // spinner, aria-busy, clicks ignored""",
      Some(busy.signal.map(b => s"busy=$b")),
      Some("buttons-loading-note")
    )(
      Demo.row(
        Button(i18n.t("btn-save"), busy.set(true) *> ZIO.sleep(1500.millis) *> busy.set(false)).primary
          .loading(busy.signal)
          .ui,
        Button(i18n.t("btn-save"), ZIO.unit).icon(Icon.Check).loading(busy.signal).ui,
        Button(i18n.t("btn-toggle"), busy.update(!_)).ghost.ui
      )
    )

  private def disabled(using i18n: I18n): HtmlElement =
    val off = VarRef(true)
    Demo(
      "buttons-disabled",
      """Button("Delete", action).danger.disabled()
        |Button("Send", action).primary.disabled(off.signal)""",
      Some(off.signal.map(v => s"disabled=$v")),
      None
    )(
      Demo.row(
        Button(i18n.t("btn-delete"), ZIO.unit).danger.disabled().ui,
        Button(i18n.t("btn-send"), ZIO.unit).primary.icon(Icon.ArrowRight).disabled(off.signal).ui,
        Button(i18n.t("btn-toggle"), off.update(!_)).ghost.ui
      )
    )

  private def tooltip(using i18n: I18n): HtmlElement =
    val clicks = VarRef(0)
    Demo(
      "buttons-tooltip",
      """Button.icon(Icon.Copy, "Copy", copy)
        |  .tooltip(i18n.t("copied-times", Map("count" -> clicks.signal.map(_.toString))))""",
      Some(clicks.signal.map(n => s"clicks=$n")),
      Some("buttons-tooltip-note")
    )(
      Demo.row(
        Button
          .icon(Icon.Copy, i18n.t("btn-copy"), clicks.update(_ + 1))
          .tooltip(i18n.t("btn-tip-clicks", Map("count" -> clicks.signal.map(_.toString))))
          .ui,
        Button(i18n.t("btn-help"), ZIO.unit).icon(Icon.HelpCircle).tooltip(i18n.t("btn-tip-static")).ui
      )
    )

  private def count(using i18n: I18n): HtmlElement =
    val cart = VarRef(2)
    Demo(
      "buttons-count",
      """val cart = VarRef(2)
        |Button("Cart", cart.update(_ + 1)).primary.icon(Icon.Cart).count(cart.signal)
        |Button.icon(Icon.Cart, "Cart", action).count(cart.signal)   // 100+ shows 99+""",
      Some(cart.signal.map(n => s"count=$n")),
      None
    )(
      Demo.row(
        Button(i18n.t("btn-cart"), cart.update(_ + 1)).primary.icon(Icon.Cart).count(cart.signal).ui,
        Button.icon(Icon.Cart, i18n.t("btn-cart"), cart.update(_ + 1)).count(cart.signal).ui,
        Button(i18n.t("btn-more"), cart.update(_ + 40)).ghost.ui,
        Button(i18n.t("btn-reset"), cart.set(0)).ghost.ui
      )
    )

  private def group(using i18n: I18n): HtmlElement =
    val picked                      = VarRef("week")
    def option(key: String): Button = Button(i18n.t(s"range-$key"), picked.set(key)).ghost
    Demo(
      "buttons-group",
      """ButtonGroup(i18n.t("range"))(
        |  Button("Day", pick("day")), Button("Week", pick("week")), Button("Month", pick("month"))
        |)""",
      Some(picked.signal.map(v => s"picked=$v")),
      None
    )(
      ButtonGroup(i18n.t("btn-range"))(option("day"), option("week"), option("month"))
    )
