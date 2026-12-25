package mpbuilder.ui.kit.components

import kyo.*

/** State of one rendered component that nobody outside needs, e.g. "password shown". It starts again whenever the parent
  * re-renders, so anything worth keeping belongs to the page's state instead.
  */
private[components] object LocalState:
  def apply[A](initial: A)(using CanEqual[A, A]): SignalRef[A] =
    // Creating a ref has no other effect, and components are built in render functions, which cannot run effects.
    import AllowUnsafe.embrace.danger
    SignalRef.Unsafe.init(initial).safe
