package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort

/** Tabs: one of several views of the same thing. The keyboard stops once, at the active tab; the arrow keys, Home and
  * End move to another one and show it.
  *
  * {{{
  * // with the content: built when its tab is chosen
  * Tabs(FieldPort.over("order-tab", tab), t("order-parts"))(OrderTab.values.toSeq, x => t(x.key))(
  *   _.count(x => counts.map(_.get(x))),
  *   _.panels { case OrderTab.Items => items; case OrderTab.Files => files }
  * )
  * // without: the page shows the content where it wants to
  * div(Tabs.panel("order-tab"), child <-- tab.signal.map(contentOf))
  * }}}
  */
object Tabs:

  final case class Options[A] private[Tabs] (
      private[Tabs] val isCompact: Boolean = false,
      private[Tabs] val counts: Option[A => Live[Option[Int]]] = None,
      private[Tabs] val content: Option[A => UI] = None
  ):
    /** Smaller tabs, e.g. inside a side pane. */
    def compact: Options[A] = copy(isCompact = true)

    /** A number next to the tab's name; `None` shows nothing. */
    def count(of: A => Live[Option[Int]]): Options[A] = copy(counts = Some(of))

    /** The content of each tab, below the tabs. It is dropped when another tab is chosen. */
    def panels(of: A => UI): Options[A] = copy(content = Some(of))
  end Options

  /** `active` is the chosen tab (`FieldPort.over` for a `Ref`); its owner may refuse a change. `label` says what the
    * tabs have in common, for screen readers.
    */
  def apply[A](active: FieldPort[A], label: Live[String])(values: Live[Seq[A]], text: A => Live[String])(
      mods: KitMod[Options[A]]*
  ): HtmlElement =
    val (o, extra) = KitMod.resolve(Options[A](), mods)
    val offered    = values.signal
    val current    = active.raw.distinct
    // The tab the keyboard stops at: the first one while none of the offered ones is active.
    val stop = offered.combineLatest(current).map((all, on) => all.find(_ == on).orElse(all.headOption)).distinct

    def tabId(value: A): String = s"${active.id}-tab-${offered.peek().indexOf(value)}"

    def go(value: A): Unit =
      active.edit(value)
      if current.peek() == value then KitDom.focusNow(tabId(value))

    def onKey(value: A)(e: org.scalajs.dom.KeyboardEvent): Unit =
      val all    = offered.peek()
      val at     = all.indexOf(value)
      val target = Keyboard.of(e) match
        case Keyboard.ArrowRight => Some((at + 1) % all.size)
        case Keyboard.ArrowLeft  => Some((at - 1 + all.size) % all.size)
        case Keyboard.Home       => Some(0)
        case Keyboard.End        => Some(all.size - 1)
        case _                   => None
      target.foreach { to =>
        e.preventDefault()
        go(all(to))
      }

    def tab(value: A): HtmlElement =
      val isActive = current.map(_ == value).distinct
      button(
        typ  := "button",
        role := "tab",
        idAttr <-- offered.map(all => s"${active.id}-tab-${all.indexOf(value)}"),
        cls           := (if o.isCompact then "mp-tab mp-tab-sm" else "mp-tab"),
        aria.controls := panelId(active.id),
        aria.selected <-- isActive,
        tabIndex <-- stop.map(s => if s.contains(value) then 0 else -1),
        onClick --> (_ => active.edit(value)),
        onKeyDown --> onKey(value),
        span(child.text <-- text(value).signal),
        o.counts.fold(UI.empty)(of =>
          child.maybe <-- of(value).signal.distinct
            .map(_.map(n => CountBadge(n)(_.showZero, _.tone <-- isActive.map(if _ then Tone.Info else Tone.Neutral))))
        )
      )

    val bar = div(
      cls  := (if o.isCompact then "mp-tabs mp-tabs-sm" else "mp-tabs"),
      role := "tablist",
      aria.label <-- label.signal,
      children <-- offered.split(identity)((value, _, _) => tab(value)),
      extra
    )
    // The panel takes its name from here: which tab is active may change without the panel.
    val name =
      span(hidden := true, idAttr := nameId(active.id), child.text <-- current.flatMapSwitch(on => text(on).signal))
    o.content match
      case None =>
        bar.amend(name)
      case Some(of) =>
        div(
          cls := "mp-tabs-box",
          bar,
          name,
          div(cls := "mp-tabs-panel", panel(active.id), child <-- current.map(value => contents(of(value))))
        )
  end apply

  /** Marks the element that shows the content of the tabs with this id, when the page renders it itself. */
  def panel(id: String): UI = UI.fragment(
    idAttr          := panelId(id),
    role            := "tabpanel",
    aria.labelledBy := nameId(id)
  )

  private def panelId(id: String): String = s"$id-panel"
  private def nameId(id: String): String  = s"$id-name"
end Tabs
