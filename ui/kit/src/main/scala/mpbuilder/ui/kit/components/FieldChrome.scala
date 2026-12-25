package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, FieldIssue, LinkedField}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

enum FieldSize derives CanEqual:
  /** 32px: toolbars, table filters, dense inspectors. */
  case Sm

  /** 40px: regular forms. */
  case Md

  /** 48px: the one input a page is about. */
  case Lg

  def cssSuffix: String = this match
    case Sm => "-sm"
    case Md => ""
    case Lg => "-lg"

/** What a form control edits: where its value comes from, where edits go, and the issue to show. `commit` runs when an
  * edit is complete without leaving the control (Enter, a step of a number).
  */
final case class Binding[V](
    id: String,
    value: Signal[V],
    set: V => UIO[Unit],
    blur: UIO[Unit] = ZIO.unit,
    issue: Signal[Option[FieldIssue]] = Val(None),
    commit: UIO[Unit] = ZIO.unit
)

object Binding:
  def field[V](field: Field[V, ?]): Binding[V] =
    Binding(field.id, field.raw.signal, field.set, field.touch, field.visibleIssue)

  def linked(link: LinkedField[?]): Binding[String] =
    Binding(link.field.id, link.field.raw.signal, link.edit, link.leave, link.field.visibleIssue, link.commit)

  def ref[V](ref: VarRef[V], id: String): Binding[V] = Binding(id, ref.signal, ref.set)

  /** A value that is always there, for a control that could also show none. */
  private[components] def total[V](binding: Binding[V]): Binding[Option[V]] =
    Binding(binding.id, binding.value.map(Some(_)), ZIO.foreachDiscard(_)(binding.set), binding.blur, binding.issue)

/** The settings every form control has, set through [[FieldBuilder]]. */
final case class FieldSettings(
    label: Option[Signal[String]] = None,
    required: Signal[Boolean] = Val(false),
    tooltip: Option[Signal[String]] = None,
    helper: Option[Signal[String]] = None,
    keepHelperOnIssue: Boolean = false,
    issue: Option[Signal[Option[FieldIssue]]] = None,
    disabled: Signal[Boolean] = Val(false),
    readOnly: Signal[Boolean] = Val(false),
    size: FieldSize = FieldSize.Md,
    ariaLabel: Option[Signal[String]] = None,
    extraClass: String = ""
)

/** The fluent setters shared by all form controls; each returns a changed copy of the builder. */
trait FieldBuilder[Self]:

  protected def settings: FieldSettings
  protected def withSettings(settings: FieldSettings): Self

  def label(text: Text): Self = withSettings(settings.copy(label = Some(Live.signal(text))))

  /** Marks the field as required (`*`, `aria-required`). Whether blank input passes is up to the field's rule. */
  def required: Self                               = requiredWhen(true)
  def requiredWhen(condition: Live[Boolean]): Self = withSettings(settings.copy(required = Live.signal(condition)))

  /** Explanation behind a `(?)` next to the label. */
  def tooltip(text: Text): Self = withSettings(settings.copy(tooltip = Some(Live.signal(text))))

  /** Hint under the control; an issue takes its place unless [[keepHelperOnIssue]]. */
  def helper(text: Text): Self = withSettings(settings.copy(helper = Some(Live.signal(text))))
  def keepHelperOnIssue: Self  = withSettings(settings.copy(keepHelperOnIssue = true))

  /** Shows this issue instead of the bound field's own. */
  def issue(issue: Live[Option[FieldIssue]]): Self = withSettings(settings.copy(issue = Some(Live.signal(issue))))

  def disabled(condition: Live[Boolean] = true): Self =
    withSettings(settings.copy(disabled = Live.signal(condition)))
  def readOnly(condition: Live[Boolean] = true): Self =
    withSettings(settings.copy(readOnly = Live.signal(condition)))

  def size(size: FieldSize): Self = withSettings(settings.copy(size = size))
  def small: Self                 = size(FieldSize.Sm)
  def large: Self                 = size(FieldSize.Lg)

  /** The accessible name of a control without a visible label. */
  def ariaLabel(text: Text): Self = withSettings(settings.copy(ariaLabel = Some(Live.signal(text))))

  /** An additional class on the field's root element. */
  def extraClass(name: String): Self = withSettings(settings.copy(extraClass = name))

/** What surrounds every form control: label row, bordered box, and a footer with the issue, the helper and a counter.
  *
  * All of it mounts once. The issue is `$id-error`, the helper `$id-helper`, the tooltip `$id-tooltip`.
  */
