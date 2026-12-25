package mpbuilder.admin.views

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.{AdminRoute, BackofficeState, StaffIssue}
import mpbuilder.admin.views.customers.*
import mpbuilder.admin.views.customers.CustomerProfileTab.Section
import mpbuilder.admin.views.customers.CustomerUi.*
import mpbuilder.backoffice.CustomerArtworkEntry
import mpbuilder.customers.*
import mpbuilder.ordering.OrderView
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, Form, ValidateMode}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.components.ArtworkComponents
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Customer Accounts & B2B Approvals Manager.
  *
  *   - Master-detail DataTable; the create pane hosts a segment-aware registration form ([[CustomerCreateForm]]).
  *   - Detail header: identity + badges, status-aware primary buttons (Approve / Reactivate / Add note) and an
  *     overflow menu for rarer or destructive actions; a status banner; KPI tiles (orders, lifetime value, unpaid,
  *     payment terms) that jump to the relevant tab.
  *   - Tabs: Profile (per-section cards with dedicated Edit buttons), Pricing & Terms (tier, payment terms, price
  *     agreements), Orders, Artworks, Notes & Activity.
  */
object CustomerManagerView:

  def render(state: BackofficeState): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n
    val tableState                = DataTable.makeState[CustomerId](Some(DataTable.SortSpec("name", ascending = true)))
    val dialog                    = ConfirmDialog.Handle()
    val createForm                = CustomerCreateForm(state)
    val canManage                 = state.auth.mapDistinct(state.canManage)

    // The open customer with whatever is half-edited in its tabs, kept until another customer is opened.
    var open: Option[CustomerDetail]                                 = None
    def detail(id: CustomerId, now: => CustomerView): CustomerDetail =
      open.filter(_.id == id).getOrElse {
        val created = CustomerDetail(state, id, now, dialog, canManage)
        open = Some(created)
        created
      }

    // A customer selected elsewhere (dashboard approvals, a finished registration) opens here, once: coming back to
    // this page must not reopen a pane that was closed.
    var followed: Option[CustomerId]                    = None
    def follow(selected: Option[CustomerId]): UIO[Unit] =
      ZIO.unlessDiscard(selected == followed)(
        ZIO.succeed { followed = selected } *> tableState.update(_.copy(selectedKey = selected, isCreating = false))
      )

    div(
      display.contents,
      state.selectedCustomer.mapDistinct(_.map(_.customer.id)) --> (id => UiRuntime.run(follow(id))),
      DataTable.render[CustomerView, CustomerId](
        tableId = "customers",
        title = Some(i18n.t("adm-cust-title")),
        subtitle = Some(i18n.t("adm-cust-subtitle")),
        rows = state.customers.signal,
        rowKey = _.id,
        columns = i18n.language.map(columns),
        state = tableState,
        searchPlaceholder = i18n.t("adm-cust-search-placeholder"),
        matchesSearch = matchesSearch,
        filterGroups = i18n.language.map(filterGroups),
        onRowSelect = Some(c => state.selectCustomer(c.id)),
        renderDetail = Some((id, customer) => detail(id, customer.unsafeCurrent).ui),
        detailTitle = Some(c => i18n.t("adm-cust-detail-title", Map("id" -> c.id.value))),
        createConfig = Some(
          DataTable.CreateConfig(
            buttonLabel = i18n.t("adm-cust-register-new"),
            title = i18n.t("adm-cust-register-title"),
            renderForm = close =>
              createForm.ui(
                onCreated = id => tableState.update(_.copy(isCreating = false, selectedKey = Some(id))),
                onCancel = close
              ),
            available = canManage
          )
        ),
        emptyMessage = i18n.t("adm-cust-empty")
      ),
      dialog.render
    )

  private def columns(lang: Language): List[DataTable.Column[CustomerView]] =
    val isCs = lang == Language.Cs
    List(
      DataTable.Column[CustomerView](
        id = "name",
        header = if isCs then "Zákazník / Firma" else "Customer / Company",
        sortKey = Some(displayName),
        cell = c =>
          div(
            flexDirection.column,
            gap := "2px",
            span(fontWeight := "700", color := ink, displayName(c)),
            span(smallText, s"${personName(c.contact)} · ${c.contact.email.value}")
          )
      ),
      DataTable.Column[CustomerView](
        id = "segment",
        header = "Segment",
        sortKey = Some(_.segment.toString),
        cell = c => badge(segmentLabel(c.segment, lang), BadgeTone.Neutral)
      ),
      DataTable.Column[CustomerView](
        id = "tier",
        header = if isCs then "Cenová hladina" else "Tier",
        numericSortKey = Some(c => BigDecimal(c.tier.ordinal)),
        cell = c => tierBadge(c.tier)
      ),
      DataTable.Column[CustomerView](
        id = "status",
        header = if isCs then "Stav" else "Status",
        sortKey = Some(_.status.toString),
        cell = c => badge(statusLabel(c.status, lang), statusTone(c.status))
      ),
      DataTable.Column[CustomerView](
        id = "terms",
        header = if isCs then "Platební podmínky" else "Payment Terms",
        sortKey = Some(_.paymentTerms.toString),
        cell = c =>
          c.paymentTerms match
            case PaymentTerms.NetInvoice(d, lim) =>
              div(
                flexDirection.column,
                gap := "1px",
                badge(s"Net-$d", BadgeTone.Emerald),
                span(smallText, formatMoney(lim.amount, lim.currency, lang))
              )
            case PaymentTerms.PrepaidOnly =>
              badge(if isCs then "Předem" else "Prepaid", BadgeTone.Neutral)
      ),
      DataTable.Column[CustomerView](
        id = "contacts",
        header = if isCs then "Kontakty" else "Contacts",
        numericSortKey = Some(c => BigDecimal(1 + c.additionalContacts.size)),
        alignRight = true,
        cell = c => span(fontWeight := "700", color := inkSecondary, s"${1 + c.additionalContacts.size}")
      )
    )

  private def filterGroups(lang: Language): List[DataTable.FilterGroup[CustomerView]] =
    val isCs = lang == Language.Cs
    List(
      DataTable.FilterGroup[CustomerView](
        id = "status",
        label = if isCs then "Stav účtu" else "Status",
        options = CustomerStatus.values.toList.map(st =>
          DataTable.FilterOption[CustomerView](st.toString, statusLabel(st, lang), _.status == st)
        )
      ),
      DataTable.FilterGroup[CustomerView](
        id = "tier",
        label = if isCs then "Cenová hladina" else "Tier",
        options = CustomerTier.values.toList.map(tr =>
          DataTable.FilterOption[CustomerView](tr.toString, tr.toString, _.tier == tr)
        )
      ),
      DataTable.FilterGroup[CustomerView](
        id = "segment",
        label = "Segment",
        options = CustomerSegment.values.toList.map(s =>
          DataTable.FilterOption[CustomerView](s.toString, segmentLabel(s, lang), _.segment == s)
        )
      )
    )

  private def matchesSearch(c: CustomerView, q: String): Boolean =
    (c.contact :: c.additionalContacts).exists(cp =>
      cp.firstName.value.toLowerCase.contains(q) || cp.lastName.value.toLowerCase
        .contains(q) || cp.email.value.toLowerCase.contains(q)
    ) ||
      c.id.value.toLowerCase.contains(q) ||
      c.company.exists(co =>
        co.legalName.value.toLowerCase.contains(q) || co.registrationNumber.value.toLowerCase.contains(q)
      ) ||
      c.tags.exists(_.toLowerCase.contains(q))

