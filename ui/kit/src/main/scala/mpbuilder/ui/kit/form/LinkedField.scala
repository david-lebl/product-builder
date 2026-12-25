package mpbuilder.ui.kit.form

import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Text input over a typed value that lives elsewhere and stays the source of truth (the quantity of a draft, the
  * width of a drawing's element).
  *
  * Input the rule accepts is written to the value; anything else stays in the input with its issue, and the value
  * keeps what it had. When the value changes elsewhere (a preset, undo), the input shows it. Bind it with
  * `NumberField.linked` / `TextField.linked`.
  */
final class LinkedField[A] private (
    val field: Field[String, A],
    value: Signal[A],
    format: A => String,
    live: Boolean,
    write: A => UIO[Unit]
):

  /** An edit by the bound control. */
  def edit(text: String): UIO[Unit] = field.set(text) *> ZIO.whenDiscard(live)(commit)

  /** Writes valid input to the value. Input nobody edited is never written, even if `format` rounds. */
  def commit: UIO[Unit] = ZIO.suspendSucceed {
    val current = value.unsafeCurrent
    field.result match
      case Right(next) if next != current && field.raw.now() != format(current) => write(next)
      case _                                                                    => ZIO.unit
  }

  /** The control lost focus: [[commit]], then valid input is shown the way `format` writes it. */
  def leave: UIO[Unit] =
    commit *> ZIO.suspendSucceed(ZIO.whenDiscard(field.result.isRight)(field.set(format(value.unsafeCurrent)))) *>
      field.touch

  /** Drops the input in favour of the value (a choice elsewhere confirmed the value as it is). */
  def revert: UIO[Unit] = ZIO.suspendSucceed(field.reset(format(value.unsafeCurrent)))

  /** Keeps the input up with the value while the element is mounted. */
  val follow: Mod[HtmlElement] = value.distinct --> { current =>
    if !field.result.contains(current) then UiRuntime.run(field.reset(format(current)))
  }

object LinkedField:

  /** Writes on every edit, and says at once what is wrong. */
  def live[A](id: String, value: Signal[A], rule: Live[Rule[String, A]], format: A => String = (a: A) => a.toString)(
      write: A => UIO[Unit]
  ): LinkedField[A] = make(id, value, rule, format, live = true, write)

  /** Writes when the edit is complete: on blur, Enter or a step of a number. */
  def onCommit[A](
      id: String,
      value: Signal[A],
      rule: Live[Rule[String, A]],
      format: A => String = (a: A) => a.toString
  )(
      write: A => UIO[Unit]
  ): LinkedField[A] = make(id, value, rule, format, live = false, write)

  private def make[A](
      id: String,
      value: Signal[A],
      rule: Live[Rule[String, A]],
      format: A => String,
      live: Boolean,
      write: A => UIO[Unit]
  ): LinkedField[A] =
    val mode = if live then ValidateMode.Live else ValidateMode.OnBlur
    val text = VarRef(format(value.unsafeCurrent))
    new LinkedField(Field.dynamic(id, text, Live.signal(rule), mode), value, format, live, write)
