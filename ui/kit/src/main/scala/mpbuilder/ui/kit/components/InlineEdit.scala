package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FieldPort, Rule}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*

/** A value that turns into a text field when it is clicked, for renaming something in its place. Enter and leaving the
  * field save, Escape takes the old value back. A value the rule does not accept stays in the field with its error.
  *
  * {{{
  * InlineEdit("design-name", design.map(_.name), t("name"))(editor.rename)()
  * InlineEdit("note", order.map(_.note), t("note"), Rule.text)(save)(_.placeholder <-- t("note-add"))   // may be empty
  * InlineEdit.number("width", size.map(_.width), t("width"), Rule.decimal(min = Some(1)))(resize)(_.suffix := "mm")
  * }}}
  *
  * It takes over the font around it, so it also fits into a heading. `save` gets only accepted, changed values, and must
  * lead to `value` changing. Laminar modifiers go to the text field.
  */
object InlineEdit:

  final case class Options private[InlineEdit] (
      private[InlineEdit] val nothing: Option[Signal[String]] = None,
      private[InlineEdit] val unit: Option[Signal[String]] = None,
      private[InlineEdit] val isReadOnly: Signal[Boolean] = Val(false),
      private[InlineEdit] val format: Option[InputFormat] = None
  ):
    /** What shows in place of an empty value, e.g. "Add a note". */
    def placeholder: LiveSetting[String, Options] = LiveSetting(v => copy(nothing = Some(v)))

    /** Text after the value, e.g. `mm`. */
    def suffix: LiveSetting[String, Options] = LiveSetting(v => copy(unit = Some(v)))

    /** Only shows the value. */
    def readOnly: LiveSetting[Boolean, Options] = LiveSetting(v => copy(isReadOnly = v))

    /** Lets a number have a minus sign. */
    def negative: Options = copy(format = Some(InputFormat.signed))
  end Options

  /** What is being typed in place of `before`; `isRefused` once the user tried to save something that is not accepted. */
  final private case class Draft(before: String, text: String, isRefused: Boolean = false) derives CanEqual

  /** A text. The default rule does not let it be empty. `id` is that of the text field. */
  def apply(id: String, value: Signal[String], label: Live[String], rule: Rule[String, String] = Rule.required)(
      save: String => UIO[Any]
  )(mods: KitMod[Options]*)(using AppI18n[?]): HtmlElement =
    build(id, value, label.signal, rule, save, Options(), mods)

  /** A number, typed with a decimal comma or a dot. */
  def number[A: Numeric](id: String, value: Signal[A], label: Live[String], rule: Rule[String, A])(
      save: A => UIO[Any]
  )(mods: KitMod[Options]*)(using i18n: AppI18n[?]): HtmlElement =
    val text = value
      .combineLatest(i18n.locale)
      .map((n, locale) => if locale.code == "cs" then n.toString.replace('.', ',') else n.toString)
    build(id, text, label.signal, rule, save, Options(format = Some(InputFormat.decimal)), mods)

  private def build[A](
      id: String,
      value: Signal[String],
      label: Signal[String],
      rule: Rule[String, A],
      save: A => UIO[Any],
      defaults: Options,
      mods: Seq[KitMod[Options]]
  )(using i18n: AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(defaults, mods)
    val viewId     = s"$id-view"
    val draft      = VarRef(Option.empty[Draft])
    val nothing    = o.nothing.getOrElse(i18n.locale.map(KitLabels.of(_).notSet))

    def open(): Unit =
      val now = value.peek()
      draft.unsafeSet(Some(Draft(now, now)))

    def close(byKey: Boolean): Unit =
      draft.unsafeSet(None)
      if byKey then KitDom.focusNow(viewId)

    // Closing removes the field, which some browsers report as leaving it: by then there is no draft any more.
    def commit(byKey: Boolean): Unit = draft.now().foreach { typed =>
      if typed.text == typed.before || o.isReadOnly.peek() then close(byKey)
      else
        rule(typed.text) match
          case Left(_)         => draft.unsafeSet(Some(typed.copy(isRefused = true)))
          case Right(accepted) =>
            draft.unsafeSet(None)
            UiRuntime.run(save(accepted))
            if byKey then KitDom.focusNow(viewId)
    }

    def content: UI = UI.fragment(
      span(
        cls := "mp-inline-text",
        cls("mp-inline-none") <-- value.map(_.isBlank),
        child.text <-- shown
      )
    )
    lazy val shown = Signal.combineWithFn(value, nothing, o.unit.getOrElse(Val(""))) { (text, none, unit) =>
      if text.isBlank then none else if unit.isEmpty then text else s"$text\u00a0$unit"
    }

    def view: HtmlElement = button(
      typ    := "button",
      idAttr := viewId,
      cls    := "mp-inline-view",
      aria.label <-- FieldChrome.named(label)(_.editField(_)).combineLatest(shown).map((edit, now) => s"$edit, $now"),
      onClick --> (_ => open()),
      content,
      Icons(Icon.Pencil, 13).amend(cls := "mp-inline-cue")
    )

    def editor: HtmlElement =
      val port = FieldPort.of(
        id,
        draft.map(_.fold("")(_.text)),
        draft.map(_.filter(_.isRefused).flatMap(d => rule(d.text).left.toOption)),
        () => commit(byKey = false)
      )(text => draft.update(_.map(_.copy(text = text))))
      val config = FieldConfig(
        labelHidden = true,
        placeholder = nothing,
        trailing = o.unit.map(text => span(cls := "mp-input-addon", child.text <-- text)).toList,
        size = FieldSize.Sm
      )
      FieldChrome.shell(
        port,
        label,
        config,
        control = input(
          typ       := "text",
          inputMode := (if o.format.contains(InputFormat.decimal) then "decimal" else "text"),
          FieldChrome.control(port, label, config),
          FieldChrome.text(port, config, o.format),
          onKeyDown.filter(e => !isComposing(e)) --> { e =>
            e.key match
              case "Enter" =>
                e.preventDefault() // it would submit a form around it
                commit(byKey = true)
              case "Escape" =>
                e.preventDefault()
                e.stopPropagation() // a dialog around it stays open
                close(byKey = true)
              case _ => ()
          },
          onMountCallback { ctx =>
            ctx.thisNode.ref.focus()
            ctx.thisNode.ref.select()
          },
          extra
        )
      )
    end editor

    div(
      cls := "mp-inline-edit",
      onUnmountCallback(_ => draft.unsafeSet(None)),
      child <-- draft.map(_.isDefined).combineLatest(o.isReadOnly).distinct.map {
        case (_, true)     => span(idAttr := viewId, cls := "mp-inline-view", content)
        case (true, false) => editor
        case _             => view
      }
    )
  end build
end InlineEdit
