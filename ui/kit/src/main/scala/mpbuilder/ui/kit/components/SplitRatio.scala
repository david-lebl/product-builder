package mpbuilder.ui.kit.components

import com.raquo.airstream.core.Signal
import kyo.{<, Frame, Sync}
import mpbuilder.ui.kit.state.Ref

/** The master/detail split ratio of each [[DataTable]], keyed by its `tableId`: the width of the master (table) pane
  * in percent of the split surface, clamped to [[MinPct]]–[[MaxPct]].
  *
  * Page-lifetime state, so a ratio the user picks for one table (drag, keyboard or double-click reset) sticks when
  * they select another row or come back to that table, without affecting the others. The browser glue restores saved
  * ratios on boot via [[restore]] and installs a [[persistWith]] hook that writes every change to `localStorage`.
  */
object SplitRatio:

  val MinPct: Int     = 28
  val MaxPct: Int     = 72
  val DefaultPct: Int = 52

  /** Keyboard resize step, in percent. */
  val StepPct: Int = 5

  def clamp(pct: Int): Int = pct.max(MinPct).min(MaxPct)

  private val ref: Ref[Map[String, Int]] = Ref.make(Map.empty)

  private var persist: (String, Int) => Unit = (_, _) => ()

  /** Current master-pane width of table `key` in percent; emits only when that table's ratio changes. */
  def current(key: String): Signal[Int] = ref.signal.map(_.getOrElse(key, DefaultPct)).distinct

  /** Sets the ratio of table `key` (clamped) and hands it to the persistence hook. */
  def set(key: String, pct: Int)(using Frame): Unit < Sync =
    val v = clamp(pct)
    ref.update(_.updated(key, v)).andThen(Sync.defer(persist(key, v)))

  def adjust(key: String, deltaPct: Int)(using Frame): Unit < Sync =
    ref.get.map(m => set(key, m.getOrElse(key, DefaultPct) + deltaPct))

  def reset(key: String)(using Frame): Unit < Sync = set(key, DefaultPct)

  /** Boot-time restore of saved ratios; does not re-persist them. */
  def restore(saved: Map[String, Int])(using Frame): Unit < Sync =
    ref.update(_ ++ saved.view.mapValues(clamp))

  /** Installs the persistence hook called with every ratio [[set]] afterwards. */
  def persistWith(hook: (String, Int) => Unit): Unit = persist = hook
