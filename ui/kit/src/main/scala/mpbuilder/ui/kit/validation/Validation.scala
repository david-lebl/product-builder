package mpbuilder.ui.kit.validation

import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.i18n.KitLabels
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** Visual tone for an inline field feedback message. */
enum FieldTone derives CanEqual:
  case Error, Warning, Success

/** Inline feedback message rendered beneath a form field. */
final case class FieldMessage(tone: FieldTone, text: String) derives CanEqual

/** Controls when a [[FieldModel]] displays validation errors. */
enum ValidateMode derives CanEqual:
  /** Quiet until blur or submit; once touched/submitted, re-validates live on every edit so errors clear immediately. */
  case OnBlurThenLive

  /** Validates from the very first keystroke / change. */
  case Live

  /** Validates only when [[FieldModel.validate]] / [[FormModel.validateAll]] is invoked. */
  case OnSubmit

/** Pure, composable validator producing `None` when valid or `Some(message)` when invalid. */
final case class Validator[-A](run: A => Option[String]):
  def apply(value: A): Option[String] = run(value)

  /** Runs `this`; if it passes, runs `next`. */
  def &[B <: A](next: Validator[B]): Validator[B] =
    Validator(b => run(b).orElse(next.run(b)))

  def contramap[B](f: B => A): Validator[B] =
    Validator(b => run(f(b)))

object Validator:
  val none: Validator[Any] = Validator(_ => None)

  def custom[A](predicate: A => Boolean, message: => String): Validator[A] =
    Validator(a => if predicate(a) then None else Some(message))

  def when[A](condition: => Boolean)(validator: Validator[A]): Validator[A] =
    Validator(a => if condition then validator(a) else None)

  def required(message: => String): Validator[String] =
    custom(_.trim.nonEmpty, message)

  def required(labels: KitLabels): Validator[String] =
    required(labels.required)

  def requiredOption[A](message: => String): Validator[Option[A]] =
    custom(_.isDefined, message)

  def requiredOption[A](labels: KitLabels): Validator[Option[A]] =
    requiredOption(labels.required)

  def minLength(min: Int, message: => String): Validator[String] =
    custom(s => s.isEmpty || s.length >= min, message)

  def minLength(min: Int, labels: KitLabels): Validator[String] =
    minLength(min, labels.minLength(min))

  def maxLength(max: Int, message: => String): Validator[String] =
    custom(s => s.length <= max, message)

  def maxLength(max: Int, labels: KitLabels): Validator[String] =
    maxLength(max, labels.maxLength(max))

  def pattern(regex: scala.util.matching.Regex, message: => String): Validator[String] =
    custom(s => s.trim.isEmpty || regex.matches(s.trim), message)

  private val EmailRegex = "^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$".r

  /** Validates non-empty email addresses (combine with [[required]] when mandatory). */
  def email(message: => String): Validator[String] =
    pattern(EmailRegex, message)

  def email(labels: KitLabels): Validator[String] =
    email(labels.invalidEmail)

  def min[N](bound: N, message: => String)(using ord: Ordering[N]): Validator[N] =
    custom(v => ord.gteq(v, bound), message)

  def max[N](bound: N, message: => String)(using ord: Ordering[N]): Validator[N] =
    custom(v => ord.lteq(v, bound), message)

  def range[N](lo: N, hi: N, message: => String)(using ord: Ordering[N]): Validator[N] =
    custom(v => ord.gteq(v, lo) && ord.lteq(v, hi), message)

  /** Bridges a domain smart constructor (`A => Either[String, B]`) into a kit validator. */
  def fromEither[A, B](parse: A => Either[String, B]): Validator[A] =
    Validator(a => parse(a).left.toOption)

/** Reactive state handle for a single form field (Vaadin `Binder`-inspired).
  *
  * Holds the field's value, touched/dirty/submitted flags, optional external (server or cross-field) error, and a
  * reactive [[Validator]] (so validation messages update automatically on EN/CS locale switches).
  */
