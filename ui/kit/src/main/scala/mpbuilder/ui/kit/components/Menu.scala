package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

/** A button that opens a list of actions.
  *
  * {{{
  * Menu(t("actions"))(
  *   MenuItem(t("edit"))(_.icon := Icon.Pencil, onClick.run(edit)),
  *   MenuDivider,
  *   MenuItem(t("delete"))(_.danger, onClick.run(delete))
  * )
  * Menu(t("more"))(_.trigger(IconButton(Icon.More, t("more"))(_.small)), MenuItem(…)(…))
  * }}}
  *
  * The arrow keys, Home, End and the first letter of an item move in the list, Enter and Space choose, Escape and Tab
  * close it.
  */
object Menu:

  final case class Options private[Menu] (
      private[Menu] val buttonMods: Seq[KitMod[Button.Options]] = Nil,
      private[Menu] val ownTrigger: Option[HtmlElement] = None,
      private[Menu] val isAtEnd: Boolean = false
  ):
    /** Options of the button, e.g. `_.button(_.ghost, _.icon := Icon.User)`. It is a small secondary one by default. */
    def button(mods: KitMod[Button.Options]*): Options = copy(buttonMods = buttonMods ++ mods)

    /** Another control in place of the button. */
    def trigger(control: HtmlElement): Options = copy(ownTrigger = Some(control))

    /** Aligned with the right edge of the button instead of the left one. */
    def alignEnd: Options = copy(isAtEnd = true)

  /** `label` is the text of the button and the name of the list. */
  def apply(label: Live[String])(parts: KitMod[Options]*): HtmlElement =
    val (o, items) = KitMod.resolve(Options(), parts)
    val open       = VarRef(false)
    val trigger    = o.ownTrigger.getOrElse {
      val defaults = Seq[KitMod[Button.Options]](_.small, _.iconEnd := Icon.ChevronDown, cls := "mp-menu-btn")
      Button(label)((defaults ++ o.buttonMods)*)
    }

    def list: HtmlElement = div(
      cls  := "mp-popup mp-menu",
      cls  := (if o.isAtEnd then "mp-popup-end" else ""),
      role := "menu",
      aria.label <-- label.signal,
      items,
      onKeyDown --> (ev => onKey(ev, open)),
      // After the item's own handler. What that has opened gives the focus back to the button later.
      onClick.filter(ev => itemOf(ev.target).isDefined).run(open.set(false)),
      Overlay.popup(open.set(false), trigger.ref)
    )

    lazy val wrap: HtmlElement = div(
      cls := "mp-popup-wrap",
      trigger.amend(
        ariaAttr("haspopup") := "menu",
        aria.expanded <-- open.signal,
        onClick.run(open.update(!_)),
        onKeyDown.filter(ev => !open.now() && (ev.key == "ArrowDown" || ev.key == "ArrowUp")).preventDefault --> { ev =>
          open.unsafeSet(true)
          if ev.key == "ArrowUp" then itemsOf(wrap.ref).lastOption.foreach(_.focus())
        }
      ),
      UI.when(open.signal)(list)
    )
    wrap
  end apply

  private def itemOf(target: dom.EventTarget): Option[dom.Element] = target match
    case element: dom.Element => Option(element.closest("[role='menuitem']"))
    case _                    => None

  private def itemsOf(root: dom.Element): List[dom.HTMLElement] =
    root.querySelectorAll("[role='menuitem']").toList.map(_.asInstanceOf[dom.HTMLElement])

  private def onKey(ev: dom.KeyboardEvent, open: VarRef[Boolean]): Unit =
    val all    = itemsOf(ev.currentTarget.asInstanceOf[dom.Element])
    val at     = all.indexWhere(_ eq dom.document.activeElement)
    val target = Keyboard.of(ev) match
      case Keyboard.ArrowDown                                           => all.lift(at + 1).orElse(all.headOption)
      case Keyboard.ArrowUp                                             => all.lift(at - 1).orElse(all.lastOption)
      case Keyboard.Home                                                => all.headOption
      case Keyboard.End                                                 => all.lastOption
      case Keyboard.Char(c) if !ev.ctrlKey && !ev.metaKey && !ev.altKey =>
        (all.drop(at + 1) ++ all.take(at + 1)).find(_.textContent.trim.toLowerCase.startsWith(c.toString.toLowerCase))
      case _ => None
    target.foreach { item =>
      ev.preventDefault()
      item.focus()
    }
    ev.key match
      // Closing puts the focus on the button; the browser then moves it on from there.
      case "Tab" => open.unsafeSet(false)
      // Space clicks a button by itself, but not a link.
      case " " if all.lift(at).exists(_.tagName == "A") =>
        ev.preventDefault()
        all(at).click()
      case _ => ()
  end onKey
end Menu

/** An action in a [[Menu]]. What it does is a plain Laminar modifier: `onClick.run(edit)`. */
object MenuItem:

  final case class Options private[MenuItem] (
      private[MenuItem] val glyph: Option[Icon] = None,
      private[MenuItem] val meaning: Option[Tone] = None,
      private[MenuItem] val off: Signal[Boolean] = Val(false),
      private[MenuItem] val link: Option[Signal[String]] = None
  ):
    def icon: Setting[Icon, Options] = Setting(v => copy(glyph = Some(v)))
    def tone: Setting[Tone, Options] = Setting(v => copy(meaning = Some(v)))

    /** For an action that deletes or cancels something. */
    def danger: Options = tone := Tone.Danger

    /** Dimmed and without effect. The arrow keys still reach it, so that screen readers can tell it exists. */
    def disabled: LiveSetting[Boolean, Options] = LiveSetting(v => copy(off = v))

    /** Makes it a link to a page. */
    def href: LiveSetting[String, Options] = LiveSetting(v => copy(link = Some(v)))

  /** Not an element but what makes one: the list is built at each opening. */
  def apply(label: Live[String])(mods: KitMod[Options]*): UI =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val content    = UI.fragment(
      cls  := "mp-menu-item",
      cls  := o.meaning.fold("")(_.cssClass),
      role := "menuitem",
      aria.disabled <-- o.off,
      onClick.useCapture.compose(_.withCurrentValueOf(o.off).collect { case (ev, true) => ev }) --> { ev =>
        ev.preventDefault()
        ev.stopImmediatePropagation()
      },
      extra
    )
    UI.deferred(o.link match
      case Some(url) =>
        a(href <-- url, o.glyph.fold(UI.empty)(Icons(_, 16)), span(child.text <-- label.signal), content)
      case None =>
        button(typ := "button", o.glyph.fold(UI.empty)(Icons(_, 16)), span(child.text <-- label.signal), content))
end MenuItem

/** A line between groups of items in a [[Menu]]. */
val MenuDivider: UI = UI.deferred(div(cls := "mp-menu-divider", role := "separator"))