end CustomerManagerView

/** One customer: header, KPI tiles and tabs. Following the record through `customers`, it survives refreshes with its
  * forms intact.
  */
private final class CustomerDetail(
    state: BackofficeState,
    val id: CustomerId,
    initial: CustomerView,
    dialog: ConfirmDialog.Handle,
    canManage: Signal[Boolean]
):
  import CustomerDetail.*

  private given i18n: AppI18n[Language] = state.i18n

  private val customer: Signal[CustomerView]  = state.customers.mapDistinct(_.find(_.id == id).getOrElse(initial))
  private val orders: Signal[List[OrderView]] =
    state.orders.mapDistinct(_.filter(_.customer.customerId.contains(id)).sortBy(_.placedAt).reverse)
  private val stats: Signal[OrderStats]                    = orders.map(orderStats)
  private val artworks: Signal[List[CustomerArtworkEntry]] =
    state.selectedCustomer.mapDistinct(_.filter(_.customer.id == id).fold(Nil)(_.artworks))

  private val actionMenu = ActionMenu.Handle()
  private val tab        = VarRef(DetailTab.Profile)
  private val profile    = CustomerProfileTab(state, id, customer, dialog, canManage)
  private val commercial = CustomerCommercialTab(state, id, customer, stats, canManage)
  private val note       = Field("customer-note", "", DomainRules.nonEmpty, ValidateMode.OnSubmit)
  private val noteForm   = Form(note)

  private def goTab(next: DetailTab): UIO[Unit]     = actionMenu.close *> tab.set(next)
  private def openEdit(section: Section): UIO[Unit] = goTab(DetailTab.Profile) *> profile.edit(section)

  private val addNote: UIO[Unit] =
    noteForm.submit(note.result)(
      state.addCustomerNote(id, _).foldZIO(err => noteForm.reject(StaffIssue.of(err)), _ => noteForm.reset)
    )

  lazy val ui: HtmlElement =
    div(
      stackMd,
      width := "100%",
      child <-- customer.combineWithFn(canManage, i18n.language)(header),
      child <-- customer.combineWithFn(i18n.language)(statusBanner),
      child <-- customer.combineWithFn(stats, i18n.language)(statsStrip),
      child <-- customer.combineWithFn(orders, artworks, tab.signal, i18n.language)(tabs),
      child <-- tab.signal.map {
        case DetailTab.Profile    => profile.ui
        case DetailTab.Commercial => commercial.ui
        case DetailTab.Orders     =>
          div(display.contents, child <-- orders.combineWithFn(stats, i18n.language)(renderOrders(state, _, _, _)))
        case DetailTab.Artworks =>
          div(display.contents, child <-- artworks.combineWithFn(i18n.language)(renderArtworks(state, _, _)))
        case DetailTab.Activity => activity
      }
    )

  private def header(c: CustomerView, manages: Boolean, lang: Language): HtmlElement =
    val isCs  = lang == Language.Cs
    val title = displayName(c)
    div(
      cls := "mp-detail-head",
      div(
        cls := "mp-detail-head-row",
        div(
          rowMd,
          minWidth := "0",
          flexGrow := 1.0,
          Controls.avatar(title, "lg"),
          div(
            flexDirection.column,
            gap      := "2px",
            minWidth := "0",
            h2(margin := "0", fontSize := "19px", fontWeight := "800", color := ink, title),
            span(smallText, s"${personName(c.contact)} · ${c.contact.email.value}")
          )
        )
      ),
      div(
        cls := "mp-detail-tags-row",
        badge(statusLabel(c.status, lang), statusTone(c.status)),
        tierBadge(c.tier),
        badge(segmentLabel(c.segment, lang), BadgeTone.Neutral),
        c.company.map(comp => badge(s"IČO ${comp.registrationNumber.value}", BadgeTone.Neutral)),
        span(
          smallText,
          fontFamily := "monospace",
          s"${c.id.value} · ${if isCs then "od" else "since"} ${formatDate(c.createdAt)}"
        )
      ),
      Option.when(manages)(
        div(
          cls := "mp-cust-head-actions",
          c.status match
            case CustomerStatus.PendingApproval =>
              Button(i18n.t("adm-cust-approve"), approve(c)).primary.small.icon(Icon.Check).ui
            case CustomerStatus.Suspended =>
              Button(i18n.t("adm-cust-reactivate"), approve(c)).primary.small.icon(Icon.Play).ui
            case _ => emptyNode
          ,
          Button(i18n.t("adm-cust-add-note"), goTab(DetailTab.Activity)).small.icon(Icon.Message).ui,
          actionMenu.render(
            key = s"cust-${id.value}",
            buttonLabel = span(child.text <-- i18n.t("adm-cust-more")),
            items = menuItems(c)
          )
        )
      )
    )

  private def approve(c: CustomerView): UIO[Unit] =
    val isCs  = i18n.language.unsafeCurrent == Language.Cs
    val title = displayName(c)
    dialog.open(
      ConfirmDialog.Config(
        title =
          if c.status == CustomerStatus.Suspended then (if isCs then "Obnovit účet" else "Reactivate account")
          else (if isCs then "Schválit zákaznický účet"
                else "Approve customer account"),
        message =
          if isCs then
            s"Aktivovat účet „$title“? Zákazník bude moci objednávat a lze mu nastavit fakturu se splatností."
          else s"Activate “$title”? The customer can order again and becomes eligible for invoice terms.",
        confirmLabel =
          if c.status == CustomerStatus.Suspended then (if isCs then "Obnovit" else "Reactivate")
          else (if isCs then "Schválit"
                else "Approve"),
        cancelLabel = if isCs then "Zrušit" else "Cancel",
        tone = ConfirmDialog.DialogTone.Primary,
        onConfirm = _ => state.approveCustomer(c.id)
      )
    )

  private def suspend(c: CustomerView): UIO[Unit] =
    val isCs  = i18n.language.unsafeCurrent == Language.Cs
    val title = displayName(c)
    dialog.open(
      ConfirmDialog.Config(
        title = if isCs then "Pozastavit zákaznický účet" else "Suspend customer account",
        message =
          if isCs then s"Pozastavit účet „$title“? Účet lze později obnovit. Akce se zapíše do auditu."
          else s"Suspend “$title”? You can reactivate it later. This is recorded in the audit log.",
        confirmLabel = if isCs then "Pozastavit účet" else "Suspend account",
        cancelLabel = if isCs then "Zrušit" else "Cancel",
        tone = ConfirmDialog.DialogTone.Amber,
        reasonLabel = Some(if isCs then "Důvod pozastavení" else "Suspension reason"),
        reasonPlaceholder =
          Some(if isCs then "Např. neuhrazené faktury po splatnosti..." else "e.g. Overdue invoices..."),
        reasonRequired = true,
        reasonErrorText =
          if isCs then "Zadejte důvod pozastavení." else "Please enter a suspension reason.",
        onConfirm = reasonOpt => state.suspendCustomer(c.id, reasonOpt.getOrElse(""))
      )
    )

  private def deactivate(c: CustomerView): UIO[Unit] =
    val isCs  = i18n.language.unsafeCurrent == Language.Cs
    val title = displayName(c)
    dialog.open(
      ConfirmDialog.Config(
        title = if isCs then "Deaktivovat zákaznický účet" else "Deactivate customer account",
        message =
          if isCs then
            s"Trvale deaktivovat účet „$title“? Akce je nevratná, zruší fakturu se splatností a zapíše se do auditu."
          else
            s"Permanently deactivate “$title”? This cannot be undone, revokes invoice terms and is recorded in the audit log."
        ,
        confirmLabel = if isCs then "Deaktivovat" else "Deactivate",
        cancelLabel = if isCs then "Zrušit" else "Cancel",
        tone = ConfirmDialog.DialogTone.Danger,
        reasonLabel = Some(if isCs then "Důvod deaktivace" else "Deactivation reason"),
        reasonPlaceholder = Some(if isCs then "Např. ukončení spolupráce..."
        else "e.g. Account closed at customer request..."),
        reasonRequired = true,
        reasonErrorText =
          if isCs then "Zadejte důvod deaktivace." else "Please enter a deactivation reason.",
        onConfirm = reasonOpt => state.deactivateCustomer(c.id, reasonOpt.getOrElse(""))
      )
    )

  /** Overflow menu: editing shortcuts, pricing deep-link and lifecycle actions. */
  private def menuItems(c: CustomerView): List[ActionMenu.Item] =
    val isOpen                         = c.status != CustomerStatus.Deactivated
    def text(key: String): HtmlElement = span(child.text <-- i18n.t(key))
    val editItems                      =
      if !isOpen then Nil
      else
        (if c.segment.isB2b then
           List(ActionMenu.Item(text("adm-cust-menu-edit-company"), () => openEdit(Section.Company)))
         else Nil) ++ List(
          ActionMenu.Item(text("adm-cust-menu-edit-contacts"), () => openEdit(Section.Contacts)),
          ActionMenu.Item(text("adm-cust-menu-edit-addresses"), () => openEdit(Section.Addresses)),
          ActionMenu.Item(text("adm-cust-menu-terms"), () => goTab(DetailTab.Commercial))
        )
    val pricingItem = List(
      ActionMenu.Item(
        text("adm-cust-manage-pricing"),
        () => state.openCustomerPricing(c.id),
        dividerBefore = editItems.nonEmpty
      )
    )
    val suspendItem =
      if c.status == CustomerStatus.Active then
        List(
          ActionMenu.Item(
            text("adm-cust-suspend"),
            () => suspend(c),
            ActionMenu.ItemTone.Amber,
            dividerBefore = true
          )
        )
      else Nil
    val deactivateItem =
      if isOpen then
        List(
          ActionMenu.Item(
            text("adm-cust-deactivate"),
            () => deactivate(c),
            ActionMenu.ItemTone.Danger,
            dividerBefore = suspendItem.isEmpty
          )
        )
      else Nil
    editItems ++ pricingItem ++ suspendItem ++ deactivateItem

  private def statTile(key: String, value: String, sub: String, target: DetailTab): HtmlElement =
    button(
      typ := "button",
      cls := "mp-cust-stat",
      onClick.run(goTab(target)),
      span(cls := "mp-cust-stat-label", child.text <-- i18n.t(key)),
      span(cls := "mp-cust-stat-value mp-num", value),
      span(cls := "mp-cust-stat-sub", sub)
    )

  private def statsStrip(c: CustomerView, stats: OrderStats, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      cls := "mp-cust-stats",
      statTile(
        "adm-cust-kpi-orders",
        stats.count.toString,
        if isCs then s"${stats.openCount} rozpracovaných" else s"${stats.openCount} in progress",
        DetailTab.Orders
      ),
      statTile(
        "adm-cust-kpi-ltv",
        formatAmounts(stats.lifetime, lang),
        stats.lastOrder
          .map(o => s"${if isCs then "Poslední" else "Last"}: ${formatDate(o.placedAt)}")
          .getOrElse(if isCs then "Zatím bez objednávek" else "No orders yet"),
        DetailTab.Orders
      ),
      statTile(
        "adm-cust-kpi-unpaid",
        formatAmounts(stats.unpaid, lang),
        if isCs then "Neuhrazené aktivní objednávky" else "Unpaid active orders",
        DetailTab.Orders
      ),
      statTile(
        "adm-cust-terms-label",
        c.paymentTerms match
          case PaymentTerms.PrepaidOnly      => if isCs then "Předem" else "Prepaid"
          case PaymentTerms.NetInvoice(d, _) => s"Net $d",
        c.paymentTerms match
          case PaymentTerms.NetInvoice(_, lim) =>
            s"Limit ${formatMoney(lim.amount, lim.currency, lang)}"
          case PaymentTerms.PrepaidOnly => s"${if isCs then "Hladina" else "Tier"} ${c.tier}",
        DetailTab.Commercial
      )
    )

  private def tabs(
      c: CustomerView,
      orders: List[OrderView],
      artworks: List[CustomerArtworkEntry],
      active: DetailTab,
      lang: Language
  ): Node =
    val isCs = lang == Language.Cs
    TabBar.render[DetailTab](
      items = List(
        TabBar.TabItem(DetailTab.Profile, if isCs then "Profil" else "Profile", Some(1 + c.additionalContacts.size)),
        TabBar.TabItem(DetailTab.Commercial, if isCs then "Ceny a podmínky" else "Pricing & Terms", None),
        TabBar.TabItem(DetailTab.Orders, if isCs then "Objednávky" else "Orders", Some(orders.size)),
        TabBar.TabItem(DetailTab.Artworks, if isCs then "Tisková data" else "Artworks", Some(artworks.size)),
        TabBar.TabItem(
          DetailTab.Activity,
          if isCs then "Poznámky a aktivita" else "Notes & Activity",
          Some(c.notes.size)
        )
      ),
      active = active,
      onSelect = goTab,
      compact = true
    )

  // ── Notes & Activity tab ───────────────────────────────────────────────────

  private lazy val activity: HtmlElement =
    div(
      stackMd,
      sectionCard(Icon.Message, i18n.t("adm-cust-notes-title"))(
        FormLayout
          .form(addNote)(
            TextArea(note)
              .ariaLabel(i18n.t("adm-cust-notes-title"))
              .placeholder(i18n.t("adm-cust-note-placeholder"))
              .rows(3)
              .ui,
            FormLayout.issue(noteForm.issue),
            div(
              rowSm,
              Button.submit(i18n.t("adm-od-notes-add")).primary.small.icon(Icon.Plus).loading(noteForm.busy).ui
            )
          )
          .amend(hidden <-- canManage.map(!_)),
        child <-- customer.map(notes)
      ),
      child <-- customer.combineWithFn(i18n.language)(auditTrail)
    )

  private def notes(c: CustomerView): HtmlElement =
    if c.notes.isEmpty then emptyHint(i18n.t("adm-cust-no-notes"))
    else
      div(
        stackXs,
        c.notes.sortBy(_.createdAt).reverse.map { n =>
          div(
            cls := "mp-cust-note",
            span(fontSize := "13px", color := ink, n.text.value),
            span(smallText, s"${formatInstant(n.createdAt)}${n.authorId.map(a => s" · ${a.value}").getOrElse("")}")
          )
        }
      )

  private def auditTrail(c: CustomerView, lang: Language): HtmlElement =
    sectionCard(
      Icon.Clock,
      i18n.t("adm-cust-audit-title"),
      badge(c.auditLog.size.toString, BadgeTone.Neutral)
    )(
      if c.auditLog.isEmpty then emptyHint(i18n.t("adm-cust-no-audit"))
      else
        div(
          cls := "mp-timeline",
          c.auditLog.sortBy(_.occurredAt).reverse.map { entry =>
            div(
              stackXs,
              div(
                rowSm,
                flexWrap := "wrap",
                badge(entry.action, BadgeTone.Neutral),
                span(fontSize := "12px", fontWeight := "600", color := ink, entry.summary)
              ),
              span(smallText, s"${actorLabel(entry.actor, lang)} · ${formatInstant(entry.occurredAt)}")
            )
          }
        )
    )

