package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** Which part of a long list shows: page `index` (from 0) of pages with `size` items. */
final case class Paging(index: Int = 0, size: Int = 10) derives CanEqual:

  def pageCount(total: Int): Int = ((total + size.max(1) - 1) / size.max(1)).max(1)

  /** This page, or the last one when the list has become shorter. */
  def within(total: Int): Paging = copy(index = index.max(0).min(pageCount(total) - 1))

  def slice[A](items: Seq[A]): Seq[A] =
    val start = within(items.size).index * size
    items.slice(start, start + size)

/** Previous, next and numbered pages, the page size and "11–20 of 57". Nothing shows while there are no items.
  *
  * {{{
  * Pagination(FieldPort.over("orders-page", paging), orders.map(_.size))(_.sizes := Seq(20, 50))
  * }}}
  */
object Pagination:

  final case class Options private[Pagination] (private[Pagination] val pageSizes: Seq[Int] = Seq(10, 25, 50)):
    /** The page sizes to choose from; none hides the choice. */
    def sizes: Setting[Seq[Int], Options] = Setting(v => copy(pageSizes = v))

  def apply(port: FieldPort[Paging], total: Live[Int])(mods: KitMod[Options]*)(using i18n: AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val count      = total.signal
    val paging     = port.raw.combineLatest(count).map((p, n) => p.within(n)).distinct
    val pages      = paging.combineLatest(count).map((p, n) => p.pageCount(n)).distinct
    val index      = paging.map(_.index).distinct

    def label(text: KitLabels => String): Signal[String] = i18n.locale.map(l => text(KitLabels.of(l)))
    def go(change: Paging => Paging): Unit               = port.edit(change(paging.peek()).within(count.peek()))

    def number(entry: Int): HtmlElement =
      if entry < 0 then span(cls := "mp-pager-gap", aria.hidden := true, "…")
      else
        Button((entry + 1).toString)(
          _.ghost,
          _.extraSmall,
          _.current <-- index.map(_ == entry),
          _.spoken <-- label(_.page(entry + 1)),
          onClick --> (_ => go(_.copy(index = entry)))
        )

    navTag(
      cls := "mp-pager",
      aria.label <-- label(_.pagination),
      hidden <-- count.map(_ == 0),
      span(
        cls       := "mp-pager-range",
        aria.live := "polite",
        child.text <-- paging.combineLatest(count).combineLatest(i18n.locale).map { case ((p, n), locale) =>
          KitLabels.of(locale).showing(p.index * p.size + 1, ((p.index + 1) * p.size).min(n), n)
        }
      ),
      if o.pageSizes.isEmpty then UI.empty
      else
        div(
          cls  := "mp-pager-sizes",
          role := "group",
          aria.label <-- label(_.perPage),
          span(child.text <-- label(_.perPage)),
          o.pageSizes.map(size =>
            Button(size.toString)(
              _.ghost,
              _.extraSmall,
              _.pressed <-- paging.map(_.size == size),
              onClick --> (_ => port.edit(Paging(0, size)))
            )
          )
        )
      ,
      div(
        cls := "mp-pager-pages",
        hidden <-- pages.map(_ <= 1),
        Button(label(_.prev))(
          _.small,
          _.disabled <-- index.map(_ == 0),
          onClick --> (_ => go(p => p.copy(index = p.index - 1)))
        ),
        div(
          cls := "mp-pager-numbers",
          children <-- index.combineLatest(pages).map(entries(_, _)).split(identity)((entry, _, _) => number(entry))
        ),
        span(cls := "mp-pager-compact", child.text <-- index.combineLatest(pages).map((i, n) => s"${i + 1} / $n")),
        Button(label(_.next))(
          _.small,
          _.disabled <-- index.combineLatest(pages).map((i, n) => i >= n - 1),
          onClick --> (_ => go(p => p.copy(index = p.index + 1)))
        )
      ),
      extra
    )
  end apply

  /** The first, the last and the pages around the current one. A negative entry is a gap; one page is never a gap. */
  private[components] def entries(current: Int, count: Int): List[Int] =
    val shown = (0 until count).filter(i => i == 0 || i == count - 1 || (i - current).abs <= 1).toList
    shown.headOption.toList ++ shown.zip(shown.drop(1)).flatMap { (a, b) =>
      if b - a == 2 then List(a + 1, b) else if b - a > 2 then List(-b, b) else List(b)
    }
end Pagination
