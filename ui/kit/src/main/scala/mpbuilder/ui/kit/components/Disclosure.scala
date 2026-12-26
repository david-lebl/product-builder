package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon

/** A title that shows and hides its content, for details most users do not need.
  *
  * {{{
  * Disclosure("line-price", t("price-breakdown"), open, toggle)(breakdown).count(4).ui
  * Accordion(faq.map(q => Disclosure.in(openRef, q.id, q.title)(q.answer)))
  * }}}
  */
final case class Disclosure private (
    id: String,
    title: Prop[String],
    open: Boolean,
    toggle: Unit < Async,
    content: () => UI,
    countText: Option[Int]
):
  def count(n: Int): Disclosure = copy(countText = Some(n))

  def ui: UI =
    val bodyId = s"$id-content"
    div.cssClass(if open then "mp-disclosure mp-disclosure-open" else "mp-disclosure")(
      button.notSubmit
        .id(id)
        .cssClass("mp-disclosure-btn")
        .aria("expanded", open.toString)
        .aria("controls", bodyId)
        .onClick(toggle)(
          span.cssClass("mp-disclosure-chevron")(Icons(Icon.ChevronRight, 15)),
          span.cssClass("mp-disclosure-title")(title.asText),
          countText.fold(UI.empty)(n => span(n.toString).cssClass("mp-tab-count"))
        ),
      if open then div.id(bodyId).cssClass("mp-disclosure-body").role("region").aria("labelledby", id)(content())
      else UI.empty
    )
end Disclosure

object Disclosure:
  /** `id` must be unique on the page. `content` is built only while it is open. */
  def apply(id: String, title: Prop[String], open: Boolean, toggle: => Unit < Async)(content: => UI): Disclosure =
    new Disclosure(id, title, open, Sync.defer(toggle), () => content, None)

  /** One of several whose open ones are kept in `openIds` under their ids. */
  def in(openIds: SignalRef[Set[String]], id: String, title: Prop[String])(content: => UI): UI =
    import SignalOps.mapDistinct
    openIds
      .mapDistinct(_.contains(id))
      .render(open =>
        Disclosure(
          id,
          title,
          open,
          openIds.updateAndGet(ids => if ids.contains(id) then ids - id else ids + id).unit
        )(content).ui
      )

/** [[Disclosure]]s below each other in one frame, e.g. frequent questions. Each opens on its own. */
object Accordion:
  def apply(parts: UI*): UI = div.cssClass("mp-accordion")(UI.fragment(parts*))
