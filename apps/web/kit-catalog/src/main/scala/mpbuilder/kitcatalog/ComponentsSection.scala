package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{Button as _, *, given}
import mpbuilder.ui.kit.components.Badges.BadgeTone
import mpbuilder.ui.kit.components.ConfirmDialog.DialogTone
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.{
  ActionMenu,
  Badges,
  Button,
  ComboBox,
  ConfirmDialog,
  Controls,
  DataTable,
  Icons,
  LoadingIndicators,
  TabBar,
  ToastState
}
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import zio.*

/** The components that predate the form controls, each with its own state. */
object ComponentsSection extends CatalogSection:

  val id   = "components"
  val icon = Icon.Layers

  def demos(using I18n): Seq[HtmlElement] =
    Seq(badges, controls, tabs, actionMenu, confirm, combo, table, loading)

  private def badges(using i18n: I18n): HtmlElement =
    Demo(
      "components-badges",
      """Badges.badge("Paid", BadgeTone.Emerald)
        |Badges.reactiveBadge(i18n.t("status"), BadgeTone.Amber)
        |Badges.alertBanner(BadgeTone.Rose, span("Title"), List("First line", "Second line"))""",
      None,
      None
    )(
      Demo.row(
        BadgeTone.values.toSeq.map(tone => Badges.reactiveBadge(i18n.t(s"tone-${tone.toString.toLowerCase}"), tone))
      ),
      child <-- i18n.locale.map { _ =>
        div(
          cls := "kc-grid",
          Badges.alertBanner(
            BadgeTone.Amber,
            span(i18n.nowSync("badges-alert-title")),
            List(i18n.nowSync("badges-alert-1"), i18n.nowSync("badges-alert-2"))
          ),
          Badges.alertBanner(BadgeTone.Emerald, span(i18n.nowSync("badges-ok-title")), Nil)
        )
      }
    )

  private def controls(using i18n: I18n): HtmlElement =
    val picked = VarRef("week")
    val items  = VarRef(1)
    val toast  = UiRuntime.runNow(ToastState.init())
    Demo(
      "components-controls",
      """Controls.segmented(options, current, onSelect, ariaLabel = "Range")
        |Controls.iconButton(Icon.Cart, "Cart", action, count = 3)
        |Controls.avatar("Jana Nováková")  Controls.countPill(4)
        |Controls.emptyState(Icon.Inbox, span("Nothing here"), span("Add something"))
        |toast.show("Saved")""",
      Some(picked.signal.combineWithFn(items.signal)((p, n) => s"picked=$p  cart=$n")),
      None
    )(
      Demo.labelled("controls-segmented")(
        child <-- picked.signal.combineWithFn(i18n.locale)((current, _) =>
          Controls.segmented[String](
            Seq("day", "week", "month").map(k => k -> span(i18n.nowSync(s"range-$k"))),
            current,
            picked.set,
            ariaLabel = i18n.nowSync("btn-range")
          )
        )
      ),
      Demo.labelled("controls-icon-buttons")(
        child <-- items.signal.combineWithFn(i18n.locale)((n, _) =>
          div(
            cls := "kc-row",
            Controls.iconButton(Icon.Cart, i18n.nowSync("btn-cart"), items.update(_ + 1), count = n),
            Controls.iconButton(Icon.Cart, i18n.nowSync("btn-cart"), items.update(_ + 1), count = n, outlined = true),
            Controls.iconButton(Icon.Trash, i18n.nowSync("btn-remove"), items.set(0), small = true)
          )
        )
      ),
      Demo.labelled("controls-avatars")(
        Controls.avatar("Jana Nováková", "sm"),
        Controls.avatar("Petr Svoboda"),
        Controls.avatar("Eva", "lg"),
        Controls.countPill(4)
      ),
      Demo.labelled("controls-empty")(
        Controls
          .emptyState(Icon.Inbox, span(child.text <-- i18n.t("empty-title")), span(child.text <-- i18n.t("empty-text")))
      ),
      Demo.labelled("controls-toast")(
        Button(i18n.t("toast-show"), toast.show(i18n.nowSync("toast-text"))).icon(Icon.CheckCircle).ui,
        toast.render {
          case Some(message) => Controls.toast(message, toast.dismiss, i18n.nowSync("toast-dismiss"))
          case None          => emptyNode
        }
      )
    )

  private def tabs(using i18n: I18n): HtmlElement =
    val active = VarRef("orders")
    Demo(
      "components-tabs",
      """TabBar.render(
        |  List(TabItem("orders", "Orders", Some(12)), TabItem("customers", "Customers")),
        |  active, onSelect, compact = false)""",
      Some(active.signal.map(v => s"active=$v")),
      None
    )(
      child <-- active.signal.combineWithFn(i18n.locale)((current, _) =>
        div(
          cls := "kc-stack",
          TabBar.render(
            List(
              TabBar.TabItem("orders", i18n.nowSync("tab-orders"), Some(12)),
              TabBar.TabItem("customers", i18n.nowSync("tab-customers")),
              TabBar.TabItem("settings", i18n.nowSync("tab-settings"))
            ),
            current,
            active.set
          ),
          TabBar.render(
            List(TabBar.TabItem("a", "Compact"), TabBar.TabItem("b", "Tabs", Some(3))),
            "a",
            _ => ZIO.unit,
            compact = true
          )
        )
      )
    )

  private def actionMenu(using i18n: I18n): HtmlElement =
    val last                                                                   = VarRef("")
    val handle                                                                 = ActionMenu.Handle()
    def item(key: String, tone: ActionMenu.ItemTone, divider: Boolean = false) =
      ActionMenu.Item(span(child.text <-- i18n.t(key)), () => handle.close *> last.set(key), tone, divider)
    Demo(
      "components-menu",
      """val handle = ActionMenu.Handle()
        |handle.render("row-1", span("Actions"), List(
        |  ActionMenu.Item(span("Edit"), () => edit),
        |  ActionMenu.Item(span("Delete"), () => remove, ActionMenu.ItemTone.Danger, dividerBefore = true)))""",
      Some(last.signal.combineWithFn(handle.openKey.signal)((l, open) => s"open=${open.getOrElse("-")}  last=\"$l\"")),
      None
    )(
      Demo.row(
        handle.render(
          "catalog-menu",
          span(child.text <-- i18n.t("menu-actions")),
          List(
            item("menu-edit", ActionMenu.ItemTone.Default),
            item("menu-approve", ActionMenu.ItemTone.Primary),
            item("menu-hold", ActionMenu.ItemTone.Amber),
            item("menu-delete", ActionMenu.ItemTone.Danger, divider = true)
          )
        )
      )
    )

  private def confirm(using i18n: I18n): HtmlElement =
    val dialog                                             = ConfirmDialog.Handle()
    val result                                             = VarRef("")
    def open(tone: DialogTone, reason: Boolean): UIO[Unit] =
      dialog.open(
        ConfirmDialog.Config(
          title = i18n.nowSync("dialog-title"),
          message = i18n.nowSync("dialog-message"),
          confirmLabel = i18n.nowSync("dialog-confirm"),
          cancelLabel = i18n.nowSync("dialog-cancel"),
          tone = tone,
          reasonLabel = Option.when(reason)(i18n.nowSync("dialog-reason")),
          reasonRequired = reason,
          reasonErrorText = i18n.nowSync("dialog-reason-required"),
          onConfirm = text => result.set(s"confirmed ${tone.toString}${text.fold("")(t => s", reason=\"$t\"")}")
        )
      )
    Demo(
      "components-dialog",
      """val dialog = ConfirmDialog.Handle()
        |dialog.open(ConfirmDialog.Config(title, message, "Delete", "Cancel", DialogTone.Danger,
        |  reasonLabel = Some("Reason"), reasonRequired = true, onConfirm = reason => remove(reason)))
        |// and once, in the view: dialog.render""",
      Some(result.signal.map(r => s"result=\"$r\"")),
      None
    )(
      Demo.row(
        Button(i18n.t("dialog-open-primary"), open(DialogTone.Primary, reason = false)).ui,
        Button(i18n.t("dialog-open-danger"), open(DialogTone.Danger, reason = true)).danger.ui
      ),
      dialog.render
    )

  private def combo(using i18n: I18n): HtmlElement =
    val handle = ComboBox.Handle()
    val chosen = VarRef(Option.empty[String])
    val cities = List(
      "Praha"   -> "Bohemia",
      "Plzeň"   -> "Bohemia",
      "Liberec" -> "Bohemia",
      "Brno"    -> "Moravia",
      "Ostrava" -> "Moravia",
      "Olomouc" -> "Moravia"
    ).map((city, region) => ComboBox.Item(city, city, Some(region), meta = Some(span(cls := "kc-meta", region))))
    def search(query: String): List[ComboBox.Item[String]] =
      val needle = ComboBox.fold(query.trim)
      cities.filter(item => ComboBox.fold(item.label).contains(needle))
    val labels = ComboBox.Labels(
      searchPlaceholder = i18n.t("combo-search"),
      emptyTrigger = i18n.t("combo-empty"),
      noResults = i18n.t("combo-none"),
      clearSearch = i18n.t("combo-clear"),
      keyboardHint = i18n.t("combo-hint"),
      resultCount = (shown, total) => i18n.t("combo-count", Map("shown" -> shown, "total" -> total))
    )
    Demo(
      "components-combo",
      """ComboBox.render(handle, selected = items.find(_.key == key), search = query => filter(query),
        |  totalCount = items.size, onSelect = key => chosen.set(Some(key)), labels = labels)""",
      Some(chosen.signal.map(c => s"chosen=${c.getOrElse("-")}")),
      Some("components-combo-note")
    )(
      div(
        cls := "kc-narrow",
        child <-- chosen.signal.map(key =>
          ComboBox.render(
            handle,
            key.flatMap(k => cities.find(_.key == k)),
            search,
            cities.size,
            k => chosen.set(Some(k)),
            labels,
            ariaLabel = "City",
            idKey = "catalog"
          )
        )
      )
    )

  private def table(using i18n: I18n): HtmlElement =
    val state = DataTable.makeState[Int](pageSize = 5)
    Demo(
      "components-table",
      """DataTable.render("catalog.products", rows.signal, _.id, columns, state, i18n.t("search"),
        |  (row, query) => row.name.toLowerCase.contains(query),
        |  filterGroups = groups, renderDetail = Some((id, row) => detail(row)))
        |// mounts once: columns and filters are signals, the search box stays while rows come and go""",
      Some(
        state.signal.map(s =>
          s"search=\"${s.search}\"  sort=${s.sort.fold("-")(o => o.columnId)}  selected=${s.selectedKey.fold("-")(_.toString)}"
        )
      ),
      Some("components-table-note")
    )(
      DataTable.render[Product, Int](
        tableId = "catalog.products",
        rows = Val(Samples.products),
        rowKey = _.id,
        columns = i18n.locale.map(tableColumns),
        state = state,
        searchPlaceholder = i18n.t("table-search"),
        matchesSearch = (p, query) => p.name.toLowerCase.contains(query),
        title = Some(i18n.t("table-title")),
        filterGroups = i18n.locale.map(tableFilters),
        renderDetail = Some((_, product) =>
          div(
            cls := "kc-stack",
            span(child.text <-- product.map(_.name)),
            span(child.text <-- product.map(p => s"${p.price} Kč"))
          )
        ),
        detailTitle = Some(_.name),
        emptyMessage = i18n.t("table-empty")
      )
    )

  private def tableColumns(locale: Locale)(using i18n: I18n): List[DataTable.Column[Product]] =
    List(
      DataTable.Column("name", i18n.lookup(locale, "table-name"), p => span(p.name), sortKey = Some(_.name)),
      DataTable.Column(
        "price",
        i18n.lookup(locale, "table-price"),
        p => span(s"${p.price} Kč"),
        numericSortKey = Some(p => BigDecimal(p.price)),
        alignRight = true
      ),
      DataTable.Column(
        "status",
        i18n.lookup(locale, "table-status"),
        p =>
          Badges.badge(
            i18n.lookup(locale, if p.active then "table-active" else "table-inactive"),
            if p.active then BadgeTone.Emerald else BadgeTone.Neutral
          )
      )
    )

  private def tableFilters(locale: Locale)(using i18n: I18n): List[DataTable.FilterGroup[Product]] =
    List(
      DataTable.FilterGroup(
        "status",
        i18n.lookup(locale, "table-status"),
        List(
          DataTable.FilterOption("active", i18n.lookup(locale, "table-active"), _.active),
          DataTable.FilterOption("inactive", i18n.lookup(locale, "table-inactive"), !_.active)
        )
      )
    )

  private def loading(using i18n: I18n): HtmlElement =
    val inFlight = VarRef(0)
    Demo(
      "components-loading",
      """LoadingIndicators.networkBar(inFlight, i18n.t("loading"))   // pinned to the top of the viewport
        |LoadingIndicators.region(i18n.t("loading"))(LoadingIndicators.block("60%", 16), LoadingIndicators.block("90%", 12))
        |LoadingIndicators.priceBlock(i18n.t("loading"))""",
      Some(inFlight.signal.map(n => s"inFlight=$n")),
      Some("components-loading-note")
    )(
      Demo.row(
        Button(i18n.t("loading-start"), inFlight.update(_ + 1)).ui,
        Button(i18n.t("loading-stop"), inFlight.update(n => (n - 1).max(0))).ghost.ui
      ),
      LoadingIndicators.networkBar(inFlight.signal, i18n.t("loading")),
      div(
        cls := "kc-grid",
        LoadingIndicators.region(i18n.t("loading"))(
          LoadingIndicators.block("60%", 16),
          LoadingIndicators.block("90%", 12),
          LoadingIndicators.block("75%", 12)
        ),
        LoadingIndicators.priceBlock(i18n.t("loading")),
        span(
          cls := "kc-row",
          span(child.text <-- i18n.t("loading-inline")),
          LoadingIndicators.inlinePrice(i18n.t("loading"))
        )
      )
    )
