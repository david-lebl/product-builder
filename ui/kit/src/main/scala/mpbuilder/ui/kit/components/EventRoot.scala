package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*

/** Makes event handlers of an element see events from regions inside it.
  *
  * In kyo-ui 1.0.0-RC7 an event inside a reactive region skips the handlers of the static elements around that region:
  * it goes straight to the root element of the enclosing region. So `form.onSubmit(..)(.., saving.render(_ => button))`
  * never submits. As the root of its own region, which never changes, the element gets the event.
  */
object EventRoot:
  def apply(element: => UI): UI = Signal.initConst(true).render(_ => element)
