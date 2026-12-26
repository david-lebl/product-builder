package mpbuilder.ui.kit.form

import cats.effect.IO
import com.raquo.airstream.core.Signal
import mpbuilder.ui.kit.dsl.{combineLatest, peek}
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run

/** Binds a `NumberField` to a number that a controller owns and that has no "submit": every accepted text goes to the
  * controller at once, and the controller's own changes (a preset, undo) show in the field.
  *
  * {{{
  * val width = NumberBinding("width", size.map(_.width), Rule.decimal(min = Some(1)))(w => ctrl.resize(w))
  * NumberField(width, t("width"))(_.suffix := "mm")
  * }}}
  *
  * The typed text stays as it is ("12,", empty, out of range) for as long as the controller's number does not change
  * otherwise. The controller never gets a number the rule does not accept, so it keeps the last accepted one. An issue
  * shows after the user leaves the field, and follows every edit from then on.
  *
  * Like a `FormField`, create it outside regions that depend on the number.
  */
final class NumberBinding[A] private (
    val id: String,
    value: Signal[A],
    rule: Rule[String, A],
    number: A => BigDecimal,
    onChange: A => IO[Any]
) extends FieldPort[String]:
  import NumberBinding.Typed

  private val typed: Ref[Option[Typed]] = Ref.make(None)
  private val revealed: Ref[Boolean]    = Ref.make(false)
  private val shown: Signal[BigDecimal] = value.map(number)

  val raw: Signal[String] =
    typed.signal.combineLatest(shown).map((t, n) => t.filter(_.standsFor(n)).fold(plain(n))(_.text)).distinct

  val issue: Signal[Option[FieldIssue]] =
    raw.combineLatest(revealed.signal).map((t, visible) => if visible then rule(t).left.toOption else None).distinct

  def edit(text: String): Unit =
    val before = shown.peek()
    rule(text) match
      case Right(a) if number(a) != before =>
        val sent = Typed(text, Set(before, number(a)))
        typed.setNow(Some(sent))
        // Afterwards only the number the controller really took counts: it may have rounded or refused it.
        Run.handle(onChange(a) *> IO {
          if typed.now().exists(_ eq sent) then typed.setNow(Some(Typed(text, Set(shown.peek()))))
        })
      case _ => typed.setNow(Some(Typed(text, Set(before))))

  /** Tidies an accepted text ("012," becomes "12") and reveals the issue of any other. */
  def blur(): Unit =
    val left = raw.peek()
    rule(left) match
      case Right(_) =>
        val n     = shown.peek()
        val tidy  = plain(n)
        val comma = left.contains(',') && tidy.contains('.')
        typed.setNow(Option.when(comma)(Typed(tidy.replace('.', ','), Set(n))))
        revealed.setNow(false)
      case Left(_) => revealed.setNow(true)

  /** Drops a typed text that was not accepted; the field shows the controller's number again. */
  def reset: IO[Unit] = typed.set(None) *> revealed.set(false)

  private def plain(n: BigDecimal): String = n.bigDecimal.stripTrailingZeros.toPlainString
end NumberBinding

object NumberBinding:

  /** `onChange` must lead to `value` changing, unless the controller refuses the number. */
  def apply[A: Numeric](id: String, value: Signal[A], rule: Rule[String, A])(onChange: A => IO[Any]): NumberBinding[A] =
    of(id, value, rule, a => BigDecimal(a.toString))(onChange)

  /** For a domain's own number type. */
  def of[A](id: String, value: Signal[A], rule: Rule[String, A], number: A => BigDecimal)(
      onChange: A => IO[Any]
  ): NumberBinding[A] = new NumberBinding(id, value, rule, number, onChange)

  /** What the user typed, and the controller's numbers it may stand next to. Any other number outdates it for good, also
    * when the old number comes back later.
    */
  final private class Typed(val text: String, numbers: Set[BigDecimal]):
    private var isOutdated                      = false
    def standsFor(current: BigDecimal): Boolean =
      if !numbers.contains(current) then isOutdated = true
      !isOutdated
end NumberBinding
