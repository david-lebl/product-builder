package mpbuilder.ui.kit.form

import java.util.concurrent.atomic.AtomicReference
import kyo.*

/** Binds a `NumberField` to a number that a controller owns and that has no "submit": every accepted text goes to the
  * controller at once, and the controller's own changes (a preset, undo) show in the field. Made by [[NumberBindings]].
  *
  * The typed text stays as it is ("12,", empty, out of range) for as long as the controller's number does not change
  * otherwise. The controller never gets a number the rule does not accept, so it keeps the last accepted one. An issue
  * shows after the user leaves the field, and follows every edit from then on.
  */
final class NumberBinding[A] private[form] (
    val id: String,
    value: Signal[A],
    rule: Rule[String, A],
    number: A => BigDecimal,
    onChange: A => Unit < Async,
    state: NumberBinding.State
) extends FieldPort[String]:
  import NumberBinding.Typed
  import state.{revealed, typed}

  private val shown: Signal[BigDecimal] = value.map(number(_))

  val raw: Signal[String] =
    typed.combineLatest(shown).map((t, n) => t.filter(_.standsFor(n)).fold(text(n))(_.text))

  val issue: Signal[Option[FieldIssue]] =
    raw.combineLatest(revealed).map((t, visible) => if visible then rule(t).failure.toOption else None)

  def edit(text: String): Unit < Async =
    shown.current.map { before =>
      rule(text) match
        case Result.Success(a) if number(a) != before =>
          for
            _ <- typed.set(Some(Typed(text, Set(before, number(a)))))
            _ <- onChange(a)
            // The controller may have rounded or refused the number.
            now <- shown.current
            _   <- typed.set(Some(Typed(text, Set(now))))
          yield ()
        case _ => typed.set(Some(Typed(text, Set(before))))
    }

  /** Tidies an accepted text ("012," becomes "12") and reveals the issue of any other. */
  def blur: Unit < Async =
    raw.current.map { left =>
      rule(left) match
        case Result.Success(_) =>
          shown.current.map { n =>
            val tidy  = text(n)
            val comma = left.contains(',') && tidy.contains('.')
            typed.set(Option.when(comma)(Typed(tidy.replace('.', ','), Set(n)))).andThen(revealed.set(false))
          }
        case _ => revealed.set(true)
    }

  /** Drops a typed text that was not accepted; the field shows the controller's number again. */
  def reset: Unit < Sync = state.reset

  private def text(n: BigDecimal): String = n.bigDecimal.stripTrailingZeros.toPlainString
end NumberBinding

private[form] object NumberBinding:

  /** What the user typed, and the controller's numbers it may stand next to. Any other number outdates it for good, also
    * when the old number comes back later.
    */
  final case class Typed(text: String, numbers: Set[BigDecimal]):
    @volatile private var outdated              = false
    def standsFor(current: BigDecimal): Boolean =
      if !numbers.contains(current) then outdated = true
      !outdated
  object Typed:
    given CanEqual[Typed, Typed] = CanEqual.derived

  final class State(val owner: Any):
    val typed: SignalRef[Option[Typed]] = ref(None)
    val revealed: SignalRef[Boolean]    = ref(false)
    def reset: Unit < Sync              = typed.set(None).andThen(revealed.set(false))

    // Bindings are made in render functions, which cannot run effects; creating a ref has no other effect.
    private def ref[A](initial: A)(using CanEqual[A, A]): SignalRef[A] =
      import AllowUnsafe.embrace.danger
      SignalRef.Unsafe.init(initial).safe
end NumberBinding

/** The [[NumberBinding]]s of one page or controller, which creates it once and keeps it.
  *
  * {{{
  * val width = ctrl.numbers("width", size.map(_.width), Rule.decimal(min = Some(1)))(w => ctrl.resize(w))
  * NumberField(width, t("width")).suffix("mm").ui
  * }}}
  *
  * It keeps the typed texts by field id, so a binding may be made where its field renders. That needs a place outside
  * the view: kyo-ui builds the content of a region again for EVERY event in it, and state made there would be lost.
  */
final class NumberBindings:
  private val states = AtomicReference(Map.empty[String, NumberBinding.State])

  /** `onChange` must lead to `value` changing, unless the controller refuses the number. `owner` is what the number
    * belongs to when one field shows several things in turn, e.g. the selected element: another owner starts without the
    * typed text of the last one.
    */
  def apply[A](id: String, value: Signal[A], rule: Rule[String, A], owner: Any = ())(
      onChange: A => Unit < Async
  )(using Numeric[A]): NumberBinding[A] =
    of(id, value, rule, a => BigDecimal(a.toString), owner)(onChange)

  /** For a domain's own number type. */
  def of[A](id: String, value: Signal[A], rule: Rule[String, A], number: A => BigDecimal, owner: Any = ())(
      onChange: A => Unit < Async
  ): NumberBinding[A] =
    val state = states.updateAndGet { all =>
      if all.get(id).exists(_.owner.equals(owner)) then all else all.updated(id, NumberBinding.State(owner))
    }(id)
    new NumberBinding(id, value, rule, number, onChange, state)

  /** Drops every typed text that was not accepted, e.g. when the page loads something else. */
  def reset: Unit < Sync = Sync.defer(Kyo.foreachDiscard(states.get.values.toSeq)(_.reset))
end NumberBindings
