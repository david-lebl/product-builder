package mpbuilder.ui.kit.form

import com.raquo.laminar.api.L.{Signal, Val}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** When a field shows its issue. Submitting the form reveals it in every mode. */
enum ValidateMode derives CanEqual:
  /** Quiet while first typing; from the first blur on, live. */
  case OnBlur

  /** From the first edit on. */
  case Live

  /** Only after a submit, then live. */
  case OnSubmit

/** One form input: its raw value (what the control shows) and the typed value its [[Rule]] parses out of it.
  *
  * `id` is the control's DOM id. Give it a meaning (`"checkout-email"`): labels, `aria-describedby`, focusing the
  * first invalid field and tests all rely on it, so it must be unique on the page.
  */
final class Field[Raw, A] private (
    val id: String,
    val raw: VarRef[Raw],
    rule: Signal[Rule[Raw, A]],
    val mode: ValidateMode
):
  private val baseline: VarRef[Raw]                       = VarRef(raw.now())
  private val touched: VarRef[Boolean]                    = VarRef(false)
  private val submitted: VarRef[Boolean]                  = VarRef(false)
  private val rejected: VarRef[Option[(Raw, FieldIssue)]] = VarRef(None)

  /** The raw input parsed by the rule. */
  val parsed: Signal[Either[FieldIssue, A]] = raw.signal.combineWithFn(rule)((value, r) => r(value)).distinct

  /** The typed value while the input is valid. */
  val value: Signal[Option[A]] = parsed.map(_.toOption)

  val isValid: Signal[Boolean] = parsed.map(_.isRight).distinct

  /** The input differs from what the field was created with or last [[reset]] to. */
  val isDirty: Signal[Boolean] = raw.signal.combineWithFn(baseline.signal)(_ != _).distinct

  /** The issue to show now: a server's rejection of exactly this input, else the rule's issue once it is due. */
  val visibleIssue: Signal[Option[FieldIssue]] =
    val due = touched.signal.combineWithFn(submitted.signal, isDirty)((blurred, sent, dirty) =>
      sent || (mode match
        case ValidateMode.OnBlur   => blurred
        case ValidateMode.Live     => blurred || dirty
        case ValidateMode.OnSubmit => false)
    )
    parsed
      .combineWithFn(due, rejected.signal, raw.signal)((result, show, server, current) =>
        server
          .collect { case (input, issue) if input == current => issue }
          .orElse(if show then result.left.toOption else None)
      )
      .distinct

  /** The current input, parsed. In a [[Form.submit]] command every field's result is a `Right`:
    * `for email <- email.result; password <- password.result yield SignIn(email, password)`.
    */
  def result: Either[FieldIssue, A] = parsed.unsafeCurrent

  /** Edits the input (what the bound control does), forgetting a server's rejection. */
  def set(value: Raw): UIO[Unit] = ZIO.succeed(unsafeSet(value))

  def unsafeSet(value: Raw): Unit =
    if raw.now() != value then
      raw.unsafeSet(value)
      rejected.unsafeSet(None)

  /** The control lost focus. */
  def touch: UIO[Unit] = touched.set(true)

  /** Shows the issue (if any) from now on, whatever the mode; returns the parsed input. */
  def reveal: UIO[Either[FieldIssue, A]] = submitted.set(true).as(result)

  /** Shows an issue only the server can find (`email already registered`) until the input is edited. */
  def reject(issue: FieldIssue): UIO[Unit] = ZIO.succeed(rejected.unsafeSet(Some(raw.now() -> issue)))

  /** Back to the initial input, with no issue showing. */
  def reset: UIO[Unit] = baseline.get.flatMap(reset(_))

  /** Starts over from `value` (a loaded record), which counts as not dirty. */
  def reset(value: Raw): UIO[Unit] =
    baseline.set(value) *> raw.set(value) *> touched.set(false) *> submitted.set(false) *> rejected.set(None)

  /** Focuses the control with this [[id]], or the first enabled control inside it (radio groups). */
  def focus: UIO[Unit] = ZIO.succeed {
    Option(dom.document.getElementById(id)).foreach { element =>
      val target =
        if element.matches(Field.Focusable) then element
        else Option(element.querySelector(Field.Focusable)).getOrElse(element)
      target.asInstanceOf[dom.HTMLElement].focus()
    }
  }

object Field:

  private val Focusable = "input:enabled, select:enabled, textarea:enabled, button:enabled, a[href], [tabindex]"

  def apply[Raw, A](
      id: String,
      initial: Raw,
      rule: Rule[Raw, A],
      mode: ValidateMode = ValidateMode.OnBlur
  ): Field[Raw, A] = new Field(id, VarRef(initial), Val(rule), mode)

  /** A field over state that lives elsewhere (a persisted checkout session). */
  def over[Raw, A](
      id: String,
      raw: VarRef[Raw],
      rule: Rule[Raw, A],
      mode: ValidateMode = ValidateMode.OnBlur
  ): Field[Raw, A] = new Field(id, raw, Val(rule), mode)

  /** A field whose rule depends on other state (the minimum quantity of the selected product). */
  def dynamic[Raw, A](
      id: String,
      raw: VarRef[Raw],
      rule: Signal[Rule[Raw, A]],
      mode: ValidateMode = ValidateMode.OnBlur
  ): Field[Raw, A] = new Field(id, raw, rule, mode)

  /** Free text without a requirement, trimmed. */
  def text(id: String, initial: String = ""): Field[String, String] = Field(id, initial, Rule.trimmed)
