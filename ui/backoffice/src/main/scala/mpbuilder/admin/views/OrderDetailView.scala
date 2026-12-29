package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Button as _, Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.admin.state.{AdminRoute, BackofficeState, StaffArtworkSlot}
import mpbuilder.artwork.{ArtworkOwner, ArtworkSource, ArtworkStatus, CheckOutcome}
import mpbuilder.design.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{
  Alert,
  Badge,
  Button,
  ButtonTone,
  Card,
  ConfirmDialog,
  CountBadge,
  EmptyState,
  Fact,
  Facts,
  Menu,
  MenuDivider,
  MenuItem,
  SelectField,
  Stepper,
  Tabs,
  Tone
}
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.components.{ArtworkComponents, LineSpecFormat}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Order Detail & Manual Intake Workspace:
  *   - Single-line detail header: Headline on left, separated clearly-labeled Status Proceed button
  *     + a `Menu` of the other actions (Payment toggle, Put On Hold, Cancel) on right;
  *     status, payment, priority & deadline badges cleanly underneath
  *   - Embedded mode (Master-Detail side pane): single-column scrollable layout with compact sub-tabs
  *     (Items & Summary | Artwork | Customer & Payment | Notes & History)
  *   - Full-screen mode (`AdminRoute.OrderDetail`): spacious two-column workspace with `← Back` nav
  */