private object CustomerDetail:

  enum DetailTab derives CanEqual:
    case Profile, Commercial, Orders, Artworks, Activity

  private def statusBanner(c: CustomerView, lang: Language): Node =
    val isCs = lang == Language.Cs
    c.status match
      case CustomerStatus.PendingApproval =>
        div(
          cls := "mp-cust-banner mp-cust-banner-amber",
          Icons(Icon.Clock, 16),
          div(
            stackXs,
            flexGrow := 1.0,
            minWidth := "0",
            span(fontWeight := "800", if isCs then "Čeká na schválení" else "Awaiting approval"),
            span(
              fontSize := "12px",
              if isCs then "Ověřte firemní údaje (IČO, DIČ). Fakturu se splatností lze povolit až po schválení."
              else "Verify company details (Reg. No., VAT ID). Invoice terms can only be granted after approval."
            )
          )
        )
      case CustomerStatus.Suspended =>
        div(
          cls := "mp-cust-banner mp-cust-banner-rose",
          Icons(Icon.Pause, 16),
          div(
            stackXs,
            flexGrow := 1.0,
            minWidth := "0",
            span(fontWeight := "800", if isCs then "Účet je pozastaven" else "Account suspended"),
            latestAudit(c, "Suspended")
              .map(e => span(fontSize := "12px", s"${e.summary} · ${formatDate(e.occurredAt)}"))
              .getOrElse(emptyNode)
          )
        )
      case CustomerStatus.Deactivated =>
        div(
          cls := "mp-cust-banner mp-cust-banner-neutral",
          Icons(Icon.Lock, 16),
          div(
            stackXs,
            flexGrow := 1.0,
            minWidth := "0",
            span(
              fontWeight := "800",
              if isCs then "Účet je deaktivován — pouze pro čtení" else "Account deactivated — read only"
            ),
            latestAudit(c, "Deactivated")
              .map(e => span(fontSize := "12px", s"${e.summary} · ${formatDate(e.occurredAt)}"))
              .getOrElse(emptyNode)
          )
        )
      case CustomerStatus.Active => emptyNode

  // ── Orders tab ─────────────────────────────────────────────────────────────

  private def renderOrders(
      state: BackofficeState,
      orders: List[OrderView],
      stats: OrderStats,
      lang: Language
  ): Node =
    val isCs = lang == Language.Cs
    if orders.isEmpty then
      Controls.emptyState(
        Icon.Inbox,
        span(if isCs then "Zatím žádné objednávky" else "No orders yet"),
        span(if isCs then "Objednávky zákazníka se zde zobrazí po jejich odeslání."
        else "Orders placed by this customer will appear here.")
      )
    else
      div(
        stackSm,
        div(
          rowWrap,
          span(
            labelStyle,
            if isCs then s"${stats.count} objednávek · ${stats.openCount} rozpracovaných"
            else s"${stats.count} orders · ${stats.openCount} in progress"
          )
        ),
        orders.map { o =>
          button(
            typ := "button",
            cls := "mp-cust-order-row",
            onClick.run(state.navigate(AdminRoute.OrderDetail(o.id))),
            div(
              flexDirection.column,
              gap        := "4px",
              minWidth   := "0",
              flexGrow   := 1.0,
              alignItems := "flex-start",
              div(
                rowXs,
                flexWrap := "wrap",
                span(fontWeight := "700", color := ink, o.orderNumber.value),
                span(smallText, formatDate(o.placedAt))
              ),
              div(
                rowXs,
                flexWrap := "wrap",
                badge(orderStatusLabel(o.status, lang), orderStatusTone(o.status)),
                paymentStatusBadge(o.payment.status, lang)
              )
            ),
            span(
              cls        := "mp-num",
              fontWeight := "700",
              color      := ink,
              formatMoney(o.totals.grandTotalGross, o.totals.currency, lang)
            ),
            Icons(Icon.ChevronRight, 16)
          )
        }
      )

  // ── Artworks tab ───────────────────────────────────────────────────────────

  private def renderArtworks(state: BackofficeState, artworks: List[CustomerArtworkEntry], lang: Language): Node =
    val isCs = lang == Language.Cs
    if artworks.isEmpty then p(mutedText, margin := "0", child.text <-- state.i18n.t("adm-cust-artworks-empty"))
    else
      div(
        stackSm,
        artworks.map { entry =>
          val art      = entry.artwork
          val rev      = art.latestRevision
          val ctxTitle = Some(s"${entry.orderNumber.value} · ${entry.productName(lang)}")
          div(
            cls := "mp-cust-card",
            div(
              rowBetween,
              flexWrap := "wrap",
              div(
                flexDirection.row,
                alignItems := "center",
                gap        := "12px",
                minWidth   := "0",
                flexGrow   := 1.0,
                ArtworkComponents.renderThumbnail(
                  rev,
                  state.blobLinks,
                  sizePx = 52,
                  onClick = Some(() => state.artworkPreview.open(art, contextTitle = ctxTitle))
                ),
                div(
                  stackXs,
                  minWidth := "0",
                  div(
                    rowXs,
                    flexWrap := "wrap",
                    span(fontSize := "13px", fontWeight := "700", color := ink, rev.file.fileName.value),
                    artworkStatusBadge(art.status, lang),
                    badge(s"v${art.revisionCount}", BadgeTone.Neutral)
                  ),
                  div(
                    rowXs,
                    flexWrap := "wrap",
                    button(
                      typ        := "button",
                      cls        := "mp-btn mp-btn-ghost mp-btn-sm",
                      padding    := "1px 6px",
                      color      := brand,
                      fontWeight := "700",
                      onClick.run(state.navigate(AdminRoute.OrderDetail(entry.orderId))),
                      entry.orderNumber.value
                    ),
                    span(
                      smallText,
                      fontWeight := "600",
                      color      := inkSecondary,
                      s"· #${entry.lineIndex + 1} ${entry.productName(lang)} (${art.componentKey.value})"
                    )
                  ),
                  span(
                    smallText,
                    s"${ArtworkComponents.formatFileSize(rev.file.original.size)} · ${rev.extractedSpecs.resolutionDpi} DPI · ${rev.extractedSpecs.colorSpace} · ${
                        if isCs then "Vytvořeno" else "Created"
                      }: ${formatInstant(art.createdAt)}"
                  )
                )
              ),
              div(
                rowXs,
                flexWrap := "wrap",
                Button(
                  state.i18n.t("adm-od-artwork-preview"),
                  state.artworkPreview.open(art, contextTitle = ctxTitle)
                ).small.ui,
                ArtworkComponents.downloadButton(rev, state.blobLinks, lang),
                ArtworkComponents.copyLinkButton(rev, state.blobLinks, lang, onCopied = state.notifyLinkCopied)
              )
            )
          )
        }
      )

  private def actorLabel(a: CustomerActor, lang: Language): String = a match
    case CustomerActor.System                => if lang == Language.Cs then "Systém" else "System"
    case CustomerActor.CustomerSelf(_, name) =>
      s"${if lang == Language.Cs then "Zákazník" else "Customer"}: ${name.value}"
    case CustomerActor.Employee(id, nameOpt) =>
      s"${if lang == Language.Cs then "Zaměstnanec" else "Staff"}: ${nameOpt.map(_.value).getOrElse(id.value)}"
