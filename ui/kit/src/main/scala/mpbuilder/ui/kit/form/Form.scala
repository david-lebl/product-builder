package mpbuilder.ui.kit.form

import com.raquo.airstream.core.Signal
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.reactive.VarRef
import zio.*

/** The fields of one form, submitted together.
  *
  * {{{
  * val form = Form(name, email)
  * form.submit(
  *   for
  *     n <- name.valid
  *     e <- email.valid
  *   yield RegisterCmd(n, e)
  * )(save)
  * }}}
  */
final class Form private (val fields: Seq[FormField[?, ?]], focus: String => UIO[Unit]):

  private val busyRef    = VarRef(false)
  private val refusedRef = VarRef(false)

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
  def submit[C](command: IO[FormInvalid, C])(run: C => UIO[Any]): UIO[Unit] =
    busyRef.get.flatMap {
      case true  => ZIO.unit
      case false =>
        ZIO.foreachDiscard(fields)(_.reveal) *> command.either.flatMap {
          case Left(FormInvalid(fieldId)) => refusedRef.set(true) *> focus(fieldId)
          case Right(c)                   =>
            refusedRef.set(false) *> busyRef.set(true) *> run(c).ensuring(busyRef.set(false)).unit
        }
    }

  /** The shown issues with the id of their field, in field order. */
  val issues: Signal[Seq[(String, FieldIssue)]] =
    Signal.combineSeq(fields.map(f => f.issue.map(_.map(f.id -> _)))).map(_.flatten).distinct

  /** Whether any field differs from its initial or last loaded value. */
  val isDirty: Signal[Boolean] = Signal.combineSeq(fields.map(_.dirty)).map(_.exists(identity)).distinct

  def reset: UIO[Unit] = ZIO.foreachDiscard(fields)(_.reset) *> refusedRef.set(false)

object Form:

  def apply(fields: FormField[?, ?]*): Form = new Form(fields, KitDom.focus)

  /** With `focus` in place of moving the keyboard focus, for tests. */
  private[form] def withFocus(focus: String => UIO[Unit])(fields: FormField[?, ?]*): Form = new Form(fields, focus)
