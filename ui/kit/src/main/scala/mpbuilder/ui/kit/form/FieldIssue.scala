package mpbuilder.ui.kit.form

import java.time.LocalDate

import com.raquo.airstream.core.Signal
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** Why a field's value is not accepted. It is data, not text: it is translated when it is shown, so visible errors
  * follow a language switch and tests compare values.
  */
enum FieldIssue derives CanEqual:
  case Required, InvalidEmail, InvalidPhone, NotANumber, NotAWholeNumber, InvalidColor
  case TooShort(min: Int)
  case TooLong(max: Int)
  case OutOfRange(min: Option[BigDecimal], max: Option[BigDecimal])
  case InvalidDate, DateNotAvailable, EndBeforeStart
  case DateOutOfRange(min: Option[LocalDate], max: Option[LocalDate])

  /** An app-specific issue: a key of the app's own Fluent bundle. */
  case App(key: String, args: Map[String, String] = Map.empty)

  /** Text that is already localised, e.g. a message from the server. Prefer [[App]]: this one cannot be translated. */
  case Message(text: String)

object FieldIssue:

  /** The localised text of `issue`. */
  def text(issue: FieldIssue)(using i18n: AppI18n[?]): Signal[String] =
    issue match
      case App(key, args) => i18n.t(key, args)
      case Message(text)  => Signal.fromValue(text)
      case builtIn        => i18n.locale.map(l => KitLabels.of(l).issue(builtIn))
