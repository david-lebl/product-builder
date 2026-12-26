package mpbuilder.ui.kit.form

import com.raquo.laminar.api.L.Signal
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** Why a field's input was rejected — data, never a rendered string: [[Rule]]s and [[Form]]s know nothing about
  * languages, tests compare values, and a visible error re-translates itself when the language changes.
  */
enum FieldIssue derives CanEqual:
  case Required
  case InvalidEmail
  case InvalidPhone
  case NotANumber
  case NotAnInteger
  case TooShort(min: Int)
  case TooLong(max: Int)

  /** Outside the inclusive bounds; at least one of them is set. */
  case OutOfRange(min: Option[BigDecimal], max: Option[BigDecimal])
  case InvalidFormat

  /** An application issue: `key` is a Fluent key of the host's bundles, `args` its placeables. */
  case App(key: String, args: Map[String, Any] = Map.empty)

object FieldIssue:

  /** The issue's text in the current language, updated when the language changes. */
  def text(issue: FieldIssue)(using i18n: AppI18n[?]): Signal[String] = issue match
    case App(key, args) => i18n.t(key, args)
    case builtIn        => i18n.locale.map(locale => KitLabels.of(locale).issue(builtIn))
