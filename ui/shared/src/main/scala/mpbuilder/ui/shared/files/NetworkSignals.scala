package mpbuilder.ui.shared.files

import com.raquo.airstream.core.Signal
import com.raquo.airstream.state.Var
import mpbuilder.ui.ports.NetworkActivity

/** Airstream views of the transport ports. */
object NetworkSignals:

  /** The in-flight request count of `activity` (for `LoadingIndicators.networkBar`), for the page's lifetime. */
  def inFlight(activity: NetworkActivity): Signal[Int] =
    val count = Var(activity.inFlight)
    val _     = activity.subscribe(count.set)
    count.signal
