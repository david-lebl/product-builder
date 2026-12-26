package mpbuilder.ui.kit.form

import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*

object NumberBindingSpec extends ZSpec:

  private val range = FieldIssue.OutOfRange(Some(1), Some(500))

  /** A controller's width of 100 with a field bound to it. */
  private def bound: (VarRef[BigDecimal], NumberBinding[BigDecimal]) =
    val width = VarRef(BigDecimal(100))
    (width, NumberBinding("width", width.signal, Rule.decimal(Some(1), Some(500)))(width.set))

  "accepted text goes to the controller at once and stays as typed" in {
    val (width, field) = bound
    field.edit("12")
    field.edit("12,")
    assert(field.raw.peek() == "12,")
    field.edit("12,50")
    assert(field.raw.peek() == "12,50" && width.now() == BigDecimal("12.5"))
    field.blur()
    assert(field.raw.peek() == "12,5")
  }

  "an empty field stays empty while the controller keeps the last number" in {
    val (width, field) = bound
    field.edit("")
    assert(field.issue.peek().isEmpty)
    field.blur()
    assert(field.issue.peek() == Some(FieldIssue.Required))
    assert(field.raw.peek() == "" && width.now() == BigDecimal(100))
    field.edit("80")
    assert(field.issue.peek().isEmpty)
  }

  "a number out of range shows an error and never reaches the controller" in {
    val (width, field) = bound
    field.edit("501")
    field.blur()
    assert(field.issue.peek() == Some(range) && field.raw.peek() == "501")
    assert(width.now() == BigDecimal(100))
  }

  "a change from outside replaces the typed text and its error, for good" in {
    val (width, field) = bound
    field.edit("")
    field.blur()
    width.unsafeSet(BigDecimal(210))
    assert(field.raw.peek() == "210" && field.issue.peek().isEmpty)
    width.unsafeSet(BigDecimal(100))
    assert(field.raw.peek() == "100")
  }

  "undo in the controller shows the number from before the typing" in {
    val (width, field) = bound
    field.edit("120")
    width.unsafeSet(BigDecimal(100))
    assert(field.raw.peek() == "100")
  }

  "a number the controller rounds or refuses is corrected when the user leaves" in {
    val width = VarRef(100)
    val field = NumberBinding("width", width.signal, Rule.int())(n => width.set(n / 10 * 10))
    field.edit("127")
    assert(field.raw.peek() == "127")
    field.blur()
    assert(field.raw.peek() == "120")
  }

  "reset drops the typed text" in {
    val (_, field) = bound
    field.edit("abc")
    field.blur()
    field.reset.map { _ =>
      assert(field.raw.peek() == "100" && field.issue.peek().isEmpty)
    }
  }
end NumberBindingSpec