object OrderDetailView:

  private enum DetailTab(en: String, cs: String) derives CanEqual:
    case Items           extends DetailTab("Items", "Položky")
    case Artwork         extends DetailTab("Artwork", "Tisková data")
    case CustomerPayment extends DetailTab("Customer & Pay", "Zákazník a platba")
    case NotesHistory    extends DetailTab("Notes & History", "Poznámky a historie")

    def label(lang: Language): String = if lang == Language.Cs then cs else en

  def render(state: BackofficeState, embedded: Boolean = false): UIO[UI] =
    for
      dialog               <- ConfirmDialog.Handle.make
      detailTabRef         <- VarRef.make[DetailTab](DetailTab.Items)
      expandedBreakdownRef <- VarRef.make[Set[OrderLineId]](Set.empty)
      expandedRevisionsRef <- VarRef.make[Set[ArtworkId]](Set.empty)
      uploadFixTargetRef   <- VarRef.make[Option[ArtworkId]](None)
      profileChoiceRef     <- VarRef.make[Map[DesignSnapshotId, ProductionProfileId]](Map.empty)
    yield
      given AppI18n[Language] = state.i18n

      val idPrefix = if embedded then "adm-od-pane" else "adm-od"
      val lineForm = OrderLineForm(state, s"$idPrefix-line")
      val noteForm = NoteForm(
        state.i18n,
        s"$idPrefix-note",
        "adm-od-notes-label",
        "adm-od-notes-placeholder",
        text => state.selectedOrder.get.flatMap(_.fold(ZIO.succeed(false))(ord => state.addOrderNote(ord.id, text)))
      )

      val combined =
        state.selectedOrder
          .combineLatest(state.selectedOrderArtwork)
          .combineLatest(expandedBreakdownRef)
          .combineLatest(expandedRevisionsRef)
          .combineLatest(uploadFixTargetRef)
          .combineLatest(lineForm.editing)
          .combineLatest(state.auth)
          .combineLatest(state.i18n.language)

      // What is typed for one order must not end up on another
      val closeForms = lineForm.close *> noteForm.form.reset

      UI.fragment(
        state.selectedOrder.mapDistinct(_.map(_.id)).changes --> (_ => UiRuntime.run(closeForms)),
        combined.render {
          case (
                ((((((orderOpt, artworks), expandedBreakdowns), expandedRevs), uploadFixTarget), editedLine), authOpt),
                lang
              ) =>
            val isCs      = lang == Language.Cs
            val t         = state.i18n.t(_: String)
            val canIntake = state.canIntake(authOpt)
            val canManage = state.canManage(authOpt)

            orderOpt match
              case None =>
                div(
                  cls   := "mp-stack-md",
                  width := "100%",
                  if !embedded then
                    div(
                      cls := "mp-row-sm",
                      Button(t("adm-od-back"))(
                        _.small,
                        _.icon := Icon.ArrowLeft,
                        onClick.run(state.navigate(AdminRoute.Orders))
                      )
                    )
                  else UI.empty,
                  LoadingViews.order(t("adm-loading-order"))
                )

              case Some(ord) =>
                val canAccept = ord.status match
                  case OrderStatus.Placed | OrderStatus.AwaitingPayment | OrderStatus.Confirmed => true
                  case _                                                                        => false
                val isOnHold     = ord.status.isInstanceOf[OrderStatus.OnHold]
                val canPutOnHold = ord.status match
                  case OrderStatus.Placed | OrderStatus.AwaitingPayment | OrderStatus.Confirmed | OrderStatus.Accepted |
                      OrderStatus.InProduction | OrderStatus.ReadyForDispatch =>
                    true
                  case _ => false
                val canCancel = ord.status match
                  case OrderStatus.Placed | OrderStatus.AwaitingPayment | OrderStatus.Confirmed | OrderStatus.Accepted |
                      OrderStatus.OnHold(_) =>
                    true
                  case _ => false
                val canEditLines = canIntake && (ord.status match
                  case OrderStatus.Placed | OrderStatus.AwaitingPayment | OrderStatus.Confirmed | OrderStatus.Accepted |
                      OrderStatus.OnHold(_) =>
                    true
                  case _ => false)

                // Primary separated Status Proceed button (with explicit stage label)
                val primaryProceedBtn: UI =
                  if !canIntake then UI.empty
                  else if canAccept then
                    Button(if isCs then "Další krok: Přijmout →" else "Next stage: Accept →")(
                      _.primary,
                      _.small,
                      onClick.run(
                        dialog.open(
                          ConfirmDialog.Config(
                            title = if isCs then "Přijmout objednávku do výroby" else "Accept Order",
                            message =
                              if isCs then
                                s"Přijmout objednávku ${ord.orderNumber.value}?${
                                    if !ord.isPaid
                                    then " (Pozor: platba zatím není uhrazena — výroba může pokračovat nezávisle.)"
                                    else ""
                                  }"
                              else
                                s"Accept order ${ord.orderNumber.value} into production?${
                                    if !ord.isPaid
                                    then " (Note: payment is still unpaid — production can proceed independently.)"
                                    else ""
                                  }"
                            ,
                            confirmLabel = if isCs then "Přijmout" else "Accept Order",
                            cancelLabel = if isCs then "Zrušit" else "Cancel",
                            tone = ButtonTone.Primary,
                            reasonLabel = Some(if isCs then "Volitelná poznámka" else "Optional staff note"),
                            reasonPlaceholder = Some(if isCs then "Např. data zkontrolována, předáno tisku..."
                            else "e.g. Verified and queued for press..."),
                            reasonRequired = false,
                            onConfirm = noteOpt => state.acceptOrder(ord.id, noteOpt.getOrElse(""))
                          )
                        )
                      )
                    )
                  else if isOnHold then
                    Button(if isCs then "Obnovit objednávku →" else "Resume Order →")(
                      _.primary,
                      _.small,
                      onClick.run(
                        dialog.open(
                          ConfirmDialog.Config(
                            title = if isCs then "Obnovit z pozastavení" else "Resume from Hold",
                            message = if isCs then s"Obnovit objednávku ${ord.orderNumber.value} zpět do zpracování?"
                            else s"Resume order ${ord.orderNumber.value} from hold?",
                            confirmLabel = if isCs then "Obnovit" else "Resume",
                            cancelLabel = if isCs then "Zrušit" else "Cancel",
                            tone = ButtonTone.Primary,
                            reasonLabel = Some(if isCs then "Volitelná poznámka" else "Optional staff note"),
                            reasonRequired = false,
                            onConfirm = noteOpt => state.resumeOrderFromHold(ord.id, noteOpt.getOrElse(""))
                          )
                        )
                      )
                    )
                  else
                    val nextStageOpt: Option[(OrderStatus, String, String)] = ord.status match
                      case OrderStatus.Accepted =>
                        Some(
                          (
                            OrderStatus.InProduction,
                            if isCs then "Další krok: Ve výrobě →" else "Next stage: In Production →",
                            if isCs then "Označit: Ve výrobě" else "Mark In Production"
                          )
                        )
                      case OrderStatus.InProduction =>
                        Some(
                          (
                            OrderStatus.ReadyForDispatch,
                            if isCs then "Další krok: K expedici →" else "Next stage: Ready to Dispatch →",
                            if isCs then "Označit: K expedici" else "Mark Ready for Dispatch"
                          )
                        )
                      case OrderStatus.ReadyForDispatch =>
                        Some(
                          (
                            OrderStatus.Dispatched,
                            if isCs then "Další krok: Expedováno →" else "Next stage: Dispatched →",
                            if isCs then "Označit: Expedováno" else "Mark Dispatched"
                          )
                        )
                      case OrderStatus.Dispatched =>
                        Some(
                          (
                            OrderStatus.Completed,
                            if isCs then "Další krok: Dokončeno →" else "Next stage: Completed →",
                            if isCs then "Označit: Dokončeno" else "Mark Completed"
                          )
                        )
                      case _ => None

                    nextStageOpt match
                      case Some((target, btnLabel, dialogTitle)) =>
                        Button(btnLabel)(
                          _.primary,
                          _.small,
                          onClick.run(
                            dialog.open(
                              ConfirmDialog.Config(
                                title = dialogTitle,
                                message =
                                  if isCs then
                                    s"Posunout objednávku ${ord.orderNumber.value} do stavu „${orderStatusLabel(target, lang)}“?"
                                  else
                                    s"Move order ${ord.orderNumber.value} to stage “${orderStatusLabel(target, lang)}”?"
                                ,
                                confirmLabel = dialogTitle,
                                cancelLabel = if isCs then "Zrušit" else "Cancel",
                                tone = ButtonTone.Primary,
                                reasonLabel = Some(if isCs then "Volitelná poznámka" else "Optional note"),
                                reasonRequired = false,
                                onConfirm = noteOpt => state.advanceOrderStage(ord.id, target, noteOpt.getOrElse(""))
                              )
                            )
                          )
                        )
                      case None => UI.empty

                val paymentDialog: UIO[Unit] =
                  if !ord.isPaid then
                    dialog.open(
                      ConfirmDialog.Config(
                        title = if isCs then "Označit objednávku jako zaplacenou" else "Mark Order as Paid",
                        message = if isCs then s"Potvrdit úhradu objednávky ${ord.orderNumber.value}?"
                        else s"Mark order ${ord.orderNumber.value} as Paid?",
                        confirmLabel = if isCs then "Označit jako zaplaceno" else "Mark Paid",
                        cancelLabel = if isCs then "Zrušit" else "Cancel",
                        tone = ButtonTone.Primary,
                        reasonLabel = Some(if isCs then "Volitelná poznámka (např. číslo výpisu)"
                        else "Optional note (e.g. bank ref)"),
                        reasonRequired = false,
                        onConfirm = noteOpt =>
                          state.markOrderPaymentStatus(ord.id, PaymentStatus.Confirmed, noteOpt.getOrElse(""))
                      )
                    )
                  else
                    dialog.open(
                      ConfirmDialog.Config(
                        title = if isCs then "Označit jako nezaplaceno" else "Mark Order as Unpaid",
                        message = if isCs then s"Vrátit stav platby objednávky ${ord.orderNumber.value} na Nezaplaceno?"
                        else s"Revert payment status of ${ord.orderNumber.value} to Unpaid?",
                        confirmLabel = if isCs then "Označit nezaplaceno" else "Mark Unpaid",
                        cancelLabel = if isCs then "Zrušit" else "Cancel",
                        tone = ButtonTone.Warning,
                        reasonLabel = Some(if isCs then "Důvod změny" else "Reason"),
                        reasonRequired = false,
                        onConfirm =
                          noteOpt => state.markOrderPaymentStatus(ord.id, PaymentStatus.Pending, noteOpt.getOrElse(""))
                      )
                    )

                val holdDialog: UIO[Unit] =
                  dialog.open(
                    ConfirmDialog.Config(
                      title = if isCs then "Pozastavit objednávku" else "Put Order On Hold",
                      message = if isCs then s"Pozastavit zpracování objednávky ${ord.orderNumber.value}?"
                      else s"Put order ${ord.orderNumber.value} on hold?",
                      confirmLabel = if isCs then "Pozastavit" else "Put On Hold",
                      cancelLabel = if isCs then "Zrušit" else "Cancel",
                      tone = ButtonTone.Warning,
                      reasonLabel = Some(if isCs then "Důvod pozastavení" else "Hold reason"),
                      reasonPlaceholder = Some(if isCs then "Např. čekání na opravená tisková data..."
                      else "e.g. Waiting for corrected artwork PDF..."),
                      reasonRequired = true,
                      reasonErrorText = if isCs then "Zadejte důvod pozastavení." else "Please enter a hold reason.",
                      onConfirm = reasonOpt => state.putOrderOnHold(ord.id, reasonOpt.getOrElse(""))
                    )
                  )

                val cancelDialog: UIO[Unit] =
                  dialog.open(
                    ConfirmDialog.Config(
                      title = if isCs then "Zrušit objednávku" else "Cancel Order",
                      message = if isCs then s"Opravdu chcete trvale zrušit objednávku ${ord.orderNumber.value}?"
                      else s"Permanently cancel order ${ord.orderNumber.value}?",
                      confirmLabel = if isCs then "Zrušit objednávku" else "Cancel Order",
                      cancelLabel = if isCs then "Zpět" else "Back",
                      tone = ButtonTone.Danger,
                      reasonLabel = Some(if isCs then "Důvod zrušení" else "Cancellation reason"),
                      reasonPlaceholder = Some(if isCs then "Např. storno na žádost zákazníka..."
                      else "e.g. Cancelled at customer request..."),
                      reasonRequired = true,
                      reasonErrorText =
                        if isCs then "Zadejte důvod zrušení." else "Please enter a cancellation reason.",
                      onConfirm = reasonOpt => state.cancelOrder(ord.id, reasonOpt.getOrElse(""))
                    )
                  )

                // Secondary & destructive actions; the payment is apart from what happens to the order
                val otherActions: UI =
                  val payment = Option.when(canManage)(
                    MenuItem(t(if ord.isPaid then "adm-od-mark-unpaid" else "adm-od-confirm-payment"))(
                      _.tone := (if ord.isPaid then Tone.Warning else Tone.Info),
                      onClick.run(paymentDialog)
                    )
                  )
                  val hold = Option.when(canIntake && canPutOnHold)(
                    MenuItem(t("adm-od-put-hold"))(_.tone := Tone.Warning, onClick.run(holdDialog))
                  )
                  val cancel = Option.when(canIntake && canCancel)(
                    MenuItem(t("adm-od-cancel"))(_.danger, onClick.run(cancelDialog))
                  )
                  val order = hold.toList ++ cancel
                  if payment.isEmpty && order.isEmpty then UI.empty
                  else
                    Menu(if isCs then "Akce" else "Actions")(
                      _.alignEnd,
                      UI.fragment(payment.toList*),
                      if payment.isDefined && order.nonEmpty then MenuDivider else UI.empty,
                      UI.fragment(order*)
                    )

                /** A part of the order: a card of the page, or a flat one inside the side pane. */
                def part(key: String, actions: UI = UI.empty)(content: UI*): UI =
                  Card(if embedded then _.section else UI.empty, _.title(t(key)), _.actions(actions))(content*)

                /** Like [[part]] for a list of cards, which needs no frame of its own in the narrow side pane. */
                def listPart(key: String, actions: UI)(content: UI*): UI =
                  if embedded then
                    div(
                      cls := "mp-stack-sm",
                      div(
                        cls := "mp-row-between",
                        h2(cls  := "mp-section-title", margin := "0px", t(key)),
                        div(cls := "mp-row-xs", actions)
                      ),
                      content
                    )
                  else part(key, actions)(content*)

                // Reusable section blocks (rendered either in compact single-column tabs for embedded Master-Detail
                // or side-by-side in full-screen OrderDetail route)
                val statusBanners: UI = ord.status match
                  case OrderStatus.OnHold(reason) =>
                    Alert(Tone.Warning, orderStatusLabel(ord.status, lang))(_.text := reason.value)
                  case OrderStatus.Cancelled(reason) =>
                    Alert(Tone.Danger, orderStatusLabel(ord.status, lang))(_.text := reason.value)
                  case _ => UI.empty

                val summaryStrip: UI =
                  Card(_.section, _.tight)(
                    div(
                      cls      := "mp-row-between",
                      flexWrap := "wrap",
                      div(
                        cls      := "mp-row-sm",
                        flexWrap := "wrap",
                        span(
                          fontWeight := ("700"),
                          fontSize   := "13px",
                          color      := inkSecondary,
                          state.i18n.t("adm-od-priority-deadline")
                        ),
                        span(
                          fontWeight := ("800"),
                          fontSize   := "13px",
                          color      := brand,
                          s"⏱ ${formatInstant(ord.calculatedDeadline)}"
                        )
                      ),
                      span(
                        fontSize   := "18px",
                        fontWeight := ("800"),
                        color      := ink,
                        formatMoney(ord.totals.grandTotalGross, ord.totals.currency, lang)
                      )
                    ),
                    if ord.hasMixedSpeeds then
                      span(
                        fontSize   := "12px",
                        fontWeight := ("600"),
                        color      := amberInk,
                        state.i18n.t("adm-od-mixed-speeds")
                      )
                    else UI.empty
                  )

                def linesSection: UI =
                  listPart("adm-od-lines-card", CountBadge(ord.lines.size)())(
                    div(
                      cls := "mp-stack-sm",
                      ord.lines.toList.zipWithIndex.map { case (ln, lineIdx) =>
                        val showBreakdown = expandedBreakdowns.contains(ln.lineId)
                        val isEditingLine = editedLine.contains((ord.id, ln.lineId))
                        val lineArts      = artworks.filter { a =>
                          a.owner match
                            case ArtworkOwner.OrderLineRef(oid, idx) => oid == ord.id && idx == lineIdx
                            case _                                   => false
                        }
                        val lineArtworkBadge: UI =
                          if lineArts.isEmpty then
                            Badge(state.i18n.t("adm-od-artwork-missing-badge"))(_.tone := Tone.Danger)
                          else if lineArts.forall(_.status.isInstanceOf[ArtworkStatus.OperatorApproved]) then
                            Badge(if isCs then s"✓ Data schválena (${lineArts.size})"
                            else s"✓ Artwork Approved (${lineArts.size})")(_.tone := Tone.Success)
                          else
                            Badge(if isCs then s"⚠ Data ke kontrole (${lineArts.size})"
                            else s"⚠ Artwork Review (${lineArts.size})")(_.tone := Tone.Warning)

                        Card(
                          _.section,
                          _.title(s"#${lineIdx + 1} ${ln.product.categoryName(lang)}"),
                          _.subtitle(s"⏱ ${formatInstant(ln.estimatedDeadline(ord.placedAt))}"),
                          _.actions(
                            UI.fragment(
                              span(
                                fontWeight := ("800"),
                                fontSize   := "15px",
                                color      := ink,
                                formatMoney(ln.lineGrossTotal, ln.price.currency, lang)
                              ),
                              Button(if isCs then "Rozpis ceny" else "Price Breakdown")(
                                _.ghost,
                                _.small,
                                _.icon     := (if showBreakdown then Icon.ChevronDown else Icon.ChevronRight),
                                _.expanded := showBreakdown,
                                onClick.run(expandedBreakdownRef.updateAndGet { cur =>
                                  if cur.contains(ln.lineId) then cur - ln.lineId else cur + ln.lineId
                                }.unit)
                              ),
                              if canEditLines then
                                Button(state.i18n.t("adm-od-line-edit"))(
                                  _.expanded := isEditingLine,
                                  _.tone     := (if isEditingLine then ButtonTone.Primary else ButtonTone.Secondary),
                                  _.small,
                                  onClick.run(if isEditingLine then lineForm.close else lineForm.open(ord.id, ln))
                                )
                              else UI.empty
                            )
                          )
                        )(
                          div(
                            cls := "mp-row-wrap",
                            Badge(s"${ln.runQuantity.value} pcs × ${ln.copies.value}")(_.tone := Tone.Info),
                            Badge(speedLabel(ln.speed, lang))(
                              _.tone := (if ln.speed == ManufacturingSpeed.Express then Tone.Danger else Tone.Neutral)
                            ),
                            lineArtworkBadge
                          ), // Full technical specification per component
                          div(
                            cls := "mp-stack-xs",
                            ln.product.components.toList.map { comp =>
                              div(
                                flexDirection.column,
                                gap             := "2px",
                                padding         := "8px 10px",
                                borderRadius    := "8px",
                                backgroundColor := surface,
                                border          := s"1px solid ${Palette.edge}",
                                div(
                                  cls := "mp-row-wrap",
                                  span(
                                    fontWeight := ("700"),
                                    fontSize   := "12px",
                                    color      := ink,
                                    s"${comp.key.value}: ${comp.materialName(lang)}"
                                  ),
                                  comp.printingMethodId
                                    .map(pm => Badge(pm.value)())
                                    .getOrElse(UI.empty),
                                  comp.inkNotation.map(inkN => Badge(inkN)(_.tone := Tone.Info)).getOrElse(UI.empty)
                                ),
                                span(
                                  cls := "mp-small",
                                  s"${if isCs then "Čistý rozměr" else "Finished"}: ${formatDimension(comp.finishedSize)} · " +
                                    s"${if isCs then "Rozložený" else "Flat"}: ${formatDimension(comp.flatSize)} · " +
                                    s"${comp.sheetsUsed} ${if isCs then "archů" else "sheets"}"
                                ),
                                (LineSpecFormat.componentFinishes(comp, lang) match
                                  case Nil      => UI.empty
                                  case finishes =>
                                    span(
                                      cls := "mp-od-line-finishes",
                                      cls := "mp-small",
                                      s"${if isCs then "Zušlechtění" else "Finishes"}: ${finishes.mkString(" · ")}"
                                    )
                                )
                              )
                            }
                          ), // Ordered physical spec (orientation, bleed, binding, delivery format, …)
                          Facts(_.columns := 3, cls := "mp-od-line-spec")(
                            LineSpecFormat.specRows(ln.product.specs, lang).map((label, value) => Fact(label)(value))
                          ), // Product summary & plain-text staff specification note
                          ln.product.summaryNotes.map(n => div(cls := "mp-small", n)).getOrElse(UI.empty),
                          (ln.productionNote match {
                            case Some(cn) =>
                              Alert(Tone.Warning, t("adm-od-line-customer-note"))(
                                _.icon := Icon.Message,
                                _.body(p(whiteSpace := "pre-wrap", cn)),
                                cls := "mp-od-customer-note"
                              )
                            case None => UI.empty
                          }),
                          (ln.specNote match {
                            case Some(sn) =>
                              Alert(Tone.Info, if isCs then "Doplňující specifikace" else "Spec Note")(
                                _.icon := Icon.FileText,
                                _.text := sn
                              )
                            case None => UI.empty
                          }), // Expandable Price Breakdown
                          if showBreakdown then
                            Card(_.section, _.tight, _.title(t("adm-od-line-breakdown")))(
                              Facts(_.inline)(
                                Fact(if isCs then "Jednotková cena za sadu (bez DPH)" else "Per-copy Net")(
                                  formatMoney(ln.price.netAmount, ln.price.currency, lang)
                                ),
                                Fact(s"${if isCs then "DPH za sadu" else "Per-copy VAT"} (${ln.price.taxRate.value}%)")(
                                  formatMoney(ln.price.taxAmount, ln.price.currency, lang)
                                ),
                                Fact(if isCs then "Počet sad / kopií" else "Copies")(s"× ${ln.copies.value}")
                              ),
                              hr(cls := "mp-divider"),
                              Facts(_.inline)(
                                Fact(if isCs then "Celkem položka bez DPH" else "Line Net Total")(
                                  formatMoney(ln.lineNetTotal, ln.price.currency, lang)
                                ),
                                Fact(if isCs then "Celkem DPH" else "Line VAT Total")(
                                  formatMoney(ln.lineTaxTotal, ln.price.currency, lang)
                                ),
                                Fact(if isCs then "Celkem položka s DPH" else "Line Gross Total")(
                                  span(color := brand, formatMoney(ln.lineGrossTotal, ln.price.currency, lang))
                                )
                              ),
                              span(
                                cls := "mp-small",
                                s"Pricelist: ${ln.price.pricelistId.value} v${ln.price.pricelistVersion.value} · Quote: ${ln.price.quoteId.value}"
                              )
                            )
                          else UI.empty,
                          // Inline Edit Line form
                          if isEditingLine && canEditLines then
                            Card(_.section, _.tight, _.title(t("adm-od-line-edit")), _.active := true)(lineForm.ui)
                          else UI.empty
                        )
                      }
                    )
                  )

                // Identify printable line/component slots that are still missing artwork
                val missingArtworkSlots: List[(Int, OrderLine, ComponentSnapshot)] =
                  ord.lines.toList.zipWithIndex.flatMap { case (ln, lineIdx) =>
                    val printable = ln.product.components.toList.filter(_.printingMethodId.isDefined)
                    val comps     = if printable.nonEmpty then printable else ln.product.components.toList.take(1)
                    comps
                      .filterNot { comp =>
                        artworks.exists { a =>
                          a.componentKey == comp.key && (a.owner match
                            case ArtworkOwner.OrderLineRef(oid, idx) => oid == ord.id && idx == lineIdx
                            case _                                   => false)
                        }
                      }
                      .map(comp => (lineIdx, ln, comp))
                  }

                def artworkSection: UI =
                  listPart(
                    "adm-od-artwork-card",
                    UI.fragment(
                      CountBadge(artworks.size)(_.showZero),
                      if missingArtworkSlots.nonEmpty then
                        Badge(if isCs then s"Chybí: ${missingArtworkSlots.size}"
                        else s"Missing: ${missingArtworkSlots.size}")(_.tone := Tone.Danger)
                      else UI.empty
                    )
                  )(
                    if artworks.isEmpty then EmptyState(Icon.Image, t("adm-od-artwork-empty"))(_.compact)
                    else
                      div(
                        cls := "mp-stack-sm",
                        artworks.map { art =>
                          val rev       = art.latestRevision
                          val hasIssues =
                            rev.preflight.exists(rep => rep.checks.exists(ch => ch.outcome != CheckOutcome.Passed))
                          val lineContext: String = art.owner match
                            case ArtworkOwner.OrderLineRef(_, idx) if idx >= 0 && idx < ord.lines.size =>
                              s"#${idx + 1} ${ord.lines(idx).product.categoryName(lang)}"
                            case _ => ord.orderNumber.value
                          val ctxTitle      = Some(s"${ord.orderNumber.value} · $lineContext")
                          val showRevs      = expandedRevs.contains(art.id)
                          val showUploadFix = uploadFixTarget.contains(art.id)

                          def approveDialog: UIO[Unit] =
                            dialog.open(
                              ConfirmDialog.Config(
                                title = if isCs then "Schválit tisková data" else "Approve Artwork",
                                message =
                                  if isCs then s"Schválit soubor „${rev.file.fileName.value}“ pro výrobu?"
                                  else s"Approve “${rev.file.fileName.value}” for production?",
                                confirmLabel = if isCs then "Schválit" else "Approve",
                                cancelLabel = if isCs then "Zrušit" else "Cancel",
                                tone = ButtonTone.Primary,
                                onConfirm = _ => state.approveArtwork(ord.id, art.id, overrideFailures = false)
                              )
                            )

                          def overrideDialog: UIO[Unit] =
                            dialog.open(
                              ConfirmDialog.Config(
                                title = if isCs then "Schválit s upozorněním (výjimka)"
                                else "Approve with Warning Confirmation",
                                message =
                                  if isCs then
                                    s"Soubor „${rev.file.fileName.value}“ má preflight upozornění/chyby. Potvrďte, že přesto schvalujete data pro tisk."
                                  else
                                    s"“${rev.file.fileName.value}” has preflight warnings or failures. Confirm that you want to override and approve it for press anyway."
                                ,
                                confirmLabel = if isCs then "Potvrdit a schválit" else "Confirm & Approve",
                                cancelLabel = if isCs then "Zrušit" else "Cancel",
                                tone = ButtonTone.Warning,
                                onConfirm = _ => state.approveArtwork(ord.id, art.id, overrideFailures = true)
                              )
                            )

                          def requestChangesDialog: UIO[Unit] =
                            dialog.open(
                              ConfirmDialog.Config(
                                title = if isCs then "Vyžádat nové nahrání dat" else "Request Artwork Re-upload",
                                message = if isCs then
                                  s"Zákazník uvidí tuto zprávu u objednávky a bude moci nahrát opravený soubor."
                                else
                                  s"The customer will see this feedback on their order and be prompted to re-upload a corrected file."
                                ,
                                confirmLabel = if isCs then "Odeslat požadavek" else "Request Re-upload",
                                cancelLabel = if isCs then "Zrušit" else "Cancel",
                                tone = ButtonTone.Warning,
                                reasonLabel = Some(if isCs then "Instrukce pro zákazníka" else "Feedback for customer"),
                                reasonPlaceholder =
                                  Some(if isCs then "Např. nahrajte prosím PDF 300 DPI CMYK se spadávkou 3 mm..."
                                  else "e.g. Please re-upload at 300 DPI CMYK with 3mm bleed..."),
                                reasonRequired = true,
                                reasonErrorText = if isCs then "Popište prosím požadované úpravy."
                                else "Please describe the required fixes.",
                                onConfirm = msgOpt => state.requestArtworkChanges(ord.id, art.id, msgOpt.getOrElse(""))
                              )
                            )

                          def rejectDialog: UIO[Unit] =
                            dialog.open(
                              ConfirmDialog.Config(
                                title = if isCs then "Zamítnout tisková data" else "Reject Artwork",
                                message = if isCs then
                                  s"Zamítnout soubor „${rev.file.fileName.value}“ jako nepoužitelný pro výrobu?"
                                else s"Reject “${rev.file.fileName.value}” as unsuitable for production?",
                                confirmLabel = if isCs then "Zamítnout" else "Reject",
                                cancelLabel = if isCs then "Zrušit" else "Cancel",
                                tone = ButtonTone.Danger,
                                reasonLabel = Some(if isCs then "Důvod zamítnutí" else "Rejection reason"),
                                reasonPlaceholder =
                                  Some(if isCs then "Např. poškozený soubor / nekompatibilní formát..."
                                  else "e.g. Corrupted file / incompatible format..."),
                                reasonRequired = true,
                                reasonErrorText =
                                  if isCs then "Zadejte důvod zamítnutí." else "Please enter a rejection reason.",
                                onConfirm = rOpt => state.rejectArtwork(ord.id, art.id, rOpt.getOrElse(""))
                              )
                            )

                          Card(
                            _.section
                          )( // Header with thumbnail, file details, status badge, and quick file actions
                            div(
                              cls      := "mp-row-between",
                              flexWrap := "wrap",
                              div(
                                flexDirection.row,
                                alignItems := "center",
                                gap        := "12px",
                                minWidth   := "0px",
                                flexGrow   := "1",
                                ArtworkComponents.renderThumbnail(
                                  rev,
                                  state.blobLinks,
                                  sizePx = 56,
                                  onOpen = Some(() => state.artworkPreview.open(art, contextTitle = ctxTitle))
                                ),
                                div(
                                  cls      := "mp-stack-xs",
                                  minWidth := "0px",
                                  div(
                                    cls      := "mp-row-xs",
                                    flexWrap := "wrap",
                                    span(
                                      fontWeight := ("700"),
                                      fontSize   := "14px",
                                      color      := ink,
                                      s"${rev.file.fileName.value} (v${rev.revisionNumber})"
                                    ),
                                    artworkStatusBadge(art.status, lang),
                                    (art.source match
                                      case _: ArtworkSource.DesignStudio =>
                                        Badge(state.i18n.t("adm-od-design-badge"))(_.tone := Tone.Info)
                                      case ArtworkSource.CustomerUpload => UI.empty
                                    )
                                  ),
                                  span(
                                    cls := "mp-small",
                                    s"$lineContext · ${art.componentKey.value} · ${ArtworkComponents.formatFileSize(rev.file.original.size)} · ${formatInstant(rev.uploadedAt)}"
                                  ),
                                  div(
                                    cls      := "mp-row-xs",
                                    flexWrap := "wrap",
                                    Badge(s"${rev.extractedSpecs.resolutionDpi} DPI")(),
                                    Badge(formatDimension(rev.extractedSpecs.trimSize))(),
                                    Badge(rev.extractedSpecs.colorSpace.toString)(_.tone := Tone.Info),
                                    Badge(
                                      s"${rev.extractedSpecs.bleed.value} mm ${if isCs then "spad." else "bleed"}"
                                    )(),
                                    Badge(s"${rev.extractedSpecs.pageCount}p")()
                                  )
                                )
                              ),
                              div(
                                cls      := "mp-row-xs",
                                flexWrap := "wrap",
                                Button(state.i18n.t("adm-od-artwork-preview"))(
                                  _.small,
                                  onClick.run(state.artworkPreview.open(art, contextTitle = ctxTitle))
                                ),
                                ArtworkComponents.downloadButton(rev, state.blobLinks, lang),
                                ArtworkComponents.copyLinkButton(
                                  rev,
                                  state.blobLinks,
                                  lang,
                                  onCopied = state.notifyLinkCopied
                                )
                              )
                            ),
                            ( // Preflight checks
                              rev.preflight match {
                                case Some(rep) =>
                                  div(
                                    cls := "mp-stack-xs",
                                    rep.checks.map { ch =>
                                      val (tone, detail) = ch.outcome match
                                        case CheckOutcome.Passed       => (Tone.Success, "OK")
                                        case CheckOutcome.Warning(msg) => (Tone.Warning, msg)
                                        case CheckOutcome.Failed(msg)  => (Tone.Danger, msg)
                                      div(
                                        cls      := "mp-row-sm",
                                        flexWrap := "wrap",
                                        Badge(ch.kind.toString)(_.tone := tone),
                                        span(fontSize := "12px", color := inkSecondary, detail)
                                      )
                                    }
                                  )
                                case None => UI.empty
                              }
                            ),
                            (art.status match {
                              case ArtworkStatus.ChangesRequested(notes) =>
                                Alert(Tone.Warning, if isCs then "Požadavek na opravu" else "Re-upload Feedback")(
                                  _.text := notes.value
                                )
                              case ArtworkStatus.Rejected(reason) =>
                                Alert(Tone.Danger, if isCs then "Důvod zamítnutí" else "Rejection Reason")(
                                  _.text := reason.value
                                )
                              case _ => UI.empty
                            }),
                            ( // Backoffice-only Manufacturing PDF (Multi-RIP) panel for Design Studio artworks
                              art.source match {
                                case ArtworkSource.DesignStudio(_, snapIdOpt) =>
                                  renderManufacturingPdfPanel(
                                    state = state,
                                    orderId = ord.id,
                                    artworkId = art.id,
                                    snapshotIdOpt = snapIdOpt,
                                    profileChoiceRef = profileChoiceRef,
                                    idPrefix = idPrefix,
                                    lang = lang
                                  )
                                case ArtworkSource.CustomerUpload => UI.empty
                              }
                            ), // Staff review & prepress utility actions
                            div(
                              cls := "mp-action-bar",
                              // One way to approve is offered up front: with issues it is the override
                              if hasIssues then
                                Button(t("adm-od-artwork-override"))(_.warning, _.small, onClick.run(overrideDialog))
                              else Button(t("adm-od-artwork-approve"))(_.primary, _.small, onClick.run(approveDialog)),
                              Button(t("adm-od-artwork-request-changes"))(_.small, onClick.run(requestChangesDialog)),
                              Menu(t("adm-od-artwork-more"))(
                                _.alignEnd,
                                if hasIssues then UI.empty
                                else MenuItem(t("adm-od-artwork-override"))(onClick.run(overrideDialog)),
                                if canIntake then
                                  UI.fragment(
                                    MenuItem(t("adm-od-artwork-rerun-preflight"))(
                                      _.icon := Icon.Refresh,
                                      onClick.run(state.rerunArtworkPreflight(ord.id, art.id))
                                    ),
                                    MenuItem(
                                      t(if showUploadFix then "adm-od-artwork-upload-fix-hide"
                                      else "adm-od-artwork-upload-fix")
                                    )(
                                      _.icon := Icon.Upload,
                                      onClick.run(uploadFixTargetRef.set(if showUploadFix then None else Some(art.id)))
                                    )
                                  )
                                else UI.empty,
                                MenuItem(
                                  if showRevs then t("adm-od-artwork-revisions-hide")
                                  else
                                    state.i18n
                                      .t("adm-od-artwork-revisions", Map("count" -> art.allRevisions.size.toString))
                                )(
                                  _.icon := Icon.Clock,
                                  onClick.run(
                                    expandedRevisionsRef
                                      .update(cur => if cur.contains(art.id) then cur - art.id else cur + art.id)
                                  )
                                ),
                                MenuDivider,
                                MenuItem(t("adm-od-artwork-reject"))(_.danger, onClick.run(rejectDialog))
                              )
                            ), // Staff Prepress Fix / New Revision Drag & Drop Zone
                            if showUploadFix && canIntake then
                              Card(_.section, _.tight, _.active := true)(
                                ArtworkComponents.dropZone(
                                  i18n = state.i18n,
                                  zoneId = s"staff-fix-${ord.id.value}-${art.id.value}",
                                  expectedTrim = rev.extractedSpecs.trimSize,
                                  componentKey = art.componentKey,
                                  lang = lang,
                                  upload = state.staffUploads.zone(
                                    StaffArtworkSlot.Revision(ord.id, art.id, rev.extractedSpecs.trimSize)
                                  ),
                                  titleOpt = Some(
                                    if isCs then "Opravený tiskový soubor (nová revize)"
                                    else "Prepress-fixed artwork (uploads as new revision)"
                                  ),
                                  compact = true,
                                  showDemoQuickAttach = true
                                )
                              )
                            else UI.empty, // Collapsible Full Revision History
                            if showRevs then
                              Card(_.section, _.tight)(
                                art.allRevisions.reverse.map { r =>
                                  div(
                                    cls             := "mp-row-between",
                                    flexWrap        := "wrap",
                                    padding         := "6px 8px",
                                    borderRadius    := "8px",
                                    backgroundColor := surfaceAlt,
                                    div(
                                      cls      := "mp-row-xs",
                                      flexWrap := "wrap",
                                      Badge(s"v${r.revisionNumber}")(
                                        _.tone := (if r.revisionNumber == rev.revisionNumber then Tone.Info
                                                   else Tone.Neutral)
                                      ),
                                      span(
                                        fontSize   := "12px",
                                        fontWeight := ("600"),
                                        color      := ink,
                                        r.file.fileName.value
                                      ),
                                      span(
                                        cls := "mp-small",
                                        s"${ArtworkComponents.formatFileSize(r.file.original.size)} · ${formatInstant(r.uploadedAt)}"
                                      )
                                    ),
                                    div(
                                      cls := "mp-row-xs",
                                      Button(state.i18n.t("adm-od-artwork-preview"))(
                                        _.ghost,
                                        _.small,
                                        onClick.run(
                                          state.artworkPreview
                                            .open(art, revisionNumber = Some(r.revisionNumber), contextTitle = ctxTitle)
                                        )
                                      ),
                                      ArtworkComponents.downloadButton(r, state.blobLinks, lang)
                                    )
                                  )
                                }
                              )
                            else UI.empty
                          )
                        }
                      )
                    , // Missing Artwork Slots — allow staff to attach artwork directly to any line
                    if missingArtworkSlots.nonEmpty && canIntake then
                      div(
                        cls       := "mp-stack-sm",
                        padding   := "10px 0px 0px 0px",
                        borderTop := s"1px solid ${Palette.edge}",
                        missingArtworkSlots.map { case (lineIdx, ln, comp) =>
                          Card(
                            _.section,
                            _.tight,
                            _.title(s"#${lineIdx + 1} ${ln.product.categoryName(lang)} · ${comp.key.value}"),
                            _.actions(Badge(t("adm-od-artwork-missing-badge"))(_.tone := Tone.Danger))
                          )(
                            ArtworkComponents.dropZone(
                              i18n = state.i18n,
                              zoneId = s"staff-missing-${ord.id.value}-$lineIdx-${comp.key.value}",
                              expectedTrim = comp.finishedSize,
                              componentKey = comp.key,
                              lang = lang,
                              upload = state.staffUploads.zone(
                                StaffArtworkSlot.Line(ord.id, lineIdx, comp.key, comp.finishedSize)
                              ),
                              titleOpt = Some(
                                if isCs then
                                  s"Nahrát data pro #${lineIdx + 1} ${ln.product.categoryName(lang)} (${comp.key.value})"
                                else
                                  s"Upload artwork for #${lineIdx + 1} ${ln.product.categoryName(lang)} (${comp.key.value})"
                              ),
                              compact = true,
                              showDemoQuickAttach = true
                            )
                          )
                        }
                      )
                    else UI.empty
                  )

                def paymentSection: UI =
                  part("adm-od-payment-card", paymentStatusBadge(ord.payment.status, lang))(
                    span(cls := "mp-small", t("adm-od-payment-b2b-hint")),
                    Facts(_.columns := 2)(
                      Fact(if isCs then "Platební metoda" else "Payment Method")(
                        paymentMethodLabel(ord.payment.method, lang)
                      ),
                      ord.payment.externalReference.map(r => Fact("Reference")(r)),
                      ord.payment.confirmedAt.map(at =>
                        Fact(if isCs then "Potvrzeno dne" else "Confirmed At")(formatInstant(at))
                      )
                    ),
                    if canManage then
                      div(
                        cls := "mp-row-wrap",
                        Button(t(if ord.isPaid then "adm-od-mark-unpaid" else "adm-od-confirm-payment"))(
                          _.tone := (if ord.isPaid then ButtonTone.Secondary else ButtonTone.Primary),
                          _.small,
                          onClick.run(paymentDialog)
                        )
                      )
                    else UI.empty
                  )

                def customerSection: UI =
                  part("adm-od-customer-card")(
                    Facts(_.columns := 2)(
                      Fact(if isCs then "Zákazník" else "Customer")(
                        div(
                          cls := "mp-row-wrap",
                          ord.customer.customerId match
                            case Some(cid) =>
                              Button(ord.customer.fullName.value)(
                                _.ghost,
                                _.extraSmall,
                                _.iconEnd := Icon.ChevronRight,
                                onClick.run(state.openCustomer(cid))
                              )
                            // A guest has no account to open
                            case None => span(ord.customer.fullName.value)
                          ,
                          span(s"(${ord.customer.segment})")
                        )
                      ),
                      ord.customer.companyName.map(cn =>
                        Fact(if isCs then "Firma" else "Company")(
                          s"${cn.value}${ord.customer.companyRegNo.map(r => s" · IČO ${r.value}").getOrElse("")}${ord.customer.vatId.map(v => s" · DIČ ${v.value}").getOrElse("")}"
                        )
                      ),
                      Fact("E-mail")(ord.customer.email.value),
                      Fact(if isCs then "Fakturační adresa" else "Billing Address")(
                        s"${ord.billingAddress.street.value}, ${ord.billingAddress.postalCode.value} ${ord.billingAddress.city.value}, ${ord.billingAddress.countryCode.value}"
                      ),
                      Fact(if isCs then "Doručení" else "Delivery")(ord.delivery match
                        case DeliverySelection.ShopPickup(locId)          => s"Shop Pickup (${locId.value})"
                        case DeliverySelection.Courier(svcId, addr, _, _) =>
                          s"Courier (${svcId.value}) → ${addr.street.value}, ${addr.city.value}")
                    ),
                    ord.customerNote.map(cn => Alert(Tone.Info, t("adm-od-customer-note"))(_.text := cn))
                  )

                def totalsSection: UI =
                  def amount(m: Money): String = formatMoney(m, ord.totals.currency, lang)
                  part("adm-od-totals-card")(
                    Facts(_.inline)(
                      Fact(t("adm-od-subtotal"))(amount(ord.totals.linesNetTotal)),
                      if ord.totals.promoDiscountNet.isPositive then
                        Fact(ord.appliedPromo.map(_.code.value).getOrElse("Promo"))(
                          span(color := emeraldInk, s"−${amount(ord.totals.promoDiscountNet)}")
                        )
                      else UI.empty,
                      Fact(t("adm-od-shipping"))(amount(ord.totals.shippingNet)),
                      Fact(t("adm-od-vat"))(amount(ord.totals.taxTotal))
                    ),
                    hr(cls := "mp-divider"),
                    div(
                      cls := "mp-row-between",
                      span(fontWeight := ("800"), fontSize := "15px", color := ink, t("adm-od-grand-total")),
                      span(
                        fontWeight := ("800"),
                        fontSize   := "18px",
                        color      := brand,
                        amount(ord.totals.grandTotalGross)
                      )
                    )
                  )

                def notesSection: UI =
                  part("adm-od-notes-card", CountBadge(ord.internalNotes.size)(_.showZero))(
                    if ord.internalNotes.isEmpty then EmptyState(Icon.Message, t("adm-od-notes-empty"))(_.compact)
                    else
                      div(
                        cls := "mp-stack-sm",
                        ord.internalNotes.map { n =>
                          div(
                            flexDirection.column,
                            gap             := "3px",
                            padding         := "10px 12px",
                            borderRadius    := "10px",
                            backgroundColor := surfaceAlt,
                            border          := s"1px solid ${Palette.edge}",
                            div(
                              cls := "mp-row-between",
                              span(
                                fontWeight := ("700"),
                                fontSize   := "12px",
                                color      := ink,
                                n.authorName.map(_.value).getOrElse(n.authorId.value)
                              ),
                              span(cls := "mp-small", formatInstant(n.createdAt))
                            ),
                            span(fontSize := "13px", color := inkSecondary, n.text.value)
                          )
                        }
                      )
                    ,
                    noteForm.ui
                  )

                def timelineSection: UI =
                  part("adm-od-timeline-card")(
                    div(
                      cls := "mp-timeline",
                      ord.statusHistory.map { ev =>
                        val actorText = ev.actor match
                          case OrderActor.System                => "System"
                          case OrderActor.Customer(_, name)     => s"Customer: ${name.value}"
                          case OrderActor.Employee(id, nameOpt) => s"Staff: ${nameOpt.map(_.value).getOrElse(id.value)}"
                        div(
                          cls := "mp-stack-xs",
                          div(
                            cls      := "mp-row-sm",
                            flexWrap := "wrap",
                            ev.from
                              .map(f => span(cls := "mp-small", s"${orderStatusLabel(f, lang)} → "))
                              .getOrElse(UI.empty),
                            Badge(orderStatusLabel(ev.to, lang))(_.tone := orderStatusTone(ev.to))
                          ),
                          div(cls := "mp-small", s"$actorText · ${formatInstant(ev.occurredAt)}"),
                          ev.note
                            .map(n => div(fontSize := "12px", color := inkSecondary, s"“$n”"))
                            .getOrElse(UI.empty)
                        )
                      }
                    )
                  )

                // Single-line Detail Header: Headline + separated Status Proceed button + Actions dropdown;
                // Status / Payment / Priority badges cleanly below the headline
                val detailHeader: UI =
                  div(
                    cls := "mp-detail-head",
                    div(
                      cls      := "mp-detail-head-row",
                      flexWrap := "wrap",
                      div(
                        cls      := "mp-row-sm",
                        minWidth := "0px",
                        flexGrow := "1",
                        if !embedded then
                          Button(state.i18n.t("adm-od-back"))(
                            _.small,
                            _.icon := Icon.ArrowLeft,
                            flexShrink := "0",
                            onClick.run(state.navigate(AdminRoute.Orders))
                          )
                        else UI.empty,
                        h1(
                          margin     := "0px",
                          fontSize   := s"${if embedded then "19px" else "24px"}",
                          fontWeight := ("800"),
                          color      := ink,
                          whiteSpace := "nowrap",
                          ord.orderNumber.value
                        )
                      ),
                      if canIntake || canManage then
                        div(
                          cls := "mp-action-bar",
                          primaryProceedBtn,
                          otherActions
                        )
                      else Badge(if isCs then "Pouze čtení (Prepress)" else "Read-only Intake (Prepress)")()
                    ),
                    div(
                      cls := "mp-detail-tags-row",
                      Badge(orderStatusLabel(ord.status, lang))(_.tone := orderStatusTone(ord.status)),
                      paymentStatusBadge(ord.payment.status, lang),
                      priorityBadge(ord.priority, lang),
                      span(
                        cls := "mp-small",
                        s"· ${ord.customer.companyName.map(_.value).getOrElse(ord.customer.fullName.value)}"
                      )
                    )
                  )

                def count(tab: DetailTab): Option[Int] = tab match
                  case DetailTab.Items           => Some(ord.lines.size)
                  case DetailTab.Artwork         => Some(artworks.size)
                  case DetailTab.CustomerPayment => None
                  case DetailTab.NotesHistory    => Some(ord.internalNotes.size + ord.statusHistory.size)

                div(
                  cls   := "mp-stack-md",
                  width := "100%",
                  detailHeader,
                  statusBanners,
                  Stepper(t("adm-od-progress"), OrderProgress.steps(ord, lang))(),
                  summaryStrip,
                  if embedded then
                    // Master-Detail side pane: clean single-column scrollable layout with compact sub-tabs
                    Tabs(FieldPort.over(s"$idPrefix-tab", detailTabRef), ord.orderNumber.value)(
                      DetailTab.values.toSeq,
                      _.label(lang)
                    )(
                      _.compact,
                      _.count(count),
                      _.panels {
                        case DetailTab.Items           => div(cls := "mp-stack-md", linesSection, totalsSection)
                        case DetailTab.Artwork         => artworkSection
                        case DetailTab.CustomerPayment => div(cls := "mp-stack-md", paymentSection, customerSection)
                        case DetailTab.NotesHistory    => div(cls := "mp-stack-md", notesSection, timelineSection)
                      }
                    )
                  else
                    // Full-screen dedicated OrderDetail route: spacious 2-column layout with all cards visible
                    div(
                      cls := "mp-admin-split",
                      div(
                        cls := "mp-admin-split-right",
                        linesSection,
                        artworkSection
                      ),
                      div(
                        cls := "mp-admin-split-left",
                        paymentSection,
                        customerSection,
                        totalsSection,
                        notesSection,
                        timelineSection
                      )
                    )
                )
        },
        dialog.render(using state.i18n)
      )

  /** Backoffice-only Manufacturing PDF controls for Design Studio artworks:
    * pick any target RIP/press profile (RasterLink, GoSign Combined/Split, VersaWorks, Onyx/Caldera, Press PDF/X-4),
    * trigger generation, and download staff-authenticated output PDF(s).
    */
  private def renderManufacturingPdfPanel(
      state: BackofficeState,
      orderId: OrderId,
      artworkId: ArtworkId,
      snapshotIdOpt: Option[DesignSnapshotId],
      profileChoiceRef: VarRef[Map[DesignSnapshotId, ProductionProfileId]],
      idPrefix: String,
      lang: Language
  )(using AppI18n[Language]): UI =
    state.productionProfiles
      .combineLatest(state.selectedOrderSnapshots)
      .combineLatest(state.selectedOrderProductionOutputs)
      .combineLatest(state.generatingProductionFor)
      .render { case (((profiles, snapshots), outputs), generatingOpt) =>
        val snapOpt = snapshotIdOpt
          .flatMap(sid => snapshots.find(_.id == sid))
          .orElse(snapshots.find(_.artworkId == artworkId))
        val availableProfiles = if profiles.nonEmpty then profiles else ProductionProfiles.all

        snapOpt match
          case None       => UI.empty
          case Some(snap) =>
            val recommended  = ProductionProfiles.recommendFor(snap.document)
            val chosen       = profileChoiceRef.mapDistinct(_.getOrElse(snap.id, recommended.id))
            val snapOutputs  = outputs.filter(_.snapshotId == snap.id)
            val isGenerating = generatingOpt.contains(snap.id)
            val hasPending   = snapOutputs
              .exists(o => o.status == ProductionOutputStatus.Queued || o.status == ProductionOutputStatus.Generating)

            Card(
              _.section,
              _.tight,
              _.icon := Icon.FileText,
              _.title(state.i18n.t("adm-od-pdf-title")),
              _.subtitle(s"${snap.name} · r${snap.sourceRevision}"),
              if hasPending then
                _.actions(
                  Button(state.i18n.t("adm-od-pdf-refresh"))(_.small, onClick.run(state.refreshOrderDetail(orderId)))
                )
              else UI.empty
            )(
              div(
                flexDirection.row,
                alignItems := "center",
                gap        := "8px",
                flexWrap   := "wrap",
                SelectField(
                  FieldPort.of[ProductionProfileId](s"$idPrefix-rip-${snap.id.value}", chosen)(pid =>
                    profileChoiceRef.update(_.updated(snap.id, pid))
                  ),
                  state.i18n.t("adm-od-pdf-profile")
                )(availableProfiles.map(_.id), pid => availableProfiles.find(_.id == pid).fold(pid.value)(_.name))(
                  _.hideLabel,
                  _.small
                ),
                Button(state.i18n.t(if isGenerating then "adm-od-pdf-generating" else "adm-od-pdf-generate"))(
                  _.primary,
                  _.small,
                  _.disabled := isGenerating,
                  onClick.run(chosen.current.flatMap(state.generateProductionPdf(orderId, snap.id, _)))
                )
              ),
              if snapOutputs.isEmpty then p(cls := "mp-small", margin := "0px", state.i18n.t("adm-od-pdf-empty"))
              else
                div(
                  cls := "mp-stack-xs",
                  snapOutputs.map { out =>
                    val (stKey, stTone) = out.status match
                      case ProductionOutputStatus.Ready      => ("adm-od-pdf-status-ready", Tone.Success)
                      case ProductionOutputStatus.Generating => ("adm-od-pdf-status-generating", Tone.Warning)
                      case ProductionOutputStatus.Queued     => ("adm-od-pdf-status-queued", Tone.Neutral)
                      case ProductionOutputStatus.Failed(_)  => ("adm-od-pdf-status-failed", Tone.Danger)

                    div(
                      flexDirection.column,
                      gap             := "6px",
                      padding         := "8px",
                      borderRadius    := "8px",
                      backgroundColor := surfaceAlt,
                      border          := s"1px solid ${Palette.edge}",
                      div(
                        cls      := "mp-row-between",
                        flexWrap := "wrap",
                        div(
                          cls      := "mp-row-xs",
                          flexWrap := "wrap",
                          span(fontWeight := ("600"), fontSize := "12px", color := ink, out.profileName),
                          Badge(out.ripProvider.toString)(_.tone := Tone.Info),
                          Badge(state.i18n.t(stKey))(_.tone := stTone),
                          span(cls := "mp-small", formatInstant(out.createdAt))
                        ),
                        if out.files.nonEmpty then
                          div(
                            cls      := "mp-row-xs",
                            flexWrap := "wrap",
                            out.files.map { f =>
                              val dlKey = f.role match
                                case ProductionFileRole.Combined => "adm-od-pdf-download-combined"
                                case ProductionFileRole.Print    =>
                                  if out.files.size == 1 then "adm-od-pdf-download-combined"
                                  else "adm-od-pdf-download-print"
                                case ProductionFileRole.Cut => "adm-od-pdf-download-cut"
                              Button(state.i18n.t(dlKey))(
                                _.small,
                                _.icon := Icon.Download,
                                onClick.run(state.downloadProductionPdf(out.id, f.role))
                              )
                            }
                          )
                        else UI.empty
                      ),
                      (out.status match
                        case ProductionOutputStatus.Failed(reason) =>
                          span(fontSize := "12px", color := Palette.roseInk, reason)
                        case _ => UI.empty
                      )
                    )
                  }
                )
            )
      }
