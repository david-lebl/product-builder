package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.UI
import mpbuilder.ui.kit.reactive.VarRef

/** What goes into the second argument list of a kit component:
  *
  *   - an option of the component, written `_.option`, e.g. `_.required`, `_.disabled <-- busy`;
  *   - or any Laminar modifier, applied to the component's main element (the `<input>`, the `<button>`), e.g.
  *     `onClick.run(save)`, `autoComplete := "email"`, `cls := "my-place"`.
  *
  * {{{
  * TextField(email, t("email"))(_.required, _.icon := Icon.Mail, _.help <-- t("email-help"), autoComplete := "email")
  * }}}
  *
  * So the kit has options only for what it adds, and nothing Laminar can do needs a kit option.
  */
type KitMod[O] = (O => O) | UI

/** Fixed (`"Save"`) or changing over time (`t("save")`). For the arguments every use of a component gives. */
type Live[+A] = A | Signal[A]

extension [A](value: Live[A])
  private[kit] def signal: Signal[A] = value match
    case s: Signal[?] => s.asInstanceOf[Signal[A]]
    case constant     => Val(constant.asInstanceOf[A])

/** A component option with a value that is fixed once the component exists: `_.rows := 4`. */
final class Setting[A, O](set: A => O):
  def :=(value: A): O = set(value)

/** A component option that can change, like a Laminar prop: `_.disabled := true`, `_.disabled <-- busy`. */
final class LiveSetting[A, O](set: Signal[A] => O):
  def :=(value: A): O           = set(Val(value))
  def <--(source: Signal[A]): O = set(source)
  def <--(source: VarRef[A]): O = set(source.signal)

private[components] object KitMod:

  /** Applies the options in order and collects the Laminar modifiers. */
  def resolve[O](defaults: O, mods: Seq[KitMod[O]]): (O, UI) =
    val (options, plain) = mods.foldLeft((defaults, Vector.empty[UI])) { case ((o, uis), mod) =>
      mod match
        case option: Function1[?, ?] => (option.asInstanceOf[O => O](o), uis)
        case ui: Modifier[?]         => (o, uis :+ ui.asInstanceOf[UI])
    }
    (options, UI.fragment(plain*))