object FieldChrome:

  /** The whole field. `box` is the content of the bordered box: the native control ([[control]]) and its add-ons.
    * `counter` is the current and the maximal length.
    */
  def render(
      id: String,
      settings: FieldSettings,
      issue: Signal[Option[FieldIssue]],
      counter: Option[Signal[(Int, Int)]] = None,
      boxClass: String = ""
  )(box: Mod[HtmlElement]*)(using AppI18n[?]): HtmlElement =
    val shown = effectiveIssue(settings, issue)
    div(
      cls := "mp-field",
      cls := settings.extraClass,
      head(id, settings),
      div(
        cls := s"mp-input-box ${boxClass}",
        cls := (if settings.size == FieldSize.Md then "" else s"mp-input-box${settings.size.cssSuffix}"),
        cls("mp-input-box-invalid") <-- shown.map(_.isDefined),
        cls("mp-input-box-disabled") <-- settings.disabled,
        cls("mp-input-box-readonly") <-- settings.readOnly,
        box
      ),
      foot(id, settings, shown, counter)
    )

  /** A field of several controls (radios, checkboxes) without the box: `content` sits in an element with the field's id
    * and the role `groupRole`, named by the label. `blur` runs when the focus leaves the group.
    */
  def group(id: String, settings: FieldSettings, issue: Signal[Option[FieldIssue]], groupRole: String, blur: UIO[Unit])(
      content: Mod[HtmlElement]*
  )(using AppI18n[?]): HtmlElement =
    val shown = effectiveIssue(settings, issue)
    div(
      cls := "mp-field",
      cls := settings.extraClass,
      head(id, settings, ofGroup = true),
      div(
        idAttr := id,
        role   := groupRole,
        settings.label.map(_ => attr("aria-labelledby") := s"$id-label"),
        settings.ariaLabel.map(aria.label <-- _),
        Option.when(groupRole == "radiogroup")(
          Seq[Mod[HtmlElement]](
            attr("aria-required") <-- settings.required.map(_.toString),
            attr("aria-invalid") <-- shown.map(_.isDefined.toString)
          )
        ),
        describedBy(id, settings, shown),
        onFocusLeave(blur),
        content
      ),
      foot(id, settings, shown, None)
    )

  /** Runs `program` when the focus moves out of the element (not between controls inside). */
  private[components] def onFocusLeave(program: => UIO[Unit]): Mod[HtmlElement] =
    eventProp[dom.FocusEvent]("focusout")
      .filter { ev =>
        val from = ev.currentTarget.asInstanceOf[dom.Element]
        ev.relatedTarget match
          case to: dom.Node => !from.contains(to)
          case _            => true
      }
      .run(program)

  /** Id, accessible name & description, `required`, `invalid` and `disabled` state of the native control. */
  def control(
      id: String,
      settings: FieldSettings,
      issue: Signal[Option[FieldIssue]]
  ): Mod[HtmlElement] =
    val shown = effectiveIssue(settings, issue)
    Seq(
      idAttr := id,
      L.disabled <-- settings.disabled,
      attr("aria-required") <-- settings.required.map(_.toString),
      attr("aria-invalid") <-- shown.map(_.isDefined.toString),
      describedBy(id, settings, shown),
      settings.ariaLabel.map(aria.label <-- _).getOrElse(emptyMod)
    )

  /** `aria-describedby` naming the issue and the helper while they are there. */
  def describedBy(id: String, settings: FieldSettings, shown: Signal[Option[FieldIssue]]): Mod[HtmlElement] =
    attr("aria-describedby") <-- shown
      .map(current =>
        List(
          Option.when(current.isDefined)(s"$id-error"),
          Option.when(settings.helper.isDefined && (current.isEmpty || settings.keepHelperOnIssue))(s"$id-helper")
        ).flatten.mkString(" ")
      )
      .distinct

  def effectiveIssue(settings: FieldSettings, issue: Signal[Option[FieldIssue]]): Signal[Option[FieldIssue]] =
    settings.issue.getOrElse(issue).distinct

  /** The label row, or nothing for a field with neither label nor tooltip. */
  def head(id: String, settings: FieldSettings, ofGroup: Boolean = false)(using AppI18n[?]): Mod[HtmlElement] =
    Option.when(settings.label.isDefined || settings.tooltip.isDefined)(
      div(
        cls := s"mp-field-label mp-field-label${settings.size.cssSuffix}",
        settings.label.map { text =>
          val content = Seq[Mod[HtmlElement]](
            idAttr := s"$id-label",
            cls    := "mp-field-label-text",
            span(child.text <-- text),
            requiredMark(settings)
          )
          if ofGroup then div(content) else L.label(forId := id, content)
        },
        settings.tooltip.map(text => Tooltip.help(s"$id-tooltip", text))
      )
    )

  private[components] def requiredMark(settings: FieldSettings): HtmlElement =
    span(cls := "mp-field-required", aria.hidden := true, "*", hidden <-- settings.required.map(!_))

  /** The issue, the helper and the counter. */
  def foot(
      id: String,
      settings: FieldSettings,
      shown: Signal[Option[FieldIssue]],
      counter: Option[Signal[(Int, Int)]]
  )(using AppI18n[?]): Mod[HtmlElement] =
    div(
      cls := "mp-field-foot",
      div(
        cls := "mp-field-messages",
        child.maybe <-- shown.map(_.map(issueLine(id, _))),
        settings.helper.map(text =>
          div(
            idAttr := s"$id-helper",
            cls    := "mp-field-helper",
            hidden <-- shown.map(_.isDefined && !settings.keepHelperOnIssue),
            child.text <-- text
          )
        )
      ),
      counter.map(count =>
        span(
          cls := "mp-field-counter",
          cls("mp-field-counter-over") <-- count.map(_ > _),
          child.text <-- count.map((length, max) => s"$length / $max")
        )
      )
    )

  private def issueLine(id: String, issue: FieldIssue)(using AppI18n[?]): HtmlElement =
    div(
      idAttr := s"$id-error",
      cls    := "mp-field-error",
      role   := "alert",
      Icons(Icon.AlertTriangle, 13),
      span(child.text <-- FieldIssue.text(issue))
    )
