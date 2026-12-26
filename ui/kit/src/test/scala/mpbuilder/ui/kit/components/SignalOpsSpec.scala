package mpbuilder.ui.kit.components

import kyo.*
import kyo.test.*
import mpbuilder.ui.kit.components.SignalOps.prompt

class SignalOpsSpec extends Test[Any]:

  "prompt" - {
    "an observer sees a change made between its read and its wait well within kyo's one second" in {
      for
        a    <- Signal.initRef(0)
        b    <- Signal.initRef(0)
        seen <- Signal.initRef(-1)
        both = a.combineLatest(b).map(_ + _).prompt
        // The change happens while the observer still handles the first value: nothing waits for it yet.
        fiber <- Fiber.initUnscoped(both.observe(v => if v == 0 then a.set(5) else seen.set(v)))
        fast  <- Abort.run[Timeout](Async.timeout(500.millis)(waitFor(seen, 5)))
        _     <- fiber.interrupt
      yield assert(fast.isSuccess)
    }
  }

  private def waitFor(signal: Signal[Int], value: Int): Unit < Async =
    signal.current.map(v => if v == value then Kyo.unit else Async.sleep(5.millis).andThen(waitFor(signal, value)))
