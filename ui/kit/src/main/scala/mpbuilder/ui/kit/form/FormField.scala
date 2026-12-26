package mpbuilder.ui.kit.form

import kyo.*

/** What a field component needs: an id, the raw value with its edits, and the issue to show.
  *
  * [[FormField]] is the usual implementation. [[FieldPort.over]] binds a component to a value that needs no validation (a
  * search box) or that another controller owns.
  */
trait FieldPort[Raw]:
  /** Id of the input element; unique on the page and the same on every render. */
  def id: String
  def raw: Signal[Raw]

  /** The issue to show now; `None` also while an existing issue is not to be shown yet. */
  def issue: Signal[Option[FieldIssue]]
  def edit(value: Raw): Unit < Async

  /** The user left the field. */
  def blur: Unit < Async

object FieldPort:

  /** Binds a component directly to `ref`, without validation. */
  def over[Raw](id: String, ref: SignalRef[Raw]): FieldPort[Raw] = of(id, ref, ref.set(_))

  /** Binds a component to a value owned elsewhere: `onEdit` must lead to `value` changing. */
  def of[Raw](
      id: String,
      value: Signal[Raw],
      onEdit: Raw => Unit < Async,
      issue: Signal[Option[FieldIssue]] = Signal.initConst(None),
      onBlur: => Unit < Async = Kyo.unit
  ): FieldPort[Raw] =
    val (fieldId, shown) = (id, issue)
    new FieldPort[Raw]:
      def id: String                        = fieldId
      def raw: Signal[Raw]                  = value
      def issue: Signal[Option[FieldIssue]] = shown
      def edit(v: Raw): Unit < Async        = onEdit(v)
      def blur: Unit < Async                = onBlur

/** A field stopped a submit; `fieldId` is the field to focus. */
final case class FormInvalid(fieldId: String) derives CanEqual

/** One validated form field: the raw value the user edits and the [[Rule]] that turns it into an `A`.
  *
  * An issue shows only after the user leaves the field or submits the form, and follows every edit from then on. An
  * issue set with [[fail]] shows at once and disappears on the next edit.
  *
  * Create a field ONCE, in the state or session of its page. Created inside a render function it would lose its value on
  * every render.
  */
final class FormField[Raw, A] private (
    val id: String,
    val raw: SignalRef[Raw],
    val rule: Signal[Rule[Raw, A]],
    /** Whether the field takes part in the form now, e.g. company fields only for company customers. */
    val active: Signal[Boolean],
    revealed: SignalRef[Boolean],
    external: SignalRef[Option[FieldIssue]],
    baseline: SignalRef[Raw],
    /** Whether a password field shows its text now. */
    private[kit] val unmasked: SignalRef[Boolean]
)(using CanEqual[Raw, Raw])
    extends FieldPort[Raw]:

  /** The issue of the current value, shown or not. */
  private val ownIssue: Signal[Option[FieldIssue]] =
    raw.combineLatest(rule).map((v, r) => r(v).failure.toOption)

  val issue: Signal[Option[FieldIssue]] =
    ownIssue.combineLatest(external).combineLatest(revealed).combineLatest(active).map {
      case (((own, ext), shown), on) => if !on then None else ext.orElse(if shown then own else None)
    }

  /** Whether the value differs from the initial or last loaded one. */
  val dirty: Signal[Boolean] = raw.combineLatest(baseline).map(_ != _)

  def edit(value: Raw): Unit < Async = raw.set(value).andThen(external.set(None))
  def blur: Unit < Async             = revealed.set(true)

  /** Shows the field's issue, if any, as after a submit. */
  def reveal: Unit < Sync = external.set(None).andThen(revealed.set(true))

  /** Reports an issue found outside the rule, e.g. by the server. */
  def fail(issue: FieldIssue): Unit < Sync = external.set(Some(issue))

  /** [[fail]]s the field and stops the submit: for checks between fields inside `Form.submit`. */
  def reject(issue: FieldIssue): Nothing < (Sync & Abort[FormInvalid]) =
    fail(issue).andThen(Abort.fail(FormInvalid(id)))

  /** The parsed value; stops the submit when the current value is not accepted. */
  def valid: A < (Sync & Abort[FormInvalid]) =
    for
      v <- raw.get
      r <- rule.current
      a <- r(v) match
        case Result.Success(a) => a: A < (Sync & Abort[FormInvalid])
        case _                 => Abort.fail(FormInvalid(id))
    yield a

  /** Fills in a value that did not come from the user (a saved record, an autofill hit) and hides issues. */
  def load(value: Raw): Unit < Sync =
    for
      _ <- baseline.set(value)
      _ <- raw.set(value)
      _ <- revealed.set(false)
      _ <- external.set(None)
      _ <- unmasked.set(false)
    yield ()

  /** Goes back to the initial or last loaded value. */
  def reset: Unit < Sync = baseline.get.map(load)

object FormField:

  private val Always: Signal[Boolean] = Signal.initConst(true)

  /** A field whose rule never changes. */
  def init[Raw, A](id: String, initial: Raw, rule: Rule[Raw, A], active: Signal[Boolean] = Always)(using
      CanEqual[Raw, Raw]
  ): FormField[Raw, A] < Sync =
    dynamic(id, initial, Signal.initConst(rule), active)

  /** A field whose rule depends on other state, e.g. a postal code on the country. */
  def dynamic[Raw, A](id: String, initial: Raw, rule: Signal[Rule[Raw, A]], active: Signal[Boolean] = Always)(using
      CanEqual[Raw, Raw]
  ): FormField[Raw, A] < Sync =
    for
      raw      <- Signal.initRef(initial)
      revealed <- Signal.initRef(false)
      external <- Signal.initRef[Option[FieldIssue]](None)
      baseline <- Signal.initRef(initial)
      unmasked <- Signal.initRef(false)
    yield new FormField(id, raw, rule, active, revealed, external, baseline, unmasked)

  /** A text field. */
  def text[A](
      id: String,
      rule: Rule[String, A],
      initial: String = "",
      active: Signal[Boolean] = Always
  ): FormField[String, A] < Sync =
    init(id, initial, rule, active)
