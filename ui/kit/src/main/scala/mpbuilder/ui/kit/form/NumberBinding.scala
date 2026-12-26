package mpbuilder.ui.kit.form

import com.raquo.airstream.core.Signal
import mpbuilder.ui.kit.dsl.{combineLatest, peek}
import mpbuilder.ui.kit.reactive.{UiRuntime, VarRef}
import zio.*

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
    onChange: A => UIO[Any]
) extends FieldPort[String]:
  import NumberBinding.Typed

  private val typed: VarRef[Option[Typed]] = VarRef(None)
  private val revealed: VarRef[Boolean]    = VarRef(false)
  private val shown: Signal[BigDecimal]    = value.map(number)

  val raw: Signal[String] =
    typed.signal.combineLatest(shown).map((t, n) => t.filter(_.standsFor(n)).fold(plain(n))(_.text)).distinct

  val issue: Signal[Option[FieldIssue]] =
    raw.combineLatest(revealed.signal).map((t, visible) => if visible then rule(t).left.toOption else None).distinct

  def edit(text: String): Unit =
    val before = shown.peek()
    rule(text) match
      case Right(a) if number(a) != before =>
        val sent = Typed(text, None)
        typed.unsafeSet(Some(sent))
        // Only the number the controller really took counts, once it has: it may round or refuse it.
        UiRuntime.run(
          onChange(a).ensuring(ZIO.succeed {
            if typed.now().exists(_ eq sent) then typed.unsafeSet(Some(Typed(text, Some(shown.peek()))))
          })
        )
      case _ => typed.unsafeSet(Some(Typed(text, Some(before))))

  /** Tidies an accepted text ("012," becomes "12") and reveals the issue of any other. */
  def blur(): Unit =
    val left = raw.peek()
    rule(left) match
      case Right(_) =>
        val n     = shown.peek()
        val tidy  = plain(n)
        val comma = left.contains(',') && tidy.contains('.')
        typed.unsafeSet(Option.when(comma)(Typed(tidy.replace('.', ','), Some(n))))
        revealed.unsafeSet(false)
      case Left(_) => revealed.unsafeSet(true)

  /** Drops a typed text that was not accepted; the field shows the controller's number again. */
  def reset: UIO[Unit] = typed.set(None) *> revealed.set(false)

  private def plain(n: BigDecimal): String = n.bigDecimal.stripTrailingZeros.toPlainString
end NumberBinding

object NumberBinding:

  /** `onChange` must lead to `value` changing, unless the controller refuses the number. */
  def apply[A: Numeric](id: String, value: Signal[A], rule: Rule[String, A])(
      onChange: A => UIO[Any]
  ): NumberBinding[A] =
    of(id, value, rule, a => BigDecimal(a.toString))(onChange)

  /** For a domain's own number type. */
  def of[A](id: String, value: Signal[A], rule: Rule[String, A], number: A => BigDecimal)(
      onChange: A => UIO[Any]
  ): NumberBinding[A] = new NumberBinding(id, value, rule, number, onChange)

  /** What the user typed, and the controller's number it stands next to; `None` while the controller takes the typed one.
    * Any other number outdates it for good, also when the old number comes back later.
    */
  final private class Typed(val text: String, number: Option[BigDecimal]):
    private var isOutdated                      = false
    def standsFor(current: BigDecimal): Boolean =
      if number.exists(_ != current) then isOutdated = true
      !isOutdated
end NumberBinding
