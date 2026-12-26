package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*

/** Names with their values (`<dl>`), for data that is only read.
  *
  * {{{
  * Facts(_.columns := 2)(
  *   Fact(t("email"))(customer.email),
  *   Fact(t("status"))(Badge(t("active"))(_.tone := Tone.Success))
  * )
  * }}}
  */
object Facts:

  final case class Options private[Facts] (
      private[Facts] val columnCount: Int = 1,
      private[Facts] val isInline: Boolean = false
  ):
    /** At most so many next to each other, fewer where they do not fit. */
    def columns: Setting[Int, Options] = Setting(v => copy(columnCount = v))

    /** The value at the end of the name's line, e.g. for the sums of an order. */
    def inline: Options = copy(isInline = true)
  end Options

  def apply(mods: KitMod[Options]*)(facts: UI*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    dl(
      cls       := "mp-facts",
      cls       := (if o.isInline then "mp-facts-inline" else ""),
      styleAttr := s"--cols: ${o.columnCount}",
      facts,
      extra
    )

/** One row of [[Facts]]. */
object Fact:
  def apply(name: Live[String])(value: UI*): HtmlElement =
    div(cls := "mp-fact", dt(child.text <-- name.signal), dd(value))
