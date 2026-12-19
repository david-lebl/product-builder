package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.validation.{FieldMessage, FieldTone}
import org.scalajs.dom
import zio.*

/** Searchable multi-select combo box with tag chips, keyboard navigation, clear-all button, and [[FieldChrome]]
  * integration (label, required, tooltip, helper text, inline error, read-only, disabled, compact size).
  */
object MultiSelectComboBox:

  final case class Item[K](
      key: K,
      label: String,
      meta: Option[String] = None
  )

  final class Handle(
      val open: VarRef[Boolean],
      val query: VarRef[String],
      val active: VarRef[Int]
  ):
    def close: UIO[Unit] = open.set(false) *> query.set("")

  object Handle:
    def apply(): Handle = new Handle(VarRef(false), VarRef(""), VarRef(0))

  def of[K](
      selected: VarRef[List[K]],
      items: Seq[Item[K]],
      handle: Handle = Handle(),
      label: Option[Node] = None,
      placeholder: Option[Signal[String]] = None,
      required: Boolean = false,
      tooltip: Option[Signal[String]] = None,
      helperText: Option[Node] = None,
      error: Signal[Option[String]] = Val(None),
      clearable: Boolean = true,
      readOnly: Signal[Boolean] = Val(false),
      disabled: Signal[Boolean] = Val(false),
      size: FieldSize = FieldSize.Md,
      onChange: Option[List[K] => UIO[Unit]] = None,
      locale: Signal[Locale] = Val(Locale("en")),
      extraClass: String = ""
  )(using CanEqual[K, K]): Node =
    val inputId = FieldChrome.freshId("mp-ms")
    val msgSig  = error.map(_.map(FieldMessage(FieldTone.Error, _))).distinct
    val phSig   = placeholder.getOrElse(locale.map(l => KitLabels.of(l).selectPlaceholder))

    def setSel(next: List[K]): UIO[Unit] =
      onChange.map(_(next)).getOrElse(selected.set(next))

    def toggleKey(k: K): UIO[Unit] =
      selected.get.flatMap { cur =>
        val next = if cur.contains(k) then cur.filterNot(_ == k) else cur :+ k
        setSel(next)
      }

    def filtered(q: String): List[Item[K]] =
      val needle = ComboBox.fold(q.trim)
      if needle.isEmpty then items.toList
      else
        items.toList.filter { it =>
          ComboBox.fold(it.label).contains(needle) || it.meta.exists(m => ComboBox.fold(m).contains(needle))
        }

    def onKey(ev: dom.KeyboardEvent): UIO[Unit] =
      ev.key match
        case "ArrowDown" =>
          for
            _   <- handle.open.set(true)
            q   <- handle.query.get
            n    = filtered(q).size
            cur <- handle.active.get
            _   <- if n == 0 then ZIO.unit else handle.active.set((cur + 1) % n)
          yield ()
        case "ArrowUp" =>
          for
            q   <- handle.query.get
            n    = filtered(q).size
            cur <- handle.active.get
            _   <- if n == 0 then ZIO.unit else handle.active.set(((cur - 1) % n + n) % n)
          yield ()
        case "Enter" =>
          ev.preventDefault()
          for
            q   <- handle.query.get
            cur <- handle.active.get
            _   <- filtered(q).lift(cur).fold(ZIO.unit)(it => toggleKey(it.key))
          yield ()
        case "Escape" =>
          handle.close
        case "Backspace" =>
          for
            q   <- handle.query.get
            cur <- selected.get
            _   <- if q.isEmpty && cur.nonEmpty then setSel(cur.init) else ZIO.unit
          yield ()
        case _ => ZIO.unit

    val chipsAndInput = div(
      cls := "mp-ms-chips",
      children <-- selected.signal.combineWithFn(readOnly, disabled, locale) { (keys, ro, dis, loc) =>
        val rmLabel = KitLabels.of(loc).removeItem
        keys.flatMap(k => items.find(_.key == k)).map { it =>
          span(
            cls := "mp-ms-chip",
            span(it.label),
            if !ro && !dis then
              button(
                typ        := "button",
                cls        := "mp-ms-chip-rm",
                aria.label := s"$rmLabel ${it.label}",
                onClick.run(toggleKey(it.key)),
                Icons(Icon.Close, 11)
              )
            else emptyNode
          )
        }
      },
      input(
        cls    := "mp-ms-input",
        idAttr := inputId,
        L.value <-- handle.query.signal,
        L.placeholder <-- selected.signal.combineWithFn(phSig)((s, ph) => if s.isEmpty then ph else ""),
        L.readOnly <-- readOnly,
        L.disabled <-- disabled,
        aria.invalid <-- msgSig.map(_.isDefined.toString),
        onFocus.run(readOnly.current.zip(disabled.current).flatMap {
          case (false, false) => handle.open.set(true)
          case _              => ZIO.unit
        }),
        onInput.mapToValue.runWith(q => handle.query.set(q) *> handle.active.set(0) *> handle.open.set(true)),
        onKeyDown.runWith(onKey)
      )
    )

    val clearBtn: Node =
      if !clearable then emptyNode
      else
        div(
          display.contents,
          child <-- selected.signal.combineWithFn(readOnly, disabled, locale) { (sel, ro, dis, loc) =>
            if sel.nonEmpty && !ro && !dis then
              button(
                typ        := "button",
                cls        := "mp-input-action mp-field-clear",
                aria.label := KitLabels.of(loc).clearField,
                onClick.run(setSel(Nil) *> handle.query.set("")),
                Icons(Icon.Close, 13)
              )
            else emptyNode
          }
        )

    val dropdown: Node =
      div(
        display.contents,
        child <-- handle.open.signal.map { isOpen =>
          if !isOpen then emptyNode
          else
            div(
              display.contents,
              div(cls := "mp-action-menu-backdrop", onClick.run(handle.close)),
              div(
                cls  := "mp-ms-panel",
                role := "listbox",
                attr("aria-multiselectable") := "true",
                child <-- handle.query.signal.combineWithFn(handle.active.signal, selected.signal, locale) {
                  (q, act, sel, loc) =>
                    val opts = filtered(q)
                    if opts.isEmpty then
                      div(cls := "mp-combo-empty", span(KitLabels.of(loc).noOptions))
                    else
                      div(
                        cls := "mp-combo-scroll",
                        opts.zipWithIndex.map { case (it, idx) =>
                          val isSel    = sel.contains(it.key)
                          val isActive = idx == act
                          val classes  = List("mp-combo-option") ++
                            Option.when(isActive)("mp-combo-option-active") ++
                            Option.when(isSel)("mp-combo-option-selected")
                          button(
                            typ           := "button",
                            cls           := classes.mkString(" "),
                            role          := "option",
                            aria.selected := isSel,
                            onClick.run(toggleKey(it.key)),
                            span(
                              cls := (if isSel then "mp-dt-check-box mp-dt-check-box-checked" else "mp-dt-check-box"),
                              if isSel then "✓" else ""
                            ),
                            div(
                              cls := "mp-combo-text",
                              div(cls := "mp-combo-label", it.label),
                              it.meta.map(m => div(cls := "mp-combo-meta", m)).getOrElse(emptyNode)
                            )
                          )
                        }
                      )
                }
              )
            )
        }
      )

    div(
      cls := "mp-ms-wrap",
      FieldChrome.render(
        inputId = inputId,
        label = label,
        required = required,
        tooltip = tooltip,
        helperText = helperText,
        message = msgSig,
        size = size,
        readOnly = readOnly,
        disabled = disabled,
        locale = locale,
        extraClass = extraClass
      )(
        chipsAndInput,
        clearBtn,
        span(cls := "mp-input-addon", pointerEvents := "none", Icons(Icon.ChevronDown, 15))
      ),
      dropdown
    )
  end of
end MultiSelectComboBox
