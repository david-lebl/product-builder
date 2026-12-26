package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*

enum AvatarSize derives CanEqual:
  case Sm, Md, Lg

/** A circle with the initials of a person or company. The name must stand next to it: screen readers skip the circle. */
object Avatar:
  def apply(name: String, size: AvatarSize = AvatarSize.Md): UI =
    span.cssClass(s"mp-avatar mp-avatar-${size.toString.toLowerCase}").aria("hidden", "true")(initials(name))

  /** One or two letters: "Jana Nováková" → "JN", "Acme" → "AC". */
  def initials(name: String): String =
    name.trim.split("\\s+").toList.filter(_.nonEmpty) match
      case Nil           => "?"
      case single :: Nil => single.take(2).toUpperCase
      case first :: rest => s"${first.head}${rest.last.head}".toUpperCase
