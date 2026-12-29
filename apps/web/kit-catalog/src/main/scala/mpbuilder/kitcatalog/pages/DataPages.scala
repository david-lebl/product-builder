package mpbuilder.kitcatalog.pages

import java.time.LocalDate

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{to as andThen, *}
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.reactive.*

/** Tables with their parts, dates and files. */
object DataPages:

  val all: Seq[CatalogPage] = Seq(
    CatalogPage(
      "table",
      "Data table",
      Icon.Inbox,
      "Search, filters, sorting, pages, and the detail of a row next to it.",
      tables(using _)
    ),
    CatalogPage(
      "split",
      "Pages and split view",
      Icon.Grid,
      "The parts of the data table on their own.",
      parts(using _)
    ),
    CatalogPage("date", "Dates", Icon.Calendar, "Typed in any usual format, or chosen.", dates(using _)),
    CatalogPage("file", "File drop", Icon.Upload, "Files dropped or chosen; the page keeps them.", files(using _))
  )

  final private case class Order(number: String, customer: String, status: String, total: Int)

  private val names    = Seq("Jana Nováková", "Petr Svoboda", "Tiskárna Dvořák s.r.o.", "Eva Černá", "Karel Veselý")
  private val statuses = Seq("New", "In production", "Shipped")
  private val places   = Seq("Praha", "Brno", "Ostrava", "Plzeň", "Liberec", "Olomouc")

  private val orders: Seq[Order] = (1 to 57).map { i =>
    Order(f"ORD-2026-$i%03d", names(i % names.size), statuses(i % statuses.size), i * 37 % 100 * 120 + 90)
  }

  private def place(order: Order): String = places(order.total / 120 % places.size)

  private def tables(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val state   = VarRef(TableState[String](sort = Some(TableSort("number"))))
    val columns = Seq(
      DataTable.Column[Order]("number", t("order-number"), o => span(o.number), sortKey = Some(_.number)),
      DataTable.Column[Order]("name", t("name"), o => span(o.customer), sortKey = Some(_.customer)),
      DataTable.Column[Order](
        "status",
        t("status"),
        o => Badge(o.status)(_.small, _.tone := (if o.status == "New" then Tone.Info else Tone.Neutral))
      ),
      DataTable.Column[Order](
        "total",
        t("price"),
        o => span(s"${o.total} Kč"),
        numericSortKey = Some(o => BigDecimal(o.total)),
        alignRight = true
      )
    )
    def option(of: Order => String)(value: String) = DataTable.FilterOption[Order](value, value, of(_) == value)
    UI.fragment(
      block("Data table", "The form in the detail stays as it is while the table is searched, sorted and paged.")(
        DataTable("catalog.orders", orders)(_.number, columns, state)(
          _.title(t("orders")),
          _.subtitle(t("orders-note")),
          _.search(t("search"))((o, query) => s"${o.number} ${o.customer}".toLowerCase.contains(query)),
          _.filters(
            DataTable.FilterGroup("status", "Status", statuses.map(option(_.status)).toList),
            DataTable.FilterGroup("place", "Place", places.map(option(place)).toList)
          ),
          _.detailTitle(_.number),
          _.detail { o =>
            val note = FormField.text(s"note-${o.number}", Rule.text)
            div(
              cls := "mp-stack-md",
              Facts(_.columns := 2)(Fact(t("name"))(o.customer), Fact(t("city"))(place(o))),
              TextField(note, t("note"))()
            )
          },
          _.fullView(_ => ZIO.unit),
          _.create(
            DataTable.CreateConfig(t("order-new"), t("order-new"), close => Button(t("save"))(onClick.run(close())))
          ),
          _.emptyText(t("order-none")),
          idAttr := "orders"
        )
      ),
      block("Code")(
        snippet(
          """val state = TableState.init[OrderId](sort = Some(TableSort("number")))
            |
            |DataTable("orders", orders.signal)(_.id, columns, state)(
            |  _.title(t("orders")),
            |  _.search(t("search"))((order, query) => order.number.toLowerCase.contains(query)),
            |  _.filters(statusFilter, placeFilter),
            |  _.detail(order => orderDetail(order)),
            |  _.fullView(order => navigate(Route.Order(order.id)))
            |)""".stripMargin
        )
      )
    )
  end tables

  private def parts(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val paging = VarRef(Paging(index = 5))
    val chosen = VarRef(Option("Praha"))
    val pane   = chosen.signal.map(
      _.map(city =>
        DetailPane(city, chosen.set(None))(_.actions(Button(t("edit"))(_.small)))(
          Facts(_.columns := 2)(Fact(t("city"))(city), Fact(t("phone"))("+420 601 234 567"))
        )
      )
    )
    UI.fragment(
      block("Pagination")(
        Pagination(FieldPort.over("pages", paging), 107)(_.sizes := Seq(10, 25, 50)),
        stage(
          div(width := "320px", maxWidth := "100%", Pagination(FieldPort.over("pages-2", paging), 107)(_.sizes := Nil))
        )
      ),
      block(
        "Split view",
        "Drag the handle or use the arrow keys; Home or a double click puts it back. Escape closes the detail."
      )(
        SplitLayout("catalog.split", pane)(
          div(
            cls     := "mp-stack-xs",
            padding := "12px",
            places.map(city =>
              Button(city)(
                _.ghost,
                _.alignStart,
                _.pressed <-- chosen.signal.map(_.contains(city)),
                onClick.run(chosen.set(Some(city)))
              )
            )
          )
        )
      ),
      block("Code")(
        snippet(
          """SplitLayout("messages", chosen.signal.map(_.map(message =>
            |  DetailPane(message.subject, chosen.set(None))(_.actions(replyButton))(body(message))
            |)))(messageList)
            |
            |Pagination(FieldPort.over("messages-page", paging), messages.map(_.size))(_.sizes := Seq(20, 50))""".stripMargin
        )
      )
    )
  end parts

  private def dates(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val today                     = Dates.today()
    def isWorkday(day: LocalDate) = day.getDayOfWeek.getValue < 6
    val plain                     = FormField.text("date-plain", Rule.date(), "2026-12-24")
    val deadline                  = FormField.text(
      "date-deadline",
      Rule.date(Some(today), Some(today.plusMonths(3))).andThen(Rule.day(isWorkday))
    )
    val off      = FormField.text("date-off", Rule.date(), "2026-12-24")
    val validity = DateRange("date-range", Rule.date(), "2026-12-10", "2026-12-18")
    UI.fragment(
      block("Date", "The value is ISO as soon as the text is a date.")(
        grid(
          DateField(plain, t("deadline"))(_.clearable),
          DateField(deadline, t("deadline"))(
            _.required,
            _.help <-- t("deadline-help"),
            _.min := today,
            _.max := today.plusMonths(3),
            _.dayDisabled(!isWorkday(_))
          ),
          DateField(off, t("deadline"))(_.disabled := true)
        ),
        span(cls := "kit-note", idAttr := "date-raw", child.text <-- plain.raw)
      ),
      block("Range", "One calendar for both ends; an end before the start is an error of the end.")(
        DateRangeField(validity, t("validity"))(_.required)
      ),
      block("Code")(
        snippet(
          """val deadline = FormField.text("deadline", Rule.date(min = Some(Dates.today())))
            |DateField(deadline, t("deadline"))(_.required, _.min := Dates.today(), _.dayDisabled(isHoliday))
            |
            |val validity = DateRange("validity", Rule.optional(Rule.date()))
            |DateRangeField(validity, t("validity"))()
            |Form(validity.start, validity.end)""".stripMargin
        )
      )
    )
  end dates

  private def files(using i18n: AppI18n[Locale]): UI =
    import i18n.t
    val added = VarRef(Seq.empty[String])
    UI.fragment(
      block("File drop")(
        FileDrop("file-art", t("artwork"))(files => added.update(_ ++ files.map(_.name)))(
          _.accept := Seq(".pdf", "image/*"),
          _.multiple,
          _.progress(
            div(cls := "mp-stack-xs", children <-- added.signal.map(_.map(name => span(cls := "kit-note", name))))
          )
        ),
        FileDrop("file-small", t("artwork"))(files => added.update(_ ++ files.map(_.name)))(
          _.compact,
          _.accept := Seq(".pdf"),
          _.hint <-- t("artwork-hint")
        ),
        FileDrop("file-off", t("artwork"))(_ => ZIO.unit)(_.disabled := true)
      ),
      block("Code")(
        snippet(
          """FileDrop("artwork", t("artwork"))(files => uploads.add(files))(
            |  _.accept := Seq(".pdf", ".png"),
            |  _.multiple,
            |  _.progress(uploadList)
            |)""".stripMargin
        )
      )
    )
  end files
end DataPages
