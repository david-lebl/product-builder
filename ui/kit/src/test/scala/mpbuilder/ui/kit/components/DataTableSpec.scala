package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{input as inputTag, *, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

object DataTableSpec extends ZSpec:

  final private case class Item(id: String, name: String, price: Int, colour: String) derives CanEqual

  private val items = List(
    Item("f", "Flyers", 30, "red"),
    Item("p", "Posters", 200, "blue"),
    Item("l", "Labels", 4, "red")
  )

  private val columns = List(
    DataTable.Column[Item]("name", "Name", i => span(i.name), sortKey = Some(_.name)),
    DataTable.Column[Item](
      "price",
      "Price",
      i => span(i.price.toString),
      numericSortKey = Some(i => BigDecimal(i.price)),
      alignRight = true
    ),
    DataTable.Column[Item]("act", "Action", i => Button(s"Copy ${i.name}")())
  )

  private val colours = DataTable.FilterGroup[Item](
    "colour",
    "Colour",
    List("red", "blue", "green").map(c => DataTable.FilterOption(c, c, _.colour == c))
  )

  private def table(rows: Signal[Seq[Item]], state: VarRef[TableState[String]])(
      mods: KitMod[DataTable.Options[Item]]*
  ) =
    DataTable("test.rows", rows)(_.id, columns, state)(mods*)

  /** Escape for `dispatchEvent`, which gives true when nothing used it. */
  private def escape(): dom.KeyboardEvent = new dom.KeyboardEvent(
    "keydown",
    new dom.KeyboardEventInit {
      key = "Escape"
      bubbles = true
      cancelable = true
    }
  )

  private def names(root: dom.Element): List[String] =
    root.querySelectorAll("tbody tr td:first-child").toList.map(_.textContent)

  "typing into the search box replaces neither the box nor a form in the side pane" in {
    TableState.init[String]().map { state =>
      val view = table(Val(items), state)(
        _.search("Search products")((row, query) => row.name.toLowerCase.contains(query)),
        _.detail(row => inputTag(idAttr := "detail", dataAttr("row") := row.name))
      )
      HtmlSnapshot.mounted(view) { root =>
        val search = root.input("#test-rows-search")
        assert(search.getAttribute("aria-label") == "Search products" && !root.has("#detail"))
        root.click("tbody tr:nth-child(2)")
        val detail = root.input("#detail")
        detail.value = "typed"
        root.enter("#test-rows-search", "fly")
        assert(names(root) == List("Flyers"))
        assert(root.input("#test-rows-search") eq search)
        assert((root.input("#detail") eq detail) && detail.value == "typed")
        val _ = root.press("#test-rows-search", "Escape")
        assert(names(root).size == 3)
        root.click(".mp-dt-detail-actions .mp-icon-btn")
        assert(!root.has("#detail") && !root.has(".mp-dt-list-pane-split"))
      }
    }
  }

  "header buttons sort up, down and back, and tell it with aria-sort; rows keep their elements" in {
    TableState.init[String]().map { state =>
      HtmlSnapshot.mounted(table(Val(items), state)()) { root =>
        def sort   = root.el[dom.Element]("thead th:nth-child(2)").getAttribute("aria-sort")
        val flyers = root.el[dom.Element]("tbody tr:nth-child(1)")
        assert(sort == "none" && !root.el[dom.Element]("thead th:nth-child(3)").hasAttribute("aria-sort"))
        root.click("thead th:nth-child(2) button")
        assert(sort == "ascending" && names(root) == List("Labels", "Flyers", "Posters"))
        assert(root.el[dom.Element]("tbody tr:nth-child(2)") eq flyers)
        root.click("thead th:nth-child(2) button")
        assert(sort == "descending" && names(root) == List("Posters", "Flyers", "Labels"))
        root.click("thead th:nth-child(2) button")
        assert(sort == "none" && names(root) == List("Flyers", "Posters", "Labels"))
      }
    }
  }

  "new data changes only the row it is about, also in the open detail" in {
    val rows = Var(items)
    TableState.init[String]().map { state =>
      HtmlSnapshot.mounted(table(rows.signal, state)(_.detail(i => span(cls := "price", i.price.toString)))) { root =>
        root.click("tbody tr:nth-child(1)")
        val (row, other) =
          (root.el[dom.Element]("tbody tr:nth-child(1)"), root.el[dom.Element]("tbody tr:nth-child(2) td"))
        val otherText = other.querySelector("span")
        rows.update(_.map(i => if i.id == "f" then i.copy(price = 31) else i))
        assert(root.textOf(".price") == "31" && row.textContent.contains("31"))
        assert(root.el[dom.Element]("tbody tr:nth-child(1)") eq row)
        assert(other.querySelector("span") eq otherText)
        rows.update(_.filter(_.id != "f"))
        assert(!root.has(".mp-dt-detail-pane"))
      }
    }
  }

  "a row is a button for the keyboard; controls in a row do not open it" in {
    val seen = VarRef(List.empty[String])
    TableState.init[String]().map { state =>
      val view = table(Val(items), state)(_.detail(i => span(i.name)), _.onSelect(i => seen.update(i.id :: _)))
      HtmlSnapshot.mounted(view) { root =>
        val open = root.el[dom.HTMLElement]("tbody tr:nth-child(2) .mp-dt-open")
        assert(open.getAttribute("aria-expanded") == "false")
        root.click("tbody tr:nth-child(2) .mp-btn")
        assert(state.now().selectedKey.isEmpty)
        open.click()
        assert(state.now().selectedKey.contains("p") && open.getAttribute("aria-expanded") == "true")
        open.click()
        assert(state.now().selectedKey.isEmpty && seen.now() == List("p"))
      }
    }
  }

  "closing the detail returns the focus to its row" in {
    TableState.init[String]().map { state =>
      HtmlSnapshot.mounted(table(Val(items), state)(_.detail(i => span(i.name)))) { root =>
        root.click("tbody tr:nth-child(2)")
        root.click(".mp-dt-detail-actions .mp-icon-btn")
        assert(dom.document.activeElement.id == "test-rows-row-p")
      }
    }
  }

  "Escape closes the detail like its button, wherever the focus is" in {
    TableState.init[String]().map { state =>
      HtmlSnapshot.mounted(table(Val(items), state)(_.detail(i => span(i.name)))) { root =>
        root.click("tbody tr:nth-child(2)")
        assert(!root.press(".mp-dt-detail-body", "Escape"))
        assert(state.now().selectedKey.isEmpty && focusedId == "test-rows-row-p")
      }
      assert(dom.document.body.dispatchEvent(escape()))
    }
  }

  "Escape closes one thing at a time, and nothing once the pane is gone" in {
    val (pane, dialog) = (VarRef(true), VarRef(true))
    var closed         = 0
    val detail         = pane.signal.map(
      Option.when(_)(DetailPane("One", pane.set(false) *> ZIO.succeed { closed += 1 })()(inputTag(idAttr := "in")))
    )
    HtmlSnapshot.mounted(
      div(SplitLayout("spec.escape", detail)(span("list")), Dialog("over", "Over", dialog)(_.body(span("x"))))
    ) { root =>
      val _ = root.press("#in", "Escape")
      assert(!dialog.now() && pane.now())
      // A control that uses the key itself.
      val used = escape()
      used.preventDefault()
      val _ = root.el[dom.Element]("#in").dispatchEvent(used)
      val _ = root.press("#in", "a")
      assert(pane.now())
      val _ = root.press("#in", "Escape")
      assert(!pane.now() && closed == 1)
      assert(dom.document.body.dispatchEvent(escape()) && closed == 1)
      pane.unsafeSet(true)
      val _ = root.press("#in", "Escape")
      assert(closed == 2)
    }
    // Taken off the page while open.
    pane.unsafeSet(true)
    HtmlSnapshot.mounted(SplitLayout("spec.escape", detail)(span("list")))(_ => ())
    assert(dom.document.body.dispatchEvent(escape()) && closed == 2)
  }

  "Escape closes a pane inside a dialog before the dialog" in {
    val (pane, dialog) = (VarRef(true), VarRef(true))
    val detail         = pane.signal.map(Option.when(_)(DetailPane("One", pane.set(false))()(span("body"))))
    HtmlSnapshot.mounted(
      Dialog("around", "Around", dialog)(_.body(SplitLayout("spec.inside", detail)(span(idAttr := "list"))))
    ) { root =>
      val _ = root.press("#list", "Escape")
      assert(!pane.now() && dialog.now())
      val _ = root.press("#list", "Escape")
      assert(!dialog.now())
    }
  }

  "filters: any option of a group; paging starts again" in {
    TableState.init[String](pageSize = 1).map { state =>
      HtmlSnapshot.mounted(table(Val(items), state)(_.filters(colours), _.emptyText("None left"))) { root =>
        root.click("[aria-label='Page 3']")
        assert(names(root) == List("Labels"))
        root.click(".mp-dt-filter-group .mp-choice:nth-of-type(1) input")
        assert(names(root) == List("Flyers") && root.textOf(".mp-pager-range") == "Showing 1–1 of 2")
        root.click(".mp-dt-filter-group .mp-choice:nth-of-type(1) input")
        root.click(".mp-dt-filter-group .mp-choice:nth-of-type(3) input")
        assert(root.textOf("tbody") == "None left")
        assert(root.el[dom.Element](".mp-pager").hasAttribute("hidden"))
      }
    }
  }

  "the create pane takes the place of the detail; its form can close it" in {
    TableState.init[String]().map { state =>
      val view = table(Val(items), state)(
        _.detail(i => span(cls := "detail", i.name)),
        _.create(
          DataTable.CreateConfig("New", "New item", close => Button("Cancel")(cls := "cancel", onClick.run(close())))
        )
      )
      HtmlSnapshot.mounted(view) { root =>
        root.click("tbody tr:nth-child(1)")
        root.click("#test-rows-create")
        assert(!root.has(".detail") && root.textOf(".mp-dt-detail-title-strong") == "New item")
        root.click(".cancel")
        assert(!root.has(".mp-dt-detail-pane") && dom.document.activeElement.id == "test-rows-create")
      }
    }
  }

  "the full view gets the row as it is now" in {
    val opened = VarRef(0)
    val rows   = Var(items)
    TableState.init[String]().map { state =>
      val view = table(rows.signal, state)(_.detail(i => span(i.name)), _.fullView(i => opened.set(i.price)))
      HtmlSnapshot.mounted(view) { root =>
        root.click("tbody tr:nth-child(1)")
        rows.update(_.map(_.copy(price = 9)))
        root.click(".mp-dt-detail-actions .mp-btn")
        assert(opened.now() == 9)
      }
    }
  }

  "page numbers: ends, neighbours, and no gap for a single page" in {
    assert(Pagination.entries(0, 1) == List(0))
    assert(Pagination.entries(0, 4) == List(0, 1, 2, 3))
    assert(Pagination.entries(5, 11) == List(0, -4, 4, 5, 6, -10, 10))
    assert(Pagination.entries(3, 6) == List(0, 1, 2, 3, 4, 5))
  }

  "pagination in both languages; a shorter list shows its last page" in {
    val paging = VarRef(Paging(index = 5, size = 10))
    val total  = Var(57)
    val port   = mpbuilder.ui.kit.form.FieldPort.over("pages", paging)
    HtmlSnapshot.mounted(Pagination(port, total.signal)(_.sizes := Seq(10, 50))) { root =>
      assert(root.textOf(".mp-pager-range") == "Showing 51–57 of 57")
      assert(root.textOf("[aria-current=page]") == "6")
      total.set(12)
      assert(root.textOf(".mp-pager-range") == "Showing 11–12 of 12")
      root.click(".mp-pager-sizes button:last-child")
      assert(paging.now() == Paging(0, 50) && root.el[dom.Element](".mp-pager-pages").hasAttribute("hidden"))
    }
    val czech = mpbuilder.ui.kit.i18n.AppI18n.unsafeMake(
      Map(mpbuilder.ui.kit.i18n.Locale("cs") -> ""),
      mpbuilder.ui.kit.i18n.Locale("cs"),
      identity[mpbuilder.ui.kit.i18n.Locale]
    )
    val html = HtmlSnapshot(Pagination(port, 57)()(using czech))
    assert(html.contains("Zobrazeno 1–50 z 57") && html.contains("aria-label=\"Stránky\""))
  }

  "the split handle: arrow keys, limits, reset" in {
    val id   = "spec.split"
    val view = SplitLayout(id, Val(Some(DetailPane("One", ZIO.unit)()(span("body")))))(span("list"))
    HtmlSnapshot.mounted(view) { root =>
      def now = root.el[dom.Element]("[role=separator]").getAttribute("aria-valuenow")
      assert(now == SplitRatio.DefaultPct.toString)
      assert(!root.press("[role=separator]", "ArrowRight") && now == "57")
      (1 to 9).foreach(_ => root.press("[role=separator]", "ArrowLeft"))
      assert(now == SplitRatio.MinPct.toString)
      val _ = root.press("[role=separator]", "Home")
      assert(now == SplitRatio.DefaultPct.toString)
      assert(root.el[dom.Element]("section").getAttribute("aria-label") == "One")
    }
  }
end DataTableSpec
