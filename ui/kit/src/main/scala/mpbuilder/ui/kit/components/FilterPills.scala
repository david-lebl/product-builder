package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort

/** Buttons that filter what the page shows. Not a form field: for a value that is submitted, use
  * `RadioGroup(…)(_.pills)`.
  *
  * {{{
  * FilterPills(FieldPort.over("kind", kind), t("kind"))(kinds, k => t(k.key))(_.count(k => counts.map(_(k))))
  * FilterPills.optional(port, t("category"), empty = Some(t("all")))(categories, _.name)()
  * FilterPills.many(port, t("tags"))(tags, _.name)()
  * }}}
  */
object FilterPills:

  final case class Options[A] private[FilterPills] (
      private[FilterPills] val leading: A => UI = (_: A) => UI.empty,
      private[FilterPills] val count: Option[A => Live[Int]] = None,
      private[FilterPills] val isSmall: Boolean = false
  ):
    /** Content before the name, e.g. an icon. */
    def leading(content: A => UI): Options[A] = copy(leading = content)

    /** How many things the filter leaves, after the name. */
    def count(of: A => Live[Int]): Options[A] = copy(count = Some(of))
    def small: Options[A]                     = copy(isSmall = true)

  /** One filter is always on. */
  def apply[A](port: FieldPort[A], label: Live[String])(values: Live[Seq[A]], text: A => Live[String])(
      mods: KitMod[Options[A]]*
  ): HtmlElement =
    build(port.id, label, values.signal.map(_.map(Some(_))), text, mods)(
      value => port.raw.map(value.contains),
      _.foreach(port.edit)
    )

  /** No filter, or one: pressing it again takes it back, and so does the `empty` pill. */
  def optional[A](port: FieldPort[Option[A]], label: Live[String], empty: Option[Live[String]] = None)(
      values: Live[Seq[A]],
      text: A => Live[String]
  )(mods: KitMod[Options[A]]*): HtmlElement =
    val offered = values.signal.map(all => empty.map(_ => None).toList ++ all.map(Some(_)))
    build(port.id, label, offered, text, mods, empty.getOrElse(""))(
      value => port.raw.map(_ == value),
      value => port.edit(if port.raw.peek() == value then None else value)
    )

  /** Any number of filters. */
  def many[A](port: FieldPort[Set[A]], label: Live[String])(values: Live[Seq[A]], text: A => Live[String])(
      mods: KitMod[Options[A]]*
  ): HtmlElement =
    build(port.id, label, values.signal.map(_.map(Some(_))), text, mods)(
      value => port.raw.map(set => value.exists(set)),
      _.foreach { a =>
        val now = port.raw.peek()
        port.edit(if now(a) then now - a else now + a)
      }
    )

  private def build[A](
      id: String,
      label: Live[String],
      values: Signal[Seq[Option[A]]],
      text: A => Live[String],
      mods: Seq[KitMod[Options[A]]],
      empty: Live[String] = ""
  )(isOn: Option[A] => Signal[Boolean], press: Option[A] => Unit): HtmlElement =
    val (o, extra) = KitMod.resolve(Options[A](), mods)
    div(
      idAttr := id,
      cls    := "mp-choices-pills",
      cls    := (if o.isSmall then "mp-choices-sm" else ""),
      role   := "group",
      aria.label <-- label.signal,
      children <-- values.split(identity) { (value, _, _) =>
        button(
          typ := "button",
          cls := "mp-choice",
          aria.pressed <-- isOn(value).distinct.map(_.toString),
          onClick --> (_ => press(value)),
          value.fold(UI.empty)(o.leading),
          span(child.text <-- value.fold(empty)(text).signal),
          value.zip(o.count).fold(UI.empty) { (a, count) =>
            span(cls := "mp-choice-count", child.text <-- count(a).signal.map(_.toString))
          }
        )
      },
      extra
    )
end FilterPills