final class FieldModel[A] private (
    initial: A,
    val value: VarRef[A],
    val touched: VarRef[Boolean],
    val dirty: VarRef[Boolean],
    val submitted: VarRef[Boolean],
    val externalError: VarRef[Option[String]],
    val validator: Signal[Validator[A]],
    val mode: ValidateMode
):
  /** Active error message to display inline, respecting [[mode]], touched/submitted state, and [[externalError]]. */
  val error: Signal[Option[String]] =
    externalError.signal
      .combineWithFn(value.signal, touched.signal, submitted.signal, validator) { (ext, v, isTouched, isSub, valFn) =>
        ext.orElse {
          val active = mode match
            case ValidateMode.Live           => true
            case ValidateMode.OnBlurThenLive => isTouched || isSub
            case ValidateMode.OnSubmit       => isSub
          if active then valFn(v) else None
        }
      }
      .distinct

  val isValid: Signal[Boolean] = error.map(_.isEmpty).distinct

  def get: UIO[A] = value.get

  def set(next: A): UIO[Unit] =
    value.set(next) *> dirty.set(true) *> externalError.set(None) *>
      (if mode == ValidateMode.OnSubmit then submitted.set(false) else ZIO.unit)

  def touch: UIO[Unit] = touched.set(true)

  def setExternalError(err: Option[String]): UIO[Unit] = externalError.set(err)

  /** Marks the field touched & submitted, evaluates its validator, and returns `true` iff valid. */
  def validate: UIO[Boolean] =
    for
      _     <- touched.set(true)
      _     <- submitted.set(true)
      v     <- value.get
      ext   <- externalError.get
      valFn <- validator.current
    yield ext.isEmpty && valFn(v).isEmpty

  def reset(next: A): UIO[Unit] =
    value.set(next) *> touched.set(false) *> dirty.set(false) *> submitted.set(false) *> externalError.set(None)

  def reset: UIO[Unit] = reset(initial)

object FieldModel:
  def apply[A](
      initial: A,
      validator: Signal[Validator[A]] = Val(Validator.none),
      mode: ValidateMode = ValidateMode.OnBlurThenLive
  ): FieldModel[A] =
    new FieldModel(
      initial = initial,
      value = VarRef(initial),
      touched = VarRef(false),
      dirty = VarRef(false),
      submitted = VarRef(false),
      externalError = VarRef(None),
      validator = validator,
      mode = mode
    )

  /** Wraps an existing [[VarRef]] as a validated [[FieldModel]] (useful when migrating existing form state). */
  def over[A](
      ref: VarRef[A],
      validator: Signal[Validator[A]] = Val(Validator.none),
      mode: ValidateMode = ValidateMode.OnBlurThenLive
  ): FieldModel[A] =
    new FieldModel(
      initial = ref.now(),
      value = ref,
      touched = VarRef(false),
      dirty = VarRef(false),
      submitted = VarRef(false),
      externalError = VarRef(None),
      validator = validator,
      mode = mode
    )

  def static[A](
      initial: A,
      validator: Validator[A],
      mode: ValidateMode = ValidateMode.OnBlurThenLive
  ): FieldModel[A] =
    apply(initial, Val(validator), mode)

/** Coordinates validation, dirty tracking, error collection, and reset across a group of [[FieldModel]]s. */
final class FormModel(val fields: List[FieldModel[?]]):

  /** Validates every field (never short-circuiting) and returns `true` iff all fields are valid. */
  def validateAll: UIO[Boolean] =
    ZIO.foreach(fields)(_.validate).map(_.forall(identity))

  /** All currently visible error messages in declaration order (deduplicated). */
  val errors: Signal[List[String]] =
    Signal.sequence(fields.map(_.error)).map(_.flatten.distinct.toList)

  val isDirty: Signal[Boolean] =
    Signal.sequence(fields.map(_.dirty.signal)).map(_.exists(identity)).distinct

  def resetAll: UIO[Unit] =
    ZIO.foreachDiscard(fields)(_.reset)

  def clearExternalErrors: UIO[Unit] =
    ZIO.foreachDiscard(fields)(_.setExternalError(None))

  /** Focuses the first invalid input inside `root` after a failed submit. */
  def focusFirstInvalid(root: dom.Element = dom.document.body): UIO[Unit] =
    ZIO.succeed {
      Option(root.querySelector("[aria-invalid='true']")).foreach {
        case el: dom.HTMLElement => el.focus()
        case _                   => ()
      }
    }

object FormModel:
  def apply(fields: FieldModel[?]*): FormModel = new FormModel(fields.toList)
