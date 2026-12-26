package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{input as inputTag, *, given}
import mpbuilder.testkit.CESpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import org.scalajs.dom

class DataTableSpec extends CESpec:

  private val rows = List("Flyers", "Posters", "Labels")

  "typing into the search box replaces neither the box nor a form in the side pane" in {
    DataTable.makeState[String]().map { state =>
      val table = DataTable.render[String, String](
        tableId = "test.rows",
        rows = rows,
        rowKey = identity,
        columns = List(DataTable.Column(id = "name", header = "Name", cell = r => span(r))),
        state = state,
        searchPlaceholder = "Search products",
        matchesSearch = (row, query) => row.toLowerCase.contains(query),
        renderDetail = Some(row => inputTag(idAttr := "detail", dataAttr("row") := row))
      )
      HtmlSnapshot.mounted(table) { root =>
        val search = root.input("#test-rows-search")
        assert(search.getAttribute("aria-label") == "Search products" && !root.has("#detail"))
        root.click("tr:nth-child(3)")
        val detail = root.input("#detail")
        detail.value = "typed"
        root.enter("#test-rows-search", "fly")
        assert(root.textOf("tbody").contains("Flyers") && !root.textOf("tbody").contains("Posters"))
        assert(root.input("#test-rows-search") eq search)
        assert((root.input("#detail") eq detail) && detail.value == "typed")
        val _ = root.press("#test-rows-search", "Escape")
        assert(root.textOf("tbody").contains("Labels"))
        root.click(".mp-dt-detail-header .mp-icon-btn")
        assert(!root.has("#detail") && !root.has(".mp-dt-list-pane-split"))
      }
    }
  }
end DataTableSpec
