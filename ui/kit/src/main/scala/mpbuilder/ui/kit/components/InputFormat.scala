package mpbuilder.ui.kit.components

import org.scalajs.dom

/** Changes the text of an input while the user types: drops what is not accepted ([[filter]]) or inserts separators
  * ([[mask]]). The caret stays behind the character it was behind.
  *
  * @param name
  *   shown as `data-format`
  * @param format
  *   the text to show for a typed text
  */
final class InputFormat private (val name: String, val format: String => String):

  /** The new text and caret for `text` with the caret at `caret`. */
  private[components] def apply(text: String, caret: Int): (String, Int) =
    (format(text), format(text.take(caret)).length)

  private[components] def applyTo(target: dom.EventTarget): Unit =
    target match
      case el: dom.HTMLInputElement =>
        val (next, caret) = apply(el.value, el.selectionStart)
        if next != el.value then
          el.value = next
          el.setSelectionRange(caret, caret)
      case _ => ()

object InputFormat:

  /** Keeps only characters `accepts` accepts. */
  def filter(name: String)(accepts: Char => Boolean): InputFormat =
    new InputFormat(name, _.filter(accepts))

  val digits: InputFormat  = filter("digits")(_.isDigit)
  val decimal: InputFormat = filter("decimal")(c => c.isDigit || c == '.' || c == ',')
  val signed: InputFormat  = filter("signed")(c => c.isDigit || c == '.' || c == ',' || c == '-')

  /** `9` stands for a digit, `a` for a letter, `*` for either; anything else is inserted: `999 99`. */
  def mask(pattern: String): InputFormat =
    def fits(slot: Char, c: Char): Boolean = slot match
      case '9' => c.isDigit
      case 'a' => c.isLetter
      case '*' => c.isLetterOrDigit
      case _   => false
    def isSlot(c: Char) = c == '9' || c == 'a' || c == '*'

    def format(text: String): String =
      val out  = new StringBuilder
      var rest = text.toList
      var i    = 0
      var open = true
      while open && i < pattern.length do
        val slot = pattern.charAt(i)
        // Separators wait for the character that follows them, so that Backspace can remove them.
        val next = pattern.drop(i).find(isSlot)
        rest = next.fold(Nil)(s => rest.dropWhile(c => !fits(s, c)))
        rest match
          case Nil                       => open = false
          case c :: tail if isSlot(slot) =>
            out += c
            rest = tail
          case _ => out += slot
        i += 1
      out.toString
    new InputFormat("mask", format)
end InputFormat
