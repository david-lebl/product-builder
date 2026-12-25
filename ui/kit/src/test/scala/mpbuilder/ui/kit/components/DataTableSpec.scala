package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.KitI18n
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object DataTableSpec extends ZSpec:

  private final case class Fruit(id: Int, name: String, colour: String)

  private val basket = List(Fruit(1, "Plum", "blue"), Fruit(2, "Apple", "red"), Fruit(3, "Cherry", "red"))

  private final class Table(using i18n: AppI18n[String]):
    val rows     = VarRef(basket)
    val state    = DataTable.makeState[Int]()
    val selected = VarRef(List.empty[Int])
    val draft    = VarRef("")
    val note     = VarRef("")

    val ui: HtmlElement = DataTable.render[Fruit, Int](
      tableId = "test.fruit",
      rows = rows.signal,
      rowKey = _.id,
      columns = i18n.language.map(lang =>
        List(
          DataTable.Column[Fruit]("name", if lang == "cs" then "Název" else "Name", f => span(f.name), Some(_.name)),
          DataTable.Column[Fruit]("colour", "Colour", f => span(f.colour))
        )
      ),
      state = state,
      searchPlaceholder = i18n.t("hint"),
      matchesSearch = (fruit, query) => fruit.name.toLowerCase.contains(query),
      filterGroups = Val(
        List(
          DataTable.FilterGroup(
            "colour",
            "Colour",
            List("blue", "red").map(c => DataTable.FilterOption[Fruit](c, c, _.colour == c))
          ),
          DataTable.FilterGroup(
            "letter",
            "Letter",
            ('A' to 'P').toList.map(c => DataTable.FilterOption[Fruit](c.toString, c.toString, _.name.head == c))
          )
        )
      ),
      renderDetail = Some((id, fruit) =>
        div(
          cls := "detail",
          span(cls := "detail-name", child.text <-- fruit.map(_.name)),
          TextField.of(note, s"note-$id").ui
        )
      ),
      onRowSelect = Some(fruit => selected.update(_ :+ fruit.id)),
      createConfig = Some(
        DataTable.CreateConfig(
          "New",
          "New fruit",
          close => div(TextField.of(draft, "new-name").ui, Button("Close", close).ui)
        )
      )
    )

  private def names(page: Dom.Page): List[String] =
    page.all("tbody tr td:first-child").map(_.textContent)

  "DataTable" - {
    "searches, sorts and follows its rows without recreating the search box" in {
      given AppI18n[String] = KitI18n.make()
      val table             = Table()
      for
        page <- Dom.mount(table.ui)
        search = page.get("#test-fruit-search")
        plum   = page.get("tbody tr")
        _ <- page.clickText("th button", "Name")
        sorted = names(page)
        _ <- page.fill("#test-fruit-search", "l")
        found = names(page)
        _ <- table.rows.update(_ :+ Fruit(4, "Lemon", "yellow"))
        more = names(page)
        _ <- page.fill("#test-fruit-search", "xyz")
        empty = page.get("tbody").textContent
      yield
        assert(sorted == List("Apple", "Cherry", "Plum"))
        assert(found == List("Apple", "Plum"))
        assert(more == List("Apple", "Lemon", "Plum"))
        assert(empty == "No items found")
        assert(page.get("#test-fruit-search") eq search)
        assert(plum.textContent.contains("Plum"))
    }

    "keeps the detail pane and what is typed there while the rows, the page and the language change" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val table                   = Table()
      for
        page <- Dom.mount(table.ui)
        _    <- page.clickText("tr", "Plum")
        input = page.get("#note-1")
        _ <- page.fill("#note-1", "ripe")
        _ <- table.rows.update(_.map(f => if f.id == 1 then f.copy(name = "Black plum") else f))
        _ <- page.fill("#test-fruit-search", "apple")
        _ <- i18n.setLanguage("cs")
        same  = page.get("#note-1") eq input
        named = page.get(".detail-name").textContent
        head  = page.get("th").textContent
        _ <- page.clickText("tr", "Apple")
        other = page.find("#note-2").isDefined && page.find("#note-1").isEmpty
        _ <- page.click(".mp-dt-detail-header .mp-icon-btn")
      yield
        assert(same)
        assert(named == "Black plum")
        assert(head.startsWith("Název"))
        assert(other)
        assert(table.selected.now() == List(1, 2))
        assert(page.find(".mp-dt-detail-pane").isEmpty)
        assert(page.find(".mp-dt-splitter").isEmpty)
    }

    "opens the create form once and closes it on request" in {
      given AppI18n[String] = KitI18n.make()
      val table             = Table()
      for
        page <- Dom.mount(table.ui)
        _    <- page.clickText("button", "New")
        input = page.get("#new-name")
        _ <- page.fill("#new-name", "Fig")
        _ <- table.rows.set(Nil)
        same = page.get("#new-name") eq input
        _ <- page.clickText("button", "Close")
      yield
        assert(same)
        assert(page.find("#new-name").isEmpty)
        assert(!table.state.now().isCreating)
    }

    "filters by toggles and by the searchable tag box, whose input stays put" in {
      given AppI18n[String] = KitI18n.make()
      val table             = Table()
      for
        page <- Dom.mount(table.ui)
        _    <- page.clickText(".mp-dt-check", "red")
        red   = names(page)
        input = page.get("#test-fruit-filter-letter")
        _ <- page.fill("#test-fruit-filter-letter", "c")
        _ <- page.clickText(".mp-dt-ms-option", "C")
        both = names(page)
        same = page.get("#test-fruit-filter-letter") eq input
        tags = page.all(".mp-dt-ms-tag").size
        _ <- page.clickText("button", "Clear filters")
      yield
        assert(red == List("Apple", "Cherry"))
        assert(both == List("Cherry"))
        assert(same)
        assert(tags == 1)
        assert(names(page).size == 3)
    }

    "pages through the rows and opens a row by keyboard" in {
      given AppI18n[String] = KitI18n.make()
      val table             = Table()
      for
        page <- Dom.mount(table.ui)
        _    <- table.rows.set((1 to 12).toList.map(i => Fruit(i, s"Fruit $i", "red")))
        first = names(page).size
        _ <- page.clickText("button", "Next")
        rest = names(page)
        info = page.get(".mp-dt-pager").textContent
        _ <- ZIO.succeed(
          page
            .get("tbody tr")
            .dispatchEvent(
              new dom.KeyboardEvent("keydown", new dom.KeyboardEventInit { key = "Enter"; bubbles = true })
            )
        ) *> Dom.idle
      yield
        assert(first == 10)
        assert(rest == List("Fruit 11", "Fruit 12"))
        assert(info.contains("Showing 11–12 of 12"))
        assert(table.state.now().selectedKey.contains(11))
    }
  }
