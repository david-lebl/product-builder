package mpbuilder.kitcatalog.pages

import kyo.*
import kyo.UI.*
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n

/** What arranges and shows content. */
object LayoutPages:

  val all: Seq[CatalogPage] = Seq(card, tabs, disclosure, table, facts, progressAndPath, labels, dropZone)

  // ── Card ───────────────────────────────────────────────────────────────────

  private def card = CatalogPage(
    "card",
    "Card",
    Icon.Box,
    "A framed part of a page. Do not put cards into cards.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for editing <- Signal.initRef(false)
      yield UI.fragment(
        block("Kinds")(
          grid(
            sample("Title, badges and buttons")(
              Card("Orders")(p("Three orders wait for artwork."))
                .subtitle("This week")
                .tags(Badge("3"))
                .actions(Button("New order").small.primary.ui)
                .ui
            ),
            sample("Small, highlighted while it is edited")(
              editing.render(on =>
                Card("Contact")(p("Jana Nováková"))
                  .icon(Icon.User)
                  .small
                  .active(on)
                  .actions(Button(if on then "Done" else "Edit").small.onClick(editing.set(!on)).ui)
                  .ui
              )
            ),
            sample("Plain")(Card.plain(p("No title, only the frame.")).ui),
            sample("A message instead of a page")(
              Card("Sign in first")(p("You will find your orders here."), Button("Sign in").primary.ui).centered.ui
            )
          )
        ),
        block("Code")(
          snippet(
            """Card(t("orders"))(list)
              |  .tags(Badge(orders.size.toString))
              |  .actions(Button(t("new")).small.onClick(create).ui)
              |  .ui""".stripMargin
          )
        )
      )
  )

  // ── Tabs ───────────────────────────────────────────────────────────────────

  private def tabs = CatalogPage(
    "tabs",
    "Tabs",
    Icon.Layers,
    "Parts of a page of which one shows. The arrow keys, Home and End move between them.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        main  <- Signal.initRef("materials")
        small <- Signal.initRef(1)
      yield UI.fragment(
        block("Page")(
          main.render(active =>
            Tabs("demo-tabs", "Catalog", active, main.set)(
              Seq(
                TabItem("materials", "Materials", Some(12)),
                TabItem("finishes", "Finishes", Some(8)),
                TabItem("rules", "Rules", icon = Some(Icon.Sliders))
              )
            ).panel(p.id("tabs-content")(s"Content of $active")).ui
          )
        ),
        block("Small, for a pane")(
          small.render(active =>
            Tabs("demo-tabs-small", "Order", active, small.set)(
              Seq(TabItem(1, "Items"), TabItem(2, "Artwork"), TabItem(3, "Notes"))
            ).small.panel(p(s"Part $active")).ui
          )
        ),
        block("Code")(
          snippet(
            """Tabs("catalog-tabs", t("catalog"), active, tab.set)(
              |  Seq(TabItem(Materials, t("materials"), Some(12)), TabItem(Rules, t("rules")))
              |).panel(contentOf(active)).ui
              |
              |// A value of a form is no tab:
              |ChoiceGroup(size, t("size"))(sizes)(_.name).segmented.ui""".stripMargin
          )
        )
      )
  )

  // ── Disclosure ─────────────────────────────────────────────────────────────

  private def disclosure = CatalogPage(
    "disclosure",
    "Disclosure",
    Icon.ChevronDown,
    "Hides what most users do not need. The content is built when it is opened.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        one <- Signal.initRef(false)
        faq <- Signal.initRef(Set("faq-files"))
        texts = Seq(
          ("faq-files", "Which files do you accept?", "PDF, PNG, JPG, SVG and TIFF."),
          ("faq-time", "How long does printing take?", "Two working days, or one with express production."),
          ("faq-return", "Can I return my order?", "Only when we made a mistake: every order is made for you.")
        )
      yield UI.fragment(
        block("One")(
          one.render(open =>
            Disclosure("price-parts", "Parts of the price", open, one.set(!open))(
              KeyValues(KeyValue("Paper", "120 Kč"), KeyValue("Print", "340 Kč")).ui
            ).count(2).ui
          )
        ),
        block("Accordion")(
          Accordion(texts.map((id, title, text) => Disclosure.in(faq, id, title)(p(text)))*)
        ),
        block("Code")(
          snippet(
            """Disclosure("price-parts", t("parts"), open, toggle)(parts).count(2).ui
              |
              |open <- Signal.initRef(Set.empty[String])
              |Accordion(questions.map(q => Disclosure.in(open, q.id, q.title)(q.answer))*)""".stripMargin
          )
        )
      )
  )

  // ── DataTable, Pagination, SplitLayout ─────────────────────────────────────

  private final case class Paper(name: String, weight: Int, kind: String)

  private val papers: List[Paper] =
    for
      kind   <- List("Matte", "Gloss", "Recycled")
      weight <- List(90, 115, 130, 150, 170, 200, 250, 300, 350)
    yield Paper(s"$kind $weight g", weight, kind)

  private def table = CatalogPage(
    "data-table",
    "DataTable",
    Icon.Grid,
    "A list to search, filter and sort, with the details next to it. It is made of Pagination and SplitLayout.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        state <- DataTable.makeState[String]()
        page  <- Signal.initRef(0)
        size  <- Signal.initRef(10)
      yield UI.fragment(
        block("Table", "Enter opens the focused row. The border between the parts can be dragged; its width is kept.")(
          DataTable.render[Paper, String](
            tableId = "kit.papers",
            title = Some(span("Papers")),
            rows = papers,
            rowKey = _.name,
            columns = List(
              DataTable.Column("name", "Name", r => span(r.name), sortKey = Some(_.name)),
              DataTable.Column("weight", "Weight", r => span(s"${r.weight} g"), numericSortKey = Some(_.weight)),
              DataTable.Column("kind", "Kind", r => Badge(r.kind))
            ),
            state = state,
            searchPlaceholder = "Search papers",
            matchesSearch = (r, q) => r.name.toLowerCase.contains(q),
            filterGroups = List(
              DataTable.FilterGroup(
                "kind",
                "Kind",
                List("Matte", "Gloss", "Recycled").map(k => DataTable.FilterOption(k, k, _.kind == k))
              )
            ),
            detailTitle = Some(_.name),
            renderDetail = Some(r =>
              div.id("table-detail")(
                KeyValues(KeyValue("Weight", s"${r.weight} g/m²"), KeyValue("Kind", r.kind)).lined.ui
              )
            )
          )
        ),
        block("Pagination on its own")(
          page
            .combineLatest(size)
            .render((p, s) => div.id("pager")(Pagination(132, p, s)(page.set).sizes(Seq(10, 25, 50), size.set).ui))
        ),
        block("Code")(
          snippet(
            """Pagination(total, page, size)(openPage).sizes(Seq(10, 25, 50), setSize).ui
              |Pagination.slice(items, page, size)
              |
              |SplitLayout("orders", open)(list)(
              |  UI.when(open)(SplitLayout.pane(title, close, buttons)(details))
              |)""".stripMargin
          )
        )
      )
  )

  // ── KeyValues, StatCard ────────────────────────────────────────────────────

  private def facts = CatalogPage(
    "facts",
    "KeyValues, StatCard",
    Icon.FileText,
    "Values that are read and not edited.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for opened <- Signal.initRef("–")
      yield
        val account = Seq(
          KeyValue("Company", "Papírny Brno s.r.o."),
          KeyValue("Company number", "27074358"),
          KeyValue("Terms", "Net 14").success
        )
        UI.fragment(
          block("KeyValues")(
            grid(
              sample("As a bill")(
                KeyValues(
                  KeyValue("Net", "1 000 Kč"),
                  KeyValue("Discount", "−100 Kč").success,
                  KeyValue("Total", "1 089 Kč").strong
                ).ui
              ),
              sample("With lines")(KeyValues(account*).lined.ui),
              sample("Stacked")(KeyValues(account*).stacked.ui)
            ),
            KeyValues(account*).columns.ui
          ),
          block("StatCard")(
            StatCard.grid(
              div.id("stat-new")(StatCard("New orders", "12").icon(Icon.Inbox).warning.onClick(opened.set("new")).ui),
              StatCard("On hold", "3").icon(Icon.Pause).danger.note("Two of them since yesterday").ui,
              StatCard("Printed", "148").icon(Icon.Printer).ui,
              StatCard("Margin", "42 %").success.ui
            ),
            div.id("stat-result")(opened),
            StatCard.grid(
              StatCard("Orders", "27").note("4 open").small.ui,
              StatCard("Unpaid", "3 450 Kč").small.ui
            )
          ),
          block("Code")(
            snippet(
              """KeyValues(KeyValue(t("net"), net), KeyValue(t("total"), total).strong).ui      // .lined .stacked .columns
                |
                |StatCard.grid(
                |  StatCard(t("on-hold"), "3").icon(Icon.Pause).danger.onClick(openOnHold).ui
                |)""".stripMargin
            )
          )
        )
  )

  // ── Stepper, Breadcrumbs ───────────────────────────────────────────────────

  private def progressAndPath = CatalogPage(
    "stepper",
    "Stepper, Breadcrumbs",
    Icon.CheckCircle,
    "How far something has come, and where the page is.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      val steps                   = Seq[Prop[String]]("Placed", "Checked", "Printed", "Packed", "Delivered")
      for
        step <- Signal.initRef(2)
        path <- Signal.initRef("–")
      yield UI.fragment(
        block("Stepper")(
          step.render(n => Stepper("Order", n)(steps).ui),
          div.cssClass("kit-row")(
            Button("Back").small.onClick(step.updateAndGet(n => (n - 1).max(0)).unit).ui,
            Button("Next").small.onClick(step.updateAndGet(n => (n + 1).min(steps.size)).unit).ui
          ),
          sample("On hold")(Stepper("Order on hold", 1)(steps).warning.ui)
        ),
        block("Breadcrumbs", "On a phone the levels marked with hideOnPhone are left out.")(
          Breadcrumbs(
            Crumb("Catalog").icon(Icon.ArrowLeft).onClick(path.set("catalog")),
            Crumb("Marketing").hideOnPhone,
            Crumb("Flyers")
          ),
          div.id("crumb-result")(path)
        ),
        block("Code")(
          snippet(
            """Stepper(t("order"), current = 2)(Seq(t("placed"), t("checked"), t("printed"))).ui
              |
              |Breadcrumbs(Crumb(t("catalog")).onClick(openCatalog), Crumb(group), Crumb(product))""".stripMargin
          )
        )
      )
  )

  // ── Badge, Avatar, EmptyState ──────────────────────────────────────────────

  private def labels = CatalogPage(
    "badge",
    "Badge, Avatar, EmptyState",
    Icon.Tag,
    "Small labels, initials, and what a list shows when it is empty.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      UI.fragment(
        block("Badge", "It states a fact. For something to click there is a Chip.")(
          div.cssClass("kit-row")(
            Badge("Draft"),
            Badge("New", Tone.Brand),
            Badge("Paid", Tone.Success),
            Badge("Waiting", Tone.Warning),
            Badge("Refused", Tone.Danger),
            Badge("Live price", icon = Some(Icon.Zap))
          )
        ),
        block("Avatar")(
          div.cssClass("kit-row")(
            Avatar("Jana Nováková", AvatarSize.Sm),
            Avatar("Jana Nováková"),
            Avatar("Papírny Brno", AvatarSize.Lg)
          )
        ),
        block("EmptyState")(
          EmptyState(Icon.Search, "Nothing found")
            .text("Try another word, or show everything again.")
            .action(Button("Show all").icon(Icon.Refresh).ui)
            .ui
        ),
        block("Code")(
          snippet(
            """Badge(t("paid"), Tone.Success)
              |Avatar(customer.name, AvatarSize.Lg)
              |EmptyState(Icon.Search, t("nothing")).text(t("try")).action(Button(t("all")).onClick(reset).ui).ui""".stripMargin
          )
        )
      )
  )

  // ── DropZone ───────────────────────────────────────────────────────────────

  private def dropZone = CatalogPage(
    "drop-zone",
    "DropZone",
    Icon.Upload,
    "A place for files. The kit draws it; the page's browser code opens the file dialog and takes the files.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      UI.fragment(
        block("States")(
          grid(
            sample("Usual")(DropZone("zone-main", "Drop a file here, or click").hint("PDF or PNG, 300 DPI").ui),
            sample("Small")(DropZone("zone-small", "Drop another file to replace it").small.ui),
            sample("Disabled")(DropZone("zone-off", "Uploading…").disabled(true).ui)
          )
        ),
        block("Code")(
          snippet(
            """DropZone("line-1", t("drop-here")).hint(t("pdf")).disabled(uploading).ui
              |
              |// In the browser code of the host: elements with data-mp-dropzone take `click` and `drop`.""".stripMargin
          )
        )
      )
  )
end LayoutPages
