package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*

/** The initials or the picture of a person or a company. Screen readers skip it, because the name is next to it;
  * where it is not, add `_.named`.
  *
  * {{{
  * Avatar(user.name)(_.small)
  * Avatar(user.name)(_.picture := user.photoUrl, _.named)
  * }}}
  */
object Avatar:

  final case class Options private[Avatar] (
      private[Avatar] val size: String = "",
      private[Avatar] val url: Option[Signal[String]] = None,
      private[Avatar] val isNamed: Boolean = false
  ):
    def small: Options                        = copy(size = "mp-avatar-sm")
    def large: Options                        = copy(size = "mp-avatar-lg")
    def picture: LiveSetting[String, Options] = LiveSetting(v => copy(url = Some(v)))
    def named: Options                        = copy(isNamed = true)
  end Options

  def apply(name: Live[String])(mods: KitMod[Options]*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    span(
      cls := "mp-avatar",
      cls := o.size,
      if o.isNamed then UI.fragment(role := "img", aria.label <-- name.signal) else aria.hidden := true,
      o.url match
        case Some(address) => img(cls := "mp-avatar-img", alt := "", src <-- address)
        case None          => child.text <-- name.signal.map(initials)
      ,
      extra
    )

  /** Up to two letters of a name ("Jana Nováková" → "JN"). */
  def initials(name: String): String =
    name.trim.split("\\s+").toList.filter(_.nonEmpty) match
      case Nil           => "?"
      case single :: Nil => single.take(2).toUpperCase
      case first :: rest => s"${first.head}${rest.last.head}".toUpperCase
end Avatar
