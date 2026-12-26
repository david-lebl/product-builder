package mpbuilder.ui.kit.form

import kyo.*
import mpbuilder.ui.kit.components.SignalOps.prompt
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.task.Loaders

/** The fields of one form, submitted together.
  *
  * {{{
  * form.submit(for n <- name.valid; e <- email.valid yield RegisterCmd(n, e))(cmd => save(cmd))
  * }}}
  */
final class Form private (
    val fields: Seq[FormField[?, ?]],
    /** A submit is running. */
    val busy: SignalRef[Boolean],
    /** The last submit was stopped by an invalid field. */
    val refused: SignalRef[Boolean],
    loaders: Loaders,
    focus: String => Unit < Sync
):

  /** Shows the issues of ALL fields, builds the command from their parsed values and runs it. When a field is not
    * accepted, focuses the first such field (in the order `command` reads them) and runs nothing.
    *
    * `run` starts in the background, because an event handler that waits for the network blocks every later click; `busy`
    * is true until it ends. A submit during that time is ignored.
    */
  def submit[C](command: C < (Async & Abort[FormInvalid]))(run: C => Unit < Async): Unit < Async =
    busy.get.map {
      case true  => Kyo.unit
      case false =>
        Kyo.foreachDiscard(fields)(_.reveal).andThen(Abort.run[FormInvalid](command)).map {
          case Result.Success(c) =>
            refused.set(false).andThen(busy.set(true)).andThen(loaders.spawn(Sync.ensure(busy.set(false))(run(c))))
          case Result.Failure(FormInvalid(fieldId)) => refused.set(true).andThen(focus(fieldId))
          case Result.Panic(e)                      => Abort.panic(e)
        }
    }

  /** The shown issues with the id of their field, in field order. */
  val issues: Signal[Seq[(String, FieldIssue)]] =
    fields
      .foldLeft[Signal[Seq[(String, FieldIssue)]]](Signal.initConst(Seq.empty)) { (acc, field) =>
        acc.combineLatest(field.issue).map((found, issue) => found ++ issue.map(field.id -> _))
      }
      .prompt

  /** Whether any field differs from its initial or last loaded value. */
  val isDirty: Signal[Boolean] =
    fields.foldLeft[Signal[Boolean]](Signal.initConst(false))((acc, f) => acc.combineLatest(f.dirty).map(_ || _)).prompt

  def reset: Unit < Sync = Kyo.foreachDiscard(fields)(_.reset).andThen(refused.set(false))

object Form:

  /** A form over `fields`. Pass the page's `loaders` so that its `settled` also waits for a running submit. */
  def init(loaders: Loaders)(fields: FormField[?, ?]*): Form < Sync = make(loaders, KitDom.focus)(fields*)

  private[form] def make(loaders: Loaders, focus: String => Unit < Sync)(fields: FormField[?, ?]*): Form < Sync =
    for
      busy    <- Signal.initRef(false)
      refused <- Signal.initRef(false)
    yield new Form(fields, busy, refused, loaders, focus)
