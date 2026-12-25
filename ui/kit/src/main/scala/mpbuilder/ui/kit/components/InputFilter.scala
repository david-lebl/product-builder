package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.reactive.attr
import org.scalajs.dom

/** Characters a text input accepts: a keystroke (or paste) adding anything else is dropped before it lands. Numeric
  * fields use text inputs with a filter rather than `<input type="number">`, so the caret stays where the user typed.
  */
enum InputFilter derives CanEqual:
  /** `0-9` only. */
  case Digits

  /** Digits plus at most one `.` or `,` decimal separator. */
  case Decimal

  /** [[Digits]] / [[Decimal]] with an optional leading minus. */
  case SignedDigits
  case SignedDecimal

  /** Digits, spaces and `+ - . ( )`. */
  case Phone

  /** An explicit set of characters. */
  case Allowed(chars: String)

  /** Whether `next` (the value the edit would produce) is acceptable. */
  def accepts(next: String): Boolean = this match
    case Digits  => next.forall(_.isDigit)
    case Decimal => next.forall(c => c.isDigit || c == '.' || c == ',') && next.count(c => c == '.' || c == ',') <= 1
    case SignedDigits   => Digits.accepts(next.stripPrefix("-"))
    case SignedDecimal  => Decimal.accepts(next.stripPrefix("-"))
    case Phone          => next.forall(c => c.isDigit || " +-.()".contains(c))
    case Allowed(chars) => next.forall(chars.contains(_))

  /** The `inputmode` hint for on-screen keyboards. */
  def inputMode: String = this match
    case Digits  => "numeric"
    case Decimal => "decimal"
    case Phone   => "tel"
    // The numeric keypads of iOS have no minus key.
    case SignedDigits | SignedDecimal | Allowed(_) => "text"

  /** The modifier enforcing this filter on an `<input>` (and asking touch devices for the matching keypad). */
  def modifier: Mod[Input] = Seq(
    attr("inputmode") := inputMode,
    eventProp[dom.InputEvent]("beforeinput") --> { ev =>
      ev.target match
        case el: dom.HTMLInputElement if ev.data != null =>
          val start = Option(el.selectionStart).getOrElse(el.value.length)
          val end   = Option(el.selectionEnd).getOrElse(el.value.length)
          val next  = el.value.substring(0, start) + ev.data + el.value.substring(end)
          if !accepts(next) then ev.preventDefault()
        case _ => ()
    }
  )
