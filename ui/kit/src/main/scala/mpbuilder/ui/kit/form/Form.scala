package mpbuilder.ui.kit.form

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import com.raquo.airstream.core.Signal
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.state.Ref

/** The fields of one form, submitted together.
  *
  * {{{
  * val form = Form(name, email)
  * form.submit((name.valid, email.valid).mapN(RegisterCmd.apply))(cmd => save(cmd))
  * }}}
  */
final class Form private (val fields: Seq[FormField[?, ?]], focus: String => IO[Unit]):

  private val busyRef    = Ref.make(false)
  private val refusedRef = Ref.make(false)

  /** A submit is running. */
  val busy: Signal[Boolean] = busyRef.signal

  /** The last submit was stopped by an invalid field. */
  val refused: Signal[Boolean] = refusedRef.signal

  /** Shows the issues of ALL fields, builds the command from their parsed values and runs it. When a field is not
    * accepted, focuses the first such field (in the order `command` reads them) and runs nothing.
    *
    * `busy` is true until `run` ends; a submit during that time is ignored. Start it from an event handler
    * (`FormLayout.form(form.submit(…)(…))(…)`), which does not wait for the network, or await it in a test.
    */
  def submit[C](command: EitherT[IO, FormInvalid, C])(run: C => IO[Any]): IO[Unit] =
    busyRef.get.flatMap {
      case true  => IO.unit
      case false =>
        fields.traverse_(_.reveal) *> command.value.flatMap {
          case Left(FormInvalid(fieldId)) => refusedRef.set(true) *> focus(fieldId)
          case Right(c)                   =>
            refusedRef.set(false) *> busyRef.set(true) *> run(c).guarantee(busyRef.set(false)).void
        }
    }

  /** The shown issues with the id of their field, in field order. */
  val issues: Signal[Seq[(String, FieldIssue)]] =
    Signal.combineSeq(fields.map(f => f.issue.map(_.map(f.id -> _)))).map(_.flatten).distinct

  /** Whether any field differs from its initial or last loaded value. */
  val isDirty: Signal[Boolean] = Signal.combineSeq(fields.map(_.dirty)).map(_.exists(identity)).distinct

  def reset: IO[Unit] = fields.traverse_(_.reset) *> refusedRef.set(false)

object Form:

  def apply(fields: FormField[?, ?]*): Form = new Form(fields, KitDom.focus)

  /** With `focus` in place of moving the keyboard focus, for tests. */
  private[form] def withFocus(focus: String => IO[Unit])(fields: FormField[?, ?]*): Form = new Form(fields, focus)
