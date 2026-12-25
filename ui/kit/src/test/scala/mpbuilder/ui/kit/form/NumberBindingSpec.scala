package mpbuilder.ui.kit.form

import kyo.*
import kyo.test.*

class NumberBindingSpec extends Test[Any]:

  private val range = FieldIssue.OutOfRange(Some(1), Some(500))

  /** A controller's width of 100 with a field bound to it. */
  private def bound: (SignalRef[BigDecimal], NumberBinding[BigDecimal]) < Sync =
    Signal.initRef(BigDecimal(100)).map { width =>
      (width, NumberBindings()("width", width, Rule.decimal(Some(1), Some(500)))(width.set(_)))
    }

  "accepted text goes to the controller at once and stays as typed" in {
    for
      (width, field) <- bound
      _              <- field.edit("12")
      _              <- field.edit("12,")
      open           <- field.raw.current
      _              <- field.edit("12,50")
      text           <- field.raw.current
      value          <- width.get
      _              <- field.blur
      tidy           <- field.raw.current
    yield
      assert(open == "12,")
      assert(text == "12,50" && value == BigDecimal("12.5"))
      assert(tidy == "12,5")
  }

  "an empty field stays empty while the controller keeps the last number" in {
    for
      (width, field) <- bound
      _              <- field.edit("")
      typing         <- field.issue.current
      _              <- field.blur
      left           <- field.issue.current
      text           <- field.raw.current
      value          <- width.get
      _              <- field.edit("80")
      fixed          <- field.issue.current
    yield
      assert(typing == None && left == Some(FieldIssue.Required))
      assert(text == "" && value == BigDecimal(100))
      assert(fixed == None)
  }

  "a number out of range shows an error and never reaches the controller" in {
    for
      (width, field) <- bound
      _              <- field.edit("501")
      _              <- field.blur
      issue          <- field.issue.current
      text           <- field.raw.current
      value          <- width.get
    yield
      assert(issue == Some(range) && text == "501")
      assert(value == BigDecimal(100))
  }

  "a change from outside replaces the typed text and its error, for good" in {
    for
      (width, field) <- bound
      _              <- field.edit("")
      _              <- field.blur
      _              <- width.set(BigDecimal(210))
      preset         <- field.raw.current
      issue          <- field.issue.current
      _              <- width.set(BigDecimal(100))
      back           <- field.raw.current
    yield
      assert(preset == "210" && issue == None)
      assert(back == "100")
  }

  "undo in the controller shows the number from before the typing" in {
    for
      (width, field) <- bound
      _              <- field.edit("120")
      _              <- width.set(BigDecimal(100))
      text           <- field.raw.current
    yield assert(text == "100")
  }

  "a number the controller rounds or refuses is corrected when the user leaves" in {
    for
      width <- Signal.initRef(100)
      field = NumberBindings()("width", width, Rule.int())(n => width.set(n / 10 * 10))
      _      <- field.edit("127")
      typing <- field.raw.current
      _      <- field.blur
      left   <- field.raw.current
    yield
      assert(typing == "127")
      assert(left == "120")
  }

  "reset drops the typed text" in {
    for
      (_, field) <- bound
      _          <- field.edit("abc")
      _          <- field.blur
      _          <- field.reset
      text       <- field.raw.current
      issue      <- field.issue.current
    yield assert(text == "100" && issue == None)
  }

  "all fields of a page reset together" in {
    val numbers = NumberBindings()
    for
      width <- Signal.initRef(100)
      a = numbers("a", width, Rule.int())(width.set(_))
      b = numbers("b", width, Rule.int())(width.set(_))
      _     <- a.edit("")
      _     <- b.edit("x")
      _     <- numbers.reset
      texts <- a.raw.current.map(x => b.raw.current.map(x -> _))
    yield assert(texts == ("100", "100"))
  }

  "typed text survives a new binding of the same field, but not another owner" in {
    val numbers = NumberBindings()
    for
      width <- Signal.initRef(100)
      field = (owner: String) => numbers("width", width, Rule.int(), owner)(width.set(_))
      _     <- field("a").edit("")
      _     <- field("a").blur
      text  <- field("a").raw.current
      issue <- field("a").issue.current
      other <- field("b").raw.current
      again <- field("a").raw.current
    yield
      assert(text == "" && issue == Some(FieldIssue.Required))
      assert(other == "100" && again == "100")
  }
end NumberBindingSpec
