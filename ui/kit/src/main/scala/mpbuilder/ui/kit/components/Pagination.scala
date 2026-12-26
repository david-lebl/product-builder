package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** Which part of a long list is shown, and buttons to the others. `page` counts from 0; a page after the last one
  * counts as the last.
  *
  * {{{
  * Pagination(total = 132, page, size = 25)(openPage).sizes(Seq(10, 25, 50), setSize).ui
  * }}}
  */
final case class Pagination private (
    total: Int,
    size: Int,
    page: Int,
    onPage: Int => Unit < Async,
    choices: Seq[Int],
    onSize: Int => Unit < Async
):
  /** Lets the user choose how many items a page has. */
  def sizes(options: Seq[Int], onSelect: Int => Unit < Async): Pagination = copy(choices = options, onSize = onSelect)

  def pages: Int = Pagination.pages(total, size)

  def ui(using i18n: AppI18n[?]): UI =
    if total <= 0 then UI.empty
    else
      EventRoot(i18n.locale.render { locale =>
        val labels = KitLabels.of(locale)
        val first  = page * size
        nav
          .cssClass("mp-pager")
          .aria("label", labels.pages)(
            span.cssClass("mp-pager-text")(labels.showing(first + 1, (first + size).min(total), total)),
            div.cssClass("mp-pager-controls")(
              if choices.isEmpty then UI.empty
              else
                div.cssClass("mp-pager-group")(
                  span.cssClass("mp-pager-text")(labels.perPage),
                  UI.fragment(
                    choices.map(n => Button(n.toString).ghost.extraSmall.pressed(size == n).onClick(onSize(n)).ui)*
                  )
                )
              ,
              if pages <= 1 then UI.empty
              else
                div.cssClass("mp-pager-group")(
                  Button(labels.prev).small.disabled(page <= 0).onClick(onPage(page - 1)).ui,
                  span.cssClass("mp-pager-page")(s"${page + 1} / $pages"),
                  Button(labels.next).small.disabled(page >= pages - 1).onClick(onPage(page + 1)).ui
                )
            )
          )
      })
end Pagination

object Pagination:
  def apply(total: Int, page: Int, size: Int)(onPage: Int => Unit < Async): Pagination =
    val perPage = size.max(1)
    new Pagination(total, perPage, page.max(0).min(pages(total, perPage) - 1), onPage, Nil, _ => Kyo.unit)

  private def pages(total: Int, size: Int): Int = ((total + size - 1) / size).max(1)

  /** The items of one page, as [[Pagination]] counts them. */
  def slice[A](items: Seq[A], page: Int, size: Int): Seq[A] =
    val shown = Pagination(items.size, page, size)(_ => Kyo.unit)
    items.slice(shown.page * shown.size, (shown.page + 1) * shown.size)
