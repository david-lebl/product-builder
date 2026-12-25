package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.i18n.AppI18n

class DataTableSpec extends KitTest:

  private val fruits = List("Apple", "Banana", "Cherry")

  private val colours =
    List("Red", "Green", "Blue", "Gold", "Pink", "Grey").map(c => DataTable.FilterOption[String](c, c, _ => c == "Red"))

  private def table(state: SignalRef[DataTable.State[String]])(using AppI18n[?]): UI =
    DataTable.render[String, String](
      tableId = "test.fruits",
      rows = fruits,
      rowKey = identity,
      columns = List(DataTable.Column("name", "Name", s => span(s"row $s"), sortKey = Some(identity))),
      state = state,
      searchPlaceholder = "Search fruits",
      matchesSearch = (row, q) => row.toLowerCase.contains(q),
      filterGroups = List(DataTable.FilterGroup("colour", "Colour", colours)),
      renderDetail = Some(s => span(s"detail $s"))
    )

  "the search box is a kit field and filters the rows" in {
    for
      given AppI18n[Locale] <- initI18n
      state                 <- DataTable.makeState[String]()
      all                   <- html(table(state))
      _                     <- state.updateAndGet(_.copy(search = "an"))
      found                 <- html(table(state))
    yield
      assert(tag(all, "test-fruits-search").contains("""aria-label="Search fruits""""))
      assert(fruits.forall(f => all.contains(s"row $f")))
      assert(found.contains("row Banana") && !found.contains("row Apple"))
      assert(tag(found, "test-fruits-search").contains("""value="an""""))
  }

  "a long filter group is searched in its own field" in {
    for
      given AppI18n[Locale] <- initI18n
      state                 <- DataTable.makeState[String]()
      _                     <- state.updateAndGet(
        _.copy(
          openDropdown = Some("colour"),
          filterSearch = Map("colour" -> "gr"),
          activeFilters = Map("colour" -> Set("Red"))
        )
      )
      out <- html(table(state))
    yield
      val menu = out.drop(out.indexOf("mp-dt-ms-menu"))
      assert(tag(out, "test-fruits-filter-colour").contains("""placeholder="Add...""""))
      assert(menu.contains("Green") && menu.contains("Grey") && !menu.contains("Gold"))
      assert(out.contains("Clear: Red"))
  }
