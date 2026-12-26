package mpbuilder.ui.kit.form

import cats.data.EitherT
import cats.effect.IO
import com.raquo.airstream.core.Signal
import mpbuilder.ui.kit.dsl.peek
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run

/** What a field component needs: an id, the raw value with its edits, and the issue to show.
  *
  * [[FormField]] is the usual implementation. [[FieldPort.over]] binds a component to a value that needs no validation (a
  * search box), [[FieldPort.of]] to one that another controller owns.
  */
trait FieldPort[Raw]:
  /** Id of the input element, unique on the page. Its label, help text and messages refer to it. */
  def id: String
  def raw: Signal[Raw]

  /** The issue to show now; `None` also while an existing issue is not to be shown yet. */
  def issue: Signal[Option[FieldIssue]]

  /** The user changed the value (`onInput.mapToValue --> port.edit`). */
  def edit(value: Raw): Unit

  /** The user left the field. */
  def blur(): Unit

object FieldPort:

  /** Binds a component directly to `ref`, without validation. */
  def over[Raw](id: String, ref: Ref[Raw]): FieldPort[Raw] = of(id, ref.signal)(ref.set)

  /** Binds a component to a value owned elsewhere: `onEdit` runs like an event handler (see `Run.handle`) and must lead
    * to `value` changing. An edit that does not is undone in the field.
    */
  def of[Raw](
      id: String,
      value: Signal[Raw],
      issue: Signal[Option[FieldIssue]] = Signal.fromValue(None),
      onBlur: () => Unit = () => ()
  )(onEdit: Raw => IO[Any]): FieldPort[Raw] =
    val (fieldId, shown) = (id, issue)
    new FieldPort[Raw]:
      def id: String                        = fieldId
      def raw: Signal[Raw]                  = value
      def issue: Signal[Option[FieldIssue]] = shown
      def edit(v: Raw): Unit                = Run.handle(onEdit(v).void)
      def blur(): Unit                      = onBlur()

/** A field stopped a submit; `fieldId` is the field to focus. */
final case class FormInvalid(fieldId: String) derives CanEqual

/** One validated form field: the raw value the user edits and the [[Rule]] that turns it into an `A`.
  *
  * An issue shows only after the user leaves the field or submits the form, and follows every edit from then on. An
  * issue set with [[fail]] shows at once and disappears on the next edit.
  *
  * A field is plain state: create it where the state of its form lives. Not inside `signal.render`, which would create a
  * new, empty one on every change.
  */
final class FormField[Raw, A] private (
    val id: String,
    initial: Raw,
    val rule: Signal[Rule[Raw, A]],
    /** Whether the field takes part in the form now, e.g. company fields only for company customers. */
    val active: Signal[Boolean]
)(using CanEqual[Raw, Raw])
    extends FieldPort[Raw]:
  import FormField.State

  private val state: Ref[State[Raw]] = Ref.make(State(initial, initial))

  val raw: Signal[Raw] = state.signal.map(_.raw).distinct

  /** The raw value, read synchronously. */
  def now(): Raw = state.now().raw

  def get: IO[Raw] = state.get.map(_.raw)

  val issue: Signal[Option[FieldIssue]] =
    Signal
      .combineWithFn(state.signal, rule, active) { (s, r, on) =>
        if !on then None else s.external.orElse(if s.revealed then r(s.raw).left.toOption else None)
      }
      .distinct

  /** Whether the value differs from the initial or last loaded one. */
  val dirty: Signal[Boolean] = state.signal.map(s => s.raw != s.baseline).distinct

  def edit(value: Raw): Unit = state.updateNow(_.copy(raw = value, external = None))
  def blur(): Unit           = state.updateNow(_.copy(revealed = true))

  /** Shows the field's issue, if any, as after a submit. */
  def reveal: IO[Unit] = state.update(_.copy(revealed = true, external = None))

  /** Reports an issue found outside the rule, e.g. by the server. */
  def fail(issue: FieldIssue): IO[Unit] = state.update(_.copy(external = Some(issue)))

  /** [[fail]]s the field and stops the submit: for checks between fields inside `Form.submit`. */
  def reject[B](issue: FieldIssue): EitherT[IO, FormInvalid, B] =
    EitherT(fail(issue).as(Left(FormInvalid(id))))

  /** The parsed value; stops the submit when the current value is not accepted. */
  def valid: EitherT[IO, FormInvalid, A] =
    EitherT(IO(rule.peek()(now()).left.map(_ => FormInvalid(id))))

  /** Fills in a value that did not come from the user (a saved record, an autofill hit) and hides issues. */
  def load(value: Raw): IO[Unit] = state.set(State(value, value))

  /** Goes back to the initial or last loaded value. */
  def reset: IO[Unit] = state.update(s => State(s.baseline, s.baseline))

object FormField:

  /** One value in one `Var`, so an edit can never show a new text next to an old issue. */
  final private case class State[Raw](
      raw: Raw,
      baseline: Raw,
      revealed: Boolean = false,
      external: Option[FieldIssue] = None
  )

  private val Always: Signal[Boolean] = Signal.fromValue(true)

  /** A field whose rule never changes. */
  def apply[Raw, A](id: String, initial: Raw, rule: Rule[Raw, A], active: Signal[Boolean] = Always)(using
      CanEqual[Raw, Raw]
  ): FormField[Raw, A] = new FormField(id, initial, Signal.fromValue(rule), active)

  /** A field whose rule depends on other state, e.g. a postal code on the country. */
  def dynamic[Raw, A](id: String, initial: Raw, rule: Signal[Rule[Raw, A]], active: Signal[Boolean] = Always)(using
      CanEqual[Raw, Raw]
  ): FormField[Raw, A] = new FormField(id, initial, rule, active)

  /** A text field. */
  def text[A](
      id: String,
      rule: Rule[String, A],
      initial: String = "",
      active: Signal[Boolean] = Always
  ): FormField[String, A] = apply(id, initial, rule, active)
