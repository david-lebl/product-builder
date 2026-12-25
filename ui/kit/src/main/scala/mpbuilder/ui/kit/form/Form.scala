package mpbuilder.ui.kit.form

import com.raquo.laminar.api.L.Signal
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Fields submitted together.
  *
  * {{{
  * val form = Form(email, password)
  * form.submit(
  *   for
  *     e <- email.result
  *     p <- password.result
  *   yield SignIn(e, p)
  * )(state.signIn)
  * }}}
  *
  * `fields` is evaluated on every use, in page order, so a form lists only the fields that currently apply
  * ([[Form.dynamic]]).
  */
final class Form private (fields: () => Seq[Field[?, ?]]):

  private val running: VarRef[Boolean]             = VarRef(false)
  private val rejected: VarRef[Option[FieldIssue]] = VarRef(None)

  /** A submitted command is running (`Button.loading(form.busy)`). */
  val busy: Signal[Boolean] = running.signal

  /** An issue of the form as a whole: a cross-field rule, or a server's answer that belongs to no single field. */
  val issue: Signal[Option[FieldIssue]] = rejected.signal

  /** Reveals the issues of all fields. If any is invalid, focuses the first such field; otherwise builds the command
    * from the parsed values and runs it, with [[busy]] on until it ends. A command that is `Left` although every
    * field is valid (a cross-field rule) becomes the form's [[issue]]. Ignored while a command is running.
    */
  def submit[Cmd](command: => Either[FieldIssue, Cmd])(run: Cmd => UIO[Unit]): UIO[Unit] =
    ZIO
      .unlessZIO(running.getAndSet(true))(
        (rejected.set(None) *> validate.flatMap {
          case false => ZIO.unit
          case true  =>
            ZIO.succeed(command).flatMap {
              case Right(cmd)  => run(cmd)
              case Left(issue) => reject(issue)
            }
        }).ensuring(running.set(false))
      )
      .unit

  /** Reveals the issues of all fields and focuses the first invalid one; whether all are valid. */
  def validate: UIO[Boolean] =
    ZIO.foreach(fields())(field => field.reveal.map(result => field -> result.isRight)).flatMap { results =>
      results.collectFirst { case (field, false) => field } match
        case Some(invalid) => invalid.focus.as(false)
        case None          => ZIO.succeed(true)
    }

  /** Shows an issue of the form as a whole (until the next submit). */
  def reject(issue: FieldIssue): UIO[Unit] = rejected.set(Some(issue))

  /** Resets every field to its initial input and clears all issues. */
  def reset: UIO[Unit] = rejected.set(None) *> ZIO.foreachDiscard(fields())(_.reset)

object Form:

  def apply(fields: Field[?, ?]*): Form = new Form(() => fields)

  /** A form whose set of fields depends on other state (a delivery address only when it differs from billing). */
  def dynamic(fields: => Seq[Field[?, ?]]): Form = new Form(() => fields)
