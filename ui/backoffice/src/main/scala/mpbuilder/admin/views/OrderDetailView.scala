package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.{AdminRoute, BackofficeState, StaffArtworkSlot}
import mpbuilder.artwork.{ArtworkOwner, ArtworkSource, ArtworkStatus, CheckOutcome}
import mpbuilder.design.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{ActionMenu, ConfirmDialog, TabBar}
import mpbuilder.ui.shared.components.{ArtworkComponents, LineSpecFormat}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Order Detail & Manual Intake Workspace:
  *   - Single-line detail header: Headline on left, separated clearly-labeled Status Proceed button
  *     + collapsed `ActionMenu` dropdown (Payment toggle, Put On Hold, Cancel) on right;
  *     status, payment, priority & deadline badges cleanly underneath
  *   - Embedded mode (Master-Detail side pane): single-column scrollable layout with compact sub-tabs
  *     (Items & Summary | Artwork | Customer & Payment | Notes & History)
  *   - Full-screen mode (`AdminRoute.OrderDetail`): spacious two-column workspace with `← Back` nav
  */
object OrderDetailView:

  private enum DetailTab:
    case Items, Artwork, CustomerPayment, NotesHistory

  private final case class LineEditDraft(
      lineId: OrderLineId,
      runQty: String,
      copies: String,
      speed: ManufacturingSpeed,
      specNote: String
  )

  def render(state: BackofficeState, embedded: Boolean = false): IO[UI] =
    for
      dialog               <- ConfirmDialog.Handle.make
      actionMenu           <- ActionMenu.Handle.make
      detailTabRef         <- Ref.init[DetailTab](DetailTab.Items)
      expandedBreakdownRef <- Ref.init[Set[OrderLineId]](Set.empty)
      expandedRevisionsRef <- Ref.init[Set[ArtworkId]](Set.empty)
      uploadFixTargetRef   <- Ref.init[Option[ArtworkId]](None)
      lineEditRef          <- Ref.init[Option[LineEditDraft]](None)
      internalNoteRef      <- Ref.init("")
      profileChoiceRef     <- Ref.init[Map[DesignSnapshotId, ProductionProfileId]](Map.empty)
    yield
      val combined =
        state.selectedOrder
          .combineLatest(state.selectedOrderArtwork)
          .combineLatest(expandedBreakdownRef)
          .combineLatest(expandedRevisionsRef)
          .combineLatest(uploadFixTargetRef)
          .combineLatest(lineEditRef)
          .combineLatest(detailTabRef)
          .combineLatest(state.auth)
          .combineLatest(state.i18n.language)

      UI.fragment(
        combined.render {
          case (
                (
                  (
                    (((((orderOpt, artworks), expandedBreakdowns), expandedRevs), uploadFixTarget), lineEditOpt),
                    activeDetailTab
                  ),
                  authOpt
                ),
                lang
              ) =>
            val isCs      = lang == Language.Cs
            val canIntake = state.canIntake(authOpt)
            val canManage = state.canManage(authOpt)

            orderOpt match
              case None =>
                div(
                  cls := "mp-card",
                  div(
                    cls := "mp-row-between",
                    span(cls := "mp-muted", if isCs then "Načítání objednávky..." else "Loading order..."),
                    if !embedded then
                      button(
                        cls := "mp-btn mp-btn-secondary mp-btn-sm",
                        onClick.run(state.navigate(AdminRoute.Orders)),
                        Icons(Icon.ArrowLeft, 15),
                        span(state.i18n.t("adm-od-back"))
                      )
                    else UI.empty
                  )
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
                    button(
                      cls        := "mp-btn mp-btn-primary mp-btn-sm",
                      whiteSpace := "nowrap",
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
                            tone = ConfirmDialog.DialogTone.Primary,
                            reasonLabel = Some(if isCs then "Volitelná poznámka" else "Optional staff note"),
                            reasonPlaceholder = Some(if isCs then "Např. data zkontrolována, předáno tisku..."
                            else "e.g. Verified and queued for press..."),
                            reasonRequired = false,
                            onConfirm = noteOpt => state.acceptOrder(ord.id, noteOpt.getOrElse(""))
                          )
                        )
                      ),
                      if isCs then "Další krok: Přijmout →" else "Next stage: Accept →"
                    )
                  else if isOnHold then
                    button(
                      cls        := "mp-btn mp-btn-primary mp-btn-sm",
                      whiteSpace := "nowrap",
                      onClick.run(
                        dialog.open(
                          ConfirmDialog.Config(
                            title = if isCs then "Obnovit z pozastavení" else "Resume from Hold",
                            message = if isCs then s"Obnovit objednávku ${ord.orderNumber.value} zpět do zpracování?"
                            else s"Resume order ${ord.orderNumber.value} from hold?",
                            confirmLabel = if isCs then "Obnovit" else "Resume",
                            cancelLabel = if isCs then "Zrušit" else "Cancel",
                            tone = ConfirmDialog.DialogTone.Primary,
                            reasonLabel = Some(if isCs then "Volitelná poznámka" else "Optional staff note"),
                            reasonRequired = false,
                            onConfirm = noteOpt => state.resumeOrderFromHold(ord.id, noteOpt.getOrElse(""))
                          )
                        )
                      ),
                      if isCs then "Obnovit objednávku →" else "Resume Order →"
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
                        button(
                          cls        := "mp-btn mp-btn-primary mp-btn-sm",
                          whiteSpace := "nowrap",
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
                                tone = ConfirmDialog.DialogTone.Primary,
                                reasonLabel = Some(if isCs then "Volitelná poznámka" else "Optional note"),
                                reasonRequired = false,
                                onConfirm = noteOpt => state.advanceOrderStage(ord.id, target, noteOpt.getOrElse(""))
                              )
                            )
                          ),
                          btnLabel
                        )
                      case None => UI.empty

                // Secondary & destructive actions collapsed into ActionMenu dropdown
                val paymentMenuItem: List[ActionMenu.Item] =
                  if !canManage then Nil
                  else if !ord.isPaid then
                    List(
                      ActionMenu.Item(
                        label = span(state.i18n.t("adm-od-confirm-payment")),
                        tone = ActionMenu.ItemTone.Primary,
                        onClick = () =>
                          dialog.open(
                            ConfirmDialog.Config(
                              title = if isCs then "Označit objednávku jako zaplacenou" else "Mark Order as Paid",
                              message = if isCs then s"Potvrdit úhradu objednávky ${ord.orderNumber.value}?"
                              else s"Mark order ${ord.orderNumber.value} as Paid?",
                              confirmLabel = if isCs then "Označit jako zaplaceno" else "Mark Paid",
                              cancelLabel = if isCs then "Zrušit" else "Cancel",
                              tone = ConfirmDialog.DialogTone.Primary,
                              reasonLabel = Some(if isCs then "Volitelná poznámka (např. číslo výpisu)"
                              else "Optional note (e.g. bank ref)"),
                              reasonRequired = false,
                              onConfirm = noteOpt =>
                                state.markOrderPaymentStatus(ord.id, PaymentStatus.Confirmed, noteOpt.getOrElse(""))
                            )
                          )
                      )
                    )
                  else
                    List(
                      ActionMenu.Item(
                        label = span(state.i18n.t("adm-od-mark-unpaid")),
                        tone = ActionMenu.ItemTone.Amber,
                        onClick = () =>
                          dialog.open(
                            ConfirmDialog.Config(
                              title = if isCs then "Označit jako nezaplaceno" else "Mark Order as Unpaid",
                              message =
                                if isCs then s"Vrátit stav platby objednávky ${ord.orderNumber.value} na Nezaplaceno?"
                                else s"Revert payment status of ${ord.orderNumber.value} to Unpaid?",
                              confirmLabel = if isCs then "Označit nezaplaceno" else "Mark Unpaid",
                              cancelLabel = if isCs then "Zrušit" else "Cancel",
                              tone = ConfirmDialog.DialogTone.Amber,
                              reasonLabel = Some(if isCs then "Důvod změny" else "Reason"),
                              reasonRequired = false,
                              onConfirm = noteOpt =>
                                state.markOrderPaymentStatus(ord.id, PaymentStatus.Pending, noteOpt.getOrElse(""))
                            )
                          )
                      )
                    )

                val holdMenuItem: List[ActionMenu.Item] =
                  if canIntake && canPutOnHold then
                    List(
                      ActionMenu.Item(
                        label = span(state.i18n.t("adm-od-put-hold")),
                        tone = ActionMenu.ItemTone.Amber,
                        dividerBefore = paymentMenuItem.nonEmpty,
                        onClick = () =>
                          dialog.open(
                            ConfirmDialog.Config(
                              title = if isCs then "Pozastavit objednávku" else "Put Order On Hold",
                              message = if isCs then s"Pozastavit zpracování objednávky ${ord.orderNumber.value}?"
                              else s"Put order ${ord.orderNumber.value} on hold?",
                              confirmLabel = if isCs then "Pozastavit" else "Put On Hold",
                              cancelLabel = if isCs then "Zrušit" else "Cancel",
                              tone = ConfirmDialog.DialogTone.Amber,
                              reasonLabel = Some(if isCs then "Důvod pozastavení" else "Hold reason"),
                              reasonPlaceholder = Some(if isCs then "Např. čekání na opravená tisková data..."
                              else "e.g. Waiting for corrected artwork PDF..."),
                              reasonRequired = true,
                              reasonErrorText =
                                if isCs then "Zadejte důvod pozastavení." else "Please enter a hold reason.",
                              onConfirm = reasonOpt => state.putOrderOnHold(ord.id, reasonOpt.getOrElse(""))
                            )
                          )
                      )
                    )
                  else Nil

                val cancelMenuItem: List[ActionMenu.Item] =
                  if canIntake && canCancel then
                    List(
                      ActionMenu.Item(
                        label = span(state.i18n.t("adm-od-cancel")),
                        tone = ActionMenu.ItemTone.Danger,
                        dividerBefore = holdMenuItem.isEmpty && paymentMenuItem.nonEmpty,
                        onClick = () =>
                          dialog.open(
                            ConfirmDialog.Config(
                              title = if isCs then "Zrušit objednávku" else "Cancel Order",
                              message =
                                if isCs then s"Opravdu chcete trvale zrušit objednávku ${ord.orderNumber.value}?"
                                else s"Permanently cancel order ${ord.orderNumber.value}?",
                              confirmLabel = if isCs then "Zrušit objednávku" else "Cancel Order",
                              cancelLabel = if isCs then "Zpět" else "Back",
                              tone = ConfirmDialog.DialogTone.Danger,
                              reasonLabel = Some(if isCs then "Důvod zrušení" else "Cancellation reason"),
                              reasonPlaceholder = Some(if isCs then "Např. storno na žádost zákazníka..."
                              else "e.g. Cancelled at customer request..."),
                              reasonRequired = true,
                              reasonErrorText =
                                if isCs then "Zadejte důvod zrušení." else "Please enter a cancellation reason.",
                              onConfirm = reasonOpt => state.cancelOrder(ord.id, reasonOpt.getOrElse(""))
                            )
                          )
                      )
                    )
                  else Nil

                val secondaryMenuItems = paymentMenuItem ++ holdMenuItem ++ cancelMenuItem

                // Reusable section blocks (rendered either in compact single-column tabs for embedded Master-Detail
                // or side-by-side in full-screen OrderDetail route)
                val statusBanners: UI = ord.status match
                  case OrderStatus.OnHold(reason) =>
                    alertBanner(BadgeTone.Amber, span(orderStatusLabel(ord.status, lang)), List(reason.value))
                  case OrderStatus.Cancelled(reason) =>
                    alertBanner(BadgeTone.Rose, span(orderStatusLabel(ord.status, lang)), List(reason.value))
                  case _ => UI.empty

                val summaryStrip: UI =
                  div(
                    flexDirection.column,
                    gap             := "6px",
                    padding         := "12px 14px",
                    borderRadius    := "12px",
                    backgroundColor := surfaceAlt,
                    border          := s"1px solid ${Palette.borderDefault}",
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

                val linesSection: UI =
                  div(
                    cls := "mp-stack-sm",
                    div(
                      cls := "mp-row-between",
                      h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-od-lines-card")),
                      badge(ord.lines.size.toString, BadgeTone.Neutral)
                    ),
                    div(
                      cls := "mp-stack-sm",
                      ord.lines.toList.zipWithIndex.map { case (ln, lineIdx) =>
                        val showBreakdown = expandedBreakdowns.contains(ln.lineId)
                        val isEditingLine = lineEditOpt.exists(_.lineId == ln.lineId)
                        val lineArts      = artworks.filter { a =>
                          a.owner match
                            case ArtworkOwner.OrderLineRef(oid, idx) => oid == ord.id && idx == lineIdx
                            case _                                   => false
                        }
                        val lineArtworkBadge: UI =
                          if lineArts.isEmpty then
                            reactiveBadge(state.i18n.t("adm-od-artwork-missing-badge"), BadgeTone.Rose)
                          else if lineArts.forall(_.status.isInstanceOf[ArtworkStatus.OperatorApproved]) then
                            badge(
                              if isCs then s"✓ Data schválena (${lineArts.size})"
                              else s"✓ Artwork Approved (${lineArts.size})",
                              BadgeTone.Emerald
                            )
                          else
                            badge(
                              if isCs then s"⚠ Data ke kontrole (${lineArts.size})"
                              else s"⚠ Artwork Review (${lineArts.size})",
                              BadgeTone.Amber
                            )

                        div(
                          flexDirection.column,
                          gap             := "10px",
                          padding         := "14px",
                          borderRadius    := "12px",
                          backgroundColor := surfaceAlt,
                          border          := s"1px solid ${Palette.borderDefault}", // Line header
                          div(
                            cls      := "mp-row-between",
                            flexWrap := "wrap",
                            div(
                              cls      := "mp-row-sm",
                              flexWrap := "wrap",
                              span(
                                fontWeight := ("800"),
                                fontSize   := "15px",
                                color      := ink,
                                s"#${lineIdx + 1} ${ln.product.categoryName(lang)}"
                              ),
                              badge(s"${ln.runQuantity.value} pcs × ${ln.copies.value}", BadgeTone.Brand),
                              badge(
                                speedLabel(ln.speed, lang),
                                if ln.speed == ManufacturingSpeed.Express then BadgeTone.Rose else BadgeTone.Neutral
                              ),
                              lineArtworkBadge,
                              span(cls := "mp-small", s"⏱ ${formatInstant(ln.estimatedDeadline(ord.placedAt))}")
                            ),
                            div(
                              cls := "mp-row-sm",
                              span(
                                fontWeight := ("800"),
                                fontSize   := "15px",
                                color      := ink,
                                formatMoney(ln.lineGrossTotal, ln.price.currency, lang)
                              ),
                              button(
                                cls := "mp-btn mp-btn-ghost mp-btn-sm",
                                onClick.run(expandedBreakdownRef.updateAndGet { cur =>
                                  if cur.contains(ln.lineId) then cur - ln.lineId else cur + ln.lineId
                                }.void),
                                Icons(if showBreakdown then Icon.ChevronDown else Icon.ChevronRight, 15),
                                span(if isCs then "Rozpis ceny" else "Price Breakdown")
                              ),
                              if canEditLines then
                                button(
                                  cls := (if isEditingLine then "mp-btn mp-btn-primary mp-btn-sm"
                                          else "mp-btn mp-btn-secondary mp-btn-sm"),
                                  onClick.run(if isEditingLine then lineEditRef.set(None)
                                  else
                                    lineEditRef.set(
                                      Some(
                                        LineEditDraft(
                                          lineId = ln.lineId,
                                          runQty = ln.runQuantity.value.toString,
                                          copies = ln.copies.value.toString,
                                          speed = ln.speed,
                                          specNote = ln.specNote.getOrElse("")
                                        )
                                      )
                                    )),
                                  state.i18n.t("adm-od-line-edit")
                                )
                              else UI.empty
                            )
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
                                border          := s"1px solid ${Palette.borderDefault}",
                                div(
                                  cls := "mp-row-wrap",
                                  span(
                                    fontWeight := ("700"),
                                    fontSize   := "12px",
                                    color      := ink,
                                    s"${comp.key.value}: ${comp.materialName(lang)}"
                                  ),
                                  comp.printingMethodId
                                    .map(pm => badge(pm.value, BadgeTone.Neutral))
                                    .getOrElse(UI.empty),
                                  comp.inkNotation.map(inkN => badge(inkN, BadgeTone.Brand)).getOrElse(UI.empty)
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
                          div(
                            cls := "mp-od-line-spec",
                            cls := "mp-row-wrap",
                            gap := "6px",
                            LineSpecFormat.specRows(ln.product.specs, lang).map { case (label, value) =>
                              span(
                                fontSize        := "12px",
                                color           := ink,
                                padding         := "3px 8px",
                                borderRadius    := "6px",
                                backgroundColor := surface,
                                border          := s"1px solid ${Palette.borderDefault}",
                                s"$label: $value"
                              )
                            }
                          ), // Product summary & plain-text staff specification note
                          ln.product.summaryNotes.map(n => div(cls := "mp-small", n)).getOrElse(UI.empty),
                          (ln.productionNote match {
                            case Some(cn) =>
                              div(
                                cls := "mp-od-customer-note",
                                flexDirection.column,
                                gap             := "2px",
                                padding         := "8px 10px",
                                borderRadius    := "8px",
                                backgroundColor := amberSoft,
                                border          := s"1px solid ${amberBorder}",
                                span(
                                  fontSize   := "11px",
                                  fontWeight := ("800"),
                                  color      := amberInk,
                                  state.i18n.t("adm-od-line-customer-note")
                                ),
                                span(fontSize := "13px", color := ink, whiteSpace := "pre-wrap", cn)
                              )
                            case None => UI.empty
                          }),
                          (ln.specNote match {
                            case Some(sn) =>
                              div(
                                padding         := "8px 10px",
                                borderRadius    := "8px",
                                backgroundColor := brandSoft,
                                border          := s"1px solid ${brandBorder}",
                                fontSize        := "12px",
                                color           := brandDark,
                                s"📝 ${if isCs then "Doplňující specifikace" else "Spec Note"}: $sn"
                              )
                            case None => UI.empty
                          }), // Expandable Price Breakdown
                          if showBreakdown then
                            div(
                              flexDirection.column,
                              gap             := "6px",
                              padding         := "10px 12px",
                              borderRadius    := "10px",
                              backgroundColor := surface,
                              border          := s"1px solid ${Palette.borderDefault}",
                              span(cls := "mp-label", state.i18n.t("adm-od-line-breakdown")),
                              totalRow(
                                span(if isCs then "Jednotková cena za sadu (bez DPH)" else "Per-copy Net"),
                                formatMoney(ln.price.netAmount, ln.price.currency, lang)
                              ),
                              totalRow(
                                span(s"${if isCs then "DPH za sadu" else "Per-copy VAT"} (${ln.price.taxRate.value}%)"),
                                formatMoney(ln.price.taxAmount, ln.price.currency, lang)
                              ),
                              totalRow(span(if isCs then "Počet sad / kopií" else "Copies"), s"× ${ln.copies.value}"),
                              hr(cls := "mp-divider"),
                              totalRow(
                                span(if isCs then "Celkem položka bez DPH" else "Line Net Total"),
                                formatMoney(ln.lineNetTotal, ln.price.currency, lang)
                              ),
                              totalRow(
                                span(if isCs then "Celkem DPH" else "Line VAT Total"),
                                formatMoney(ln.lineTaxTotal, ln.price.currency, lang)
                              ),
                              totalRow(
                                span(if isCs then "Celkem položka s DPH" else "Line Gross Total"),
                                formatMoney(ln.lineGrossTotal, ln.price.currency, lang),
                                brand
                              ),
                              span(
                                cls := "mp-small",
                                s"Pricelist: ${ln.price.pricelistId.value} v${ln.price.pricelistVersion.value} · Quote: ${ln.price.quoteId.value}"
                              )
                            )
                          else UI.empty,
                          ( // Inline Edit Line form
                            if isEditingLine && canEditLines then
                              lineEditOpt match
                                case Some(draft) =>
                                  div(
                                    flexDirection.column,
                                    gap             := "10px",
                                    padding         := "12px",
                                    borderRadius    := "10px",
                                    backgroundColor := surface,
                                    border          := s"1px solid ${brandBorder}",
                                    span(cls := "mp-label", state.i18n.t("adm-od-line-edit")),
                                    div(
                                      cls := "mp-field-row",
                                      div(
                                        cls := "mp-field",
                                        label(
                                          cls := "mp-small",
                                          if isCs then "Množství (ks)" else "Run Quantity (pcs)"
                                        ),
                                        input(
                                          cls := "mp-input",
                                          inputFilter(InputFilter.Digits),
                                          bindValue(draft.runQty),
                                          onInput.mapToValue.runWith(v => lineEditRef.set(Some(draft.copy(runQty = v))))
                                        )
                                      ),
                                      div(
                                        cls := "mp-field",
                                        label(cls := "mp-small", if isCs then "Počet sad (kopií)" else "Copies"),
                                        input(
                                          cls := "mp-input",
                                          inputFilter(InputFilter.Digits),
                                          bindValue(draft.copies),
                                          onInput.mapToValue.runWith(v => lineEditRef.set(Some(draft.copy(copies = v))))
                                        )
                                      ),
                                      div(
                                        cls := "mp-field",
                                        label(
                                          cls := "mp-small",
                                          if isCs then "Rychlost výroby" else "Production Speed"
                                        ),
                                        select(
                                          cls := "mp-input",
                                          bindValue(draft.speed.toString),
                                          onChange.mapToValue.runWith(v =>
                                            ManufacturingSpeed.values
                                              .find(_.toString == v)
                                              .map(sp => lineEditRef.set(Some(draft.copy(speed = sp))))
                                              .getOrElse(IO.unit)
                                          ),
                                          ManufacturingSpeed.values.toList.map(s =>
                                            option(
                                              bindValue(s.toString),
                                              selected.bind(s == draft.speed),
                                              speedLabel(s, lang)
                                            )
                                          )
                                        )
                                      )
                                    ),
                                    div(
                                      cls := "mp-field",
                                      label(cls := "mp-small", state.i18n.t("adm-od-line-spec-note")),
                                      textArea(
                                        cls       := "mp-input",
                                        minHeight := "64px",
                                        placeholder.bind(
                                          if isCs then
                                            "Volný text pro výrobu (např. barva Pantone, speciální balení)..."
                                          else
                                            "Plain-text specification override (e.g. Pantone swatch, special packaging)..."
                                        ),
                                        bindValue(draft.specNote),
                                        onInput.mapToValue.runWith(v => lineEditRef.set(Some(draft.copy(specNote = v))))
                                      )
                                    ),
                                    div(
                                      cls := "mp-row-sm",
                                      button(
                                        cls := "mp-btn mp-btn-primary mp-btn-sm",
                                        onClick.run({
                                          val qtyOpt = draft.runQty.trim.toIntOption.filter(_ > 0).map(Quantity.unsafe)
                                          val copOpt = draft.copies.trim.toIntOption.filter(_ > 0).map(Quantity.unsafe)
                                          val noteOpt: Option[String] =
                                            Option.when(draft.specNote.trim.nonEmpty)(draft.specNote.trim)
                                          val cmd = EditOrderLineCmd(
                                            orderId = ord.id,
                                            lineId = ln.lineId,
                                            runQuantity = qtyOpt,
                                            copies = copOpt,
                                            speed = Some(draft.speed),
                                            specNote = Some(noteOpt)
                                          )
                                          state.editOrderLine(cmd).flatMap(_ => lineEditRef.set(None))
                                        }),
                                        state.i18n.t("adm-cat-save")
                                      ),
                                      button(
                                        cls := "mp-btn mp-btn-ghost mp-btn-sm",
                                        onClick.run(lineEditRef.set(None)),
                                        state.i18n.t("adm-cat-cancel")
                                      )
                                    )
                                  )
                                case None => UI.empty
                            else UI.empty
                          )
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

                val artworkSection: UI =
                  div(
                    cls := "mp-stack-sm",
                    div(
                      cls := "mp-row-between",
                      h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-od-artwork-card")),
                      div(
                        cls := "mp-row-xs",
                        badge(artworks.size.toString, BadgeTone.Neutral),
                        if missingArtworkSlots.nonEmpty then
                          badge(
                            if isCs then s"Chybí: ${missingArtworkSlots.size}"
                            else s"Missing: ${missingArtworkSlots.size}",
                            BadgeTone.Rose
                          )
                        else UI.empty
                      )
                    ),
                    if artworks.isEmpty then p(cls := "mp-muted", margin := "0px", state.i18n.t("adm-od-artwork-empty"))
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

                          div(
                            flexDirection.column,
                            gap             := "10px",
                            padding         := "14px",
                            borderRadius    := "12px",
                            backgroundColor := surfaceAlt,
                            border := s"1px solid ${Palette.borderDefault}", // Header with thumbnail, file details, status badge, and quick file actions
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
                                        reactiveBadge(state.i18n.t("adm-od-design-badge"), BadgeTone.Brand)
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
                                    badge(s"${rev.extractedSpecs.resolutionDpi} DPI", BadgeTone.Neutral),
                                    badge(formatDimension(rev.extractedSpecs.trimSize), BadgeTone.Neutral),
                                    badge(rev.extractedSpecs.colorSpace.toString, BadgeTone.Brand),
                                    badge(
                                      s"${rev.extractedSpecs.bleed.value} mm ${if isCs then "spad." else "bleed"}",
                                      BadgeTone.Neutral
                                    ),
                                    badge(s"${rev.extractedSpecs.pageCount}p", BadgeTone.Neutral)
                                  )
                                )
                              ),
                              div(
                                cls      := "mp-row-xs",
                                flexWrap := "wrap",
                                button(
                                  cls := "mp-btn mp-btn-secondary mp-btn-sm",
                                  onClick.run(state.artworkPreview.open(art, contextTitle = ctxTitle)),
                                  state.i18n.t("adm-od-artwork-preview")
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
                                        case CheckOutcome.Passed       => (BadgeTone.Emerald, "OK")
                                        case CheckOutcome.Warning(msg) => (BadgeTone.Amber, msg)
                                        case CheckOutcome.Failed(msg)  => (BadgeTone.Rose, msg)
                                      div(
                                        cls      := "mp-row-sm",
                                        flexWrap := "wrap",
                                        badge(ch.kind.toString, tone),
                                        span(fontSize := "12px", color := inkSecondary, detail)
                                      )
                                    }
                                  )
                                case None => UI.empty
                              }
                            ),
                            (art.status match {
                              case ArtworkStatus.ChangesRequested(notes) =>
                                alertBanner(
                                  BadgeTone.Amber,
                                  span(if isCs then "Požadavek na opravu" else "Re-upload Feedback"),
                                  List(notes.value)
                                )
                              case ArtworkStatus.Rejected(reason) =>
                                alertBanner(
                                  BadgeTone.Rose,
                                  span(if isCs then "Důvod zamítnutí" else "Rejection Reason"),
                                  List(reason.value)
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
                                    lang = lang
                                  )
                                case ArtworkSource.CustomerUpload => UI.empty
                              }
                            ), // Staff review & prepress utility actions
                            div(
                              cls := "mp-action-bar",
                              if !hasIssues then
                                button(
                                  cls := "mp-btn mp-btn-primary mp-btn-sm",
                                  onClick.run(
                                    dialog.open(
                                      ConfirmDialog.Config(
                                        title = if isCs then "Schválit tisková data" else "Approve Artwork",
                                        message =
                                          if isCs then s"Schválit soubor „${rev.file.fileName.value}“ pro výrobu?"
                                          else s"Approve “${rev.file.fileName.value}” for production?",
                                        confirmLabel = if isCs then "Schválit" else "Approve",
                                        cancelLabel = if isCs then "Zrušit" else "Cancel",
                                        tone = ConfirmDialog.DialogTone.Primary,
                                        onConfirm = _ => state.approveArtwork(ord.id, art.id, overrideFailures = false)
                                      )
                                    )
                                  ),
                                  state.i18n.t("adm-od-artwork-approve")
                                )
                              else UI.empty,
                              button(
                                cls := "mp-btn mp-btn-secondary mp-btn-sm",
                                if hasIssues then
                                  UI.fragment(
                                    backgroundColor := amberSoft,
                                    color           := amberInk,
                                    border          := s"1px solid $amberBorder"
                                  )
                                else UI.empty,
                                onClick.run(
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
                                      tone = ConfirmDialog.DialogTone.Amber,
                                      onConfirm = _ => state.approveArtwork(ord.id, art.id, overrideFailures = true)
                                    )
                                  )
                                ),
                                state.i18n.t("adm-od-artwork-override")
                              ),
                              button(
                                cls := "mp-btn mp-btn-secondary mp-btn-sm",
                                onClick.run(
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
                                      tone = ConfirmDialog.DialogTone.Amber,
                                      reasonLabel =
                                        Some(if isCs then "Instrukce pro zákazníka" else "Feedback for customer"),
                                      reasonPlaceholder =
                                        Some(if isCs then "Např. nahrajte prosím PDF 300 DPI CMYK se spadávkou 3 mm..."
                                        else "e.g. Please re-upload at 300 DPI CMYK with 3mm bleed..."),
                                      reasonRequired = true,
                                      reasonErrorText = if isCs then "Popište prosím požadované úpravy."
                                      else "Please describe the required fixes.",
                                      onConfirm =
                                        msgOpt => state.requestArtworkChanges(ord.id, art.id, msgOpt.getOrElse(""))
                                    )
                                  )
                                ),
                                state.i18n.t("adm-od-artwork-request-changes")
                              ),
                              button(
                                cls := "mp-btn mp-btn-danger mp-btn-sm",
                                onClick.run(
                                  dialog.open(
                                    ConfirmDialog.Config(
                                      title = if isCs then "Zamítnout tisková data" else "Reject Artwork",
                                      message = if isCs then
                                        s"Zamítnout soubor „${rev.file.fileName.value}“ jako nepoužitelný pro výrobu?"
                                      else s"Reject “${rev.file.fileName.value}” as unsuitable for production?",
                                      confirmLabel = if isCs then "Zamítnout" else "Reject",
                                      cancelLabel = if isCs then "Zrušit" else "Cancel",
                                      tone = ConfirmDialog.DialogTone.Danger,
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
                                ),
                                state.i18n.t("adm-od-artwork-reject")
                              ),
                              if canIntake then
                                button(
                                  cls := "mp-btn mp-btn-ghost mp-btn-sm",
                                  onClick.run(state.rerunArtworkPreflight(ord.id, art.id)),
                                  state.i18n.t("adm-od-artwork-rerun-preflight")
                                )
                              else UI.empty,
                              if canIntake then
                                button(
                                  cls := (if showUploadFix then "mp-btn mp-btn-primary mp-btn-sm"
                                          else "mp-btn mp-btn-ghost mp-btn-sm"),
                                  onClick.run(uploadFixTargetRef.set(if showUploadFix then None else Some(art.id))),
                                  state.i18n.t("adm-od-artwork-upload-fix")
                                )
                              else UI.empty,
                              button(
                                cls := "mp-btn mp-btn-ghost mp-btn-sm",
                                onClick.run(
                                  expandedRevisionsRef
                                    .updateAndGet(cur => if cur.contains(art.id) then cur - art.id else cur + art.id)
                                    .void
                                ),
                                Icons(if showRevs then Icon.ChevronDown else Icon.ChevronRight, 15),
                                span(
                                  state.i18n
                                    .t("adm-od-artwork-revisions", Map("count" -> art.allRevisions.size.toString))
                                )
                              )
                            ), // Staff Prepress Fix / New Revision Drag & Drop Zone
                            if showUploadFix && canIntake then
                              div(
                                padding         := "10px",
                                borderRadius    := "10px",
                                backgroundColor := surface,
                                border          := s"1px solid ${brandBorder}",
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
                                    if isCs then "Přetáhněte opravený tiskový soubor (nová revize)"
                                    else "Drop prepress-fixed artwork file (uploads as new revision)"
                                  ),
                                  compact = true,
                                  showDemoQuickAttach = true
                                )
                              )
                            else UI.empty, // Collapsible Full Revision History
                            if showRevs then
                              div(
                                flexDirection.column,
                                gap             := "6px",
                                padding         := "10px",
                                borderRadius    := "10px",
                                backgroundColor := surface,
                                border          := s"1px solid ${Palette.borderDefault}",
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
                                      badge(
                                        s"v${r.revisionNumber}",
                                        if r.revisionNumber == rev.revisionNumber then BadgeTone.Brand
                                        else BadgeTone.Neutral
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
                                      button(
                                        cls := "mp-btn mp-btn-ghost mp-btn-sm",
                                        onClick.run(
                                          state.artworkPreview
                                            .open(art, revisionNumber = Some(r.revisionNumber), contextTitle = ctxTitle)
                                        ),
                                        state.i18n.t("adm-od-artwork-preview")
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
                        borderTop := s"1px solid ${Palette.borderDefault}",
                        missingArtworkSlots.map { case (lineIdx, ln, comp) =>
                          div(
                            cls             := "mp-stack-xs",
                            padding         := "12px",
                            borderRadius    := "10px",
                            backgroundColor := surfaceAlt,
                            border          := s"1px solid ${Palette.borderDefault}",
                            div(
                              cls      := "mp-row-between",
                              flexWrap := "wrap",
                              span(
                                fontSize   := "13px",
                                fontWeight := ("700"),
                                color      := ink,
                                s"#${lineIdx + 1} ${ln.product.categoryName(lang)} · ${comp.key.value}"
                              ),
                              reactiveBadge(state.i18n.t("adm-od-artwork-missing-badge"), BadgeTone.Rose)
                            ),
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

                val paymentSection: UI =
                  div(
                    cls := "mp-stack-sm",
                    div(
                      cls      := "mp-row-between",
                      flexWrap := "wrap",
                      h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-od-payment-card")),
                      paymentStatusBadge(ord.payment.status, lang)
                    ),
                    span(cls := "mp-small", state.i18n.t("adm-od-payment-b2b-hint")),
                    infoRow(
                      if isCs then "Platební metoda" else "Payment Method",
                      paymentMethodLabel(ord.payment.method, lang)
                    ),
                    ord.payment.externalReference
                      .map(r => infoRow(if isCs then "Reference" else "Reference", r))
                      .getOrElse(UI.empty),
                    ord.payment.confirmedAt
                      .map(t => infoRow(if isCs then "Potvrzeno dne" else "Confirmed At", formatInstant(t)))
                      .getOrElse(UI.empty),
                    if canManage then
                      div(
                        cls := "mp-row-wrap",
                        if !ord.isPaid then
                          button(
                            cls := "mp-btn mp-btn-primary mp-btn-sm",
                            onClick.run(
                              dialog.open(
                                ConfirmDialog.Config(
                                  title = if isCs then "Označit objednávku jako zaplacenou" else "Mark Order as Paid",
                                  message = if isCs then s"Potvrdit úhradu objednávky ${ord.orderNumber.value}?"
                                  else s"Mark order ${ord.orderNumber.value} as Paid?",
                                  confirmLabel = if isCs then "Označit jako zaplaceno" else "Mark Paid",
                                  cancelLabel = if isCs then "Zrušit" else "Cancel",
                                  tone = ConfirmDialog.DialogTone.Primary,
                                  reasonLabel = Some(if isCs then "Volitelná poznámka (např. číslo výpisu)"
                                  else "Optional note (e.g. bank ref)"),
                                  reasonRequired = false,
                                  onConfirm = noteOpt =>
                                    state.markOrderPaymentStatus(ord.id, PaymentStatus.Confirmed, noteOpt.getOrElse(""))
                                )
                              )
                            ),
                            state.i18n.t("adm-od-confirm-payment")
                          )
                        else
                          button(
                            cls := "mp-btn mp-btn-secondary mp-btn-sm",
                            onClick.run(
                              dialog.open(
                                ConfirmDialog.Config(
                                  title = if isCs then "Označit jako nezaplaceno" else "Mark Order as Unpaid",
                                  message = if isCs then
                                    s"Vrátit stav platby objednávky ${ord.orderNumber.value} na Nezaplaceno?"
                                  else s"Revert payment status of ${ord.orderNumber.value} to Unpaid?",
                                  confirmLabel = if isCs then "Označit nezaplaceno" else "Mark Unpaid",
                                  cancelLabel = if isCs then "Zrušit" else "Cancel",
                                  tone = ConfirmDialog.DialogTone.Amber,
                                  reasonLabel = Some(if isCs then "Důvod změny" else "Reason"),
                                  reasonRequired = false,
                                  onConfirm = noteOpt =>
                                    state.markOrderPaymentStatus(ord.id, PaymentStatus.Pending, noteOpt.getOrElse(""))
                                )
                              )
                            ),
                            state.i18n.t("adm-od-mark-unpaid")
                          )
                      )
                    else UI.empty
                  )

                val customerSection: UI =
                  div(
                    cls := "mp-stack-sm",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-od-customer-card")),
                    infoRow(
                      if isCs then "Zákazník" else "Customer",
                      s"${ord.customer.fullName.value} (${ord.customer.segment})"
                    ),
                    ord.customer.companyName
                      .map(cn =>
                        infoRow(
                          if isCs then "Firma" else "Company",
                          s"${cn.value}${ord.customer.companyRegNo.map(r => s" · IČO ${r.value}").getOrElse("")}${ord.customer.vatId.map(v => s" · DIČ ${v.value}").getOrElse("")}"
                        )
                      )
                      .getOrElse(UI.empty),
                    infoRow("Email", ord.customer.email.value),
                    infoRow(
                      if isCs then "Fakturační adresa" else "Billing Address",
                      s"${ord.billingAddress.street.value}, ${ord.billingAddress.postalCode.value} ${ord.billingAddress.city.value}, ${ord.billingAddress.countryCode.value}"
                    ),
                    infoRow(
                      if isCs then "Doručení" else "Delivery",
                      ord.delivery match
                        case DeliverySelection.ShopPickup(locId)          => s"Shop Pickup (${locId.value})"
                        case DeliverySelection.Courier(svcId, addr, _, _) =>
                          s"Courier (${svcId.value}) → ${addr.street.value}, ${addr.city.value}"
                    ),
                    ord.customerNote
                      .map(cn => alertBanner(BadgeTone.Brand, state.i18n.t("adm-od-customer-note"), List(cn)))
                      .getOrElse(UI.empty)
                  )

                val totalsSection: UI =
                  div(
                    cls := "mp-stack-sm",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-od-totals-card")),
                    totalRow(
                      state.i18n.t("adm-od-subtotal"),
                      formatMoney(ord.totals.linesNetTotal, ord.totals.currency, lang)
                    ),
                    if ord.totals.promoDiscountNet.isPositive then
                      totalRow(
                        span(s"${ord.appliedPromo.map(_.code.value).getOrElse("Promo")}"),
                        s"−${formatMoney(ord.totals.promoDiscountNet, ord.totals.currency, lang)}",
                        emeraldInk
                      )
                    else UI.empty,
                    totalRow(
                      state.i18n.t("adm-od-shipping"),
                      formatMoney(ord.totals.shippingNet, ord.totals.currency, lang)
                    ),
                    totalRow(state.i18n.t("adm-od-vat"), formatMoney(ord.totals.taxTotal, ord.totals.currency, lang)),
                    hr(cls := "mp-divider"),
                    div(
                      cls := "mp-row-between",
                      span(fontWeight := ("800"), fontSize := "15px", color := ink, state.i18n.t("adm-od-grand-total")),
                      span(
                        fontWeight := ("800"),
                        fontSize   := "18px",
                        color      := brand,
                        formatMoney(ord.totals.grandTotalGross, ord.totals.currency, lang)
                      )
                    )
                  )

                val notesSection: UI =
                  div(
                    cls := "mp-stack-sm",
                    div(
                      cls := "mp-row-between",
                      h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-od-notes-card")),
                      badge(ord.internalNotes.size.toString, BadgeTone.Neutral)
                    ),
                    if ord.internalNotes.isEmpty then
                      p(cls := "mp-small", margin := "0px", state.i18n.t("adm-od-notes-empty"))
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
                            border          := s"1px solid ${Palette.borderDefault}",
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
                    div(
                      cls := "mp-row-sm",
                      input(
                        cls := "mp-input",
                        placeholder.bind(if isCs then "Interní poznámka pro tým..."
                        else "Write an internal staff note..."),
                        bindValue(internalNoteRef),
                        onInput.mapToValue.runWith(v => internalNoteRef.set(v))
                      ),
                      button(
                        cls        := "mp-btn mp-btn-secondary mp-btn-sm",
                        flexShrink := "0",
                        onClick.run(
                          internalNoteRef.get
                            .flatMap(t => state.addOrderNote(ord.id, t).flatMap(_ => internalNoteRef.set("")))
                        ),
                        state.i18n.t("adm-od-notes-add")
                      )
                    )
                  )

                val timelineSection: UI =
                  div(
                    cls := "mp-stack-sm",
                    h2(cls := "mp-section-title", margin := "0px", state.i18n.t("adm-od-timeline-card")),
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
                            badge(orderStatusLabel(ev.to, lang), orderStatusTone(ev.to))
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
                      cls := "mp-detail-head-row",
                      div(
                        cls      := "mp-row-sm",
                        minWidth := "0px",
                        flexGrow := "1",
                        if !embedded then
                          button(
                            cls        := "mp-btn mp-btn-secondary mp-btn-sm",
                            flexShrink := "0",
                            onClick.run(state.navigate(AdminRoute.Orders)),
                            Icons(Icon.ArrowLeft, 15),
                            span(state.i18n.t("adm-od-back"))
                          )
                        else UI.empty,
                        h1(
                          margin     := "0px",
                          fontSize   := s"${if embedded then "19px" else "24px"}",
                          fontWeight := ("800"),
                          color      := ink,
                          ord.orderNumber.value
                        )
                      ),
                      if canIntake || canManage then
                        div(
                          cls := "mp-action-bar",
                          primaryProceedBtn,
                          actionMenu.render(
                            key = s"ord-${ord.id.value}",
                            buttonLabel = span(if isCs then "Akce" else "Actions"),
                            items = secondaryMenuItems
                          )
                        )
                      else
                        badge(
                          if isCs then "Pouze čtení (Prepress)" else "Read-only Intake (Prepress)",
                          BadgeTone.Neutral
                        )
                    ),
                    div(
                      cls := "mp-detail-tags-row",
                      badge(orderStatusLabel(ord.status, lang), orderStatusTone(ord.status)),
                      paymentStatusBadge(ord.payment.status, lang),
                      priorityBadge(ord.priority, lang),
                      span(
                        cls := "mp-small",
                        s"· ${ord.customer.companyName.map(_.value).getOrElse(ord.customer.fullName.value)}"
                      )
                    )
                  )

                val embeddedTabs = List(
                  TabBar.TabItem(DetailTab.Items, if isCs then "Položky" else "Items", Some(ord.lines.size)),
                  TabBar.TabItem(DetailTab.Artwork, if isCs then "Tisková data" else "Artwork", Some(artworks.size)),
                  TabBar
                    .TabItem(DetailTab.CustomerPayment, if isCs then "Zákazník a platba" else "Customer & Pay", None),
                  TabBar.TabItem(
                    DetailTab.NotesHistory,
                    if isCs then "Poznámky a historie" else "Notes & History",
                    Some(ord.internalNotes.size + ord.statusHistory.size)
                  )
                )

                div(
                  cls   := "mp-stack-md",
                  width := "100%",
                  detailHeader,
                  statusBanners,
                  summaryStrip,
                  if embedded then
                    // Master-Detail side pane: clean single-column scrollable layout with compact sub-tabs
                    div(
                      cls := "mp-stack-md",
                      TabBar.render[DetailTab](
                        items = embeddedTabs,
                        active = activeDetailTab,
                        onSelect = t => detailTabRef.set(t),
                        compact = true
                      ),
                      (activeDetailTab match
                        case DetailTab.Items =>
                          div(
                            cls := "mp-stack-md",
                            linesSection,
                            div(
                              padding   := "12px 0px 0px 0px",
                              borderTop := s"1px solid ${Palette.borderDefault}",
                              totalsSection
                            )
                          )
                        case DetailTab.Artwork =>
                          artworkSection
                        case DetailTab.CustomerPayment =>
                          div(
                            cls := "mp-stack-md",
                            paymentSection,
                            div(
                              padding   := "12px 0px 0px 0px",
                              borderTop := s"1px solid ${Palette.borderDefault}",
                              customerSection
                            )
                          )
                        case DetailTab.NotesHistory =>
                          div(
                            cls := "mp-stack-md",
                            notesSection,
                            div(
                              padding   := "12px 0px 0px 0px",
                              borderTop := s"1px solid ${Palette.borderDefault}",
                              timelineSection
                            )
                          )
                      )
                    )
                  else
                    // Full-screen dedicated OrderDetail route: spacious 2-column layout with all cards visible
                    div(
                      cls := "mp-admin-split",
                      div(
                        cls := "mp-admin-split-right",
                        div(cls := "mp-card", linesSection),
                        div(cls := "mp-card", artworkSection)
                      ),
                      div(
                        cls := "mp-admin-split-left",
                        div(cls := "mp-card", paymentSection),
                        div(cls := "mp-card", customerSection),
                        div(cls := "mp-card", totalsSection),
                        div(cls := "mp-card", notesSection),
                        div(cls := "mp-card", timelineSection)
                      )
                    )
                )
        },
        dialog.render
      )

  private def infoRow(labelText: String, valueText: String): UI =
    div(
      flexDirection.column,
      gap := "2px",
      span(cls      := "mp-small", fontWeight := ("700"), labelText),
      span(fontSize := "13px", color          := ink, valueText)
    )

  private def totalRow(labelNode: UI, amountText: String, valueColor: String = ink): UI =
    div(
      cls      := "mp-row-between",
      fontSize := "13px",
      span(color      := inkSecondary, labelNode),
      span(fontWeight := ("700"), color := valueColor, amountText)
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
      profileChoiceRef: Ref[Map[DesignSnapshotId, ProductionProfileId]],
      lang: Language
  ): UI =
    state.productionProfiles
      .combineLatest(state.selectedOrderSnapshots)
      .combineLatest(state.selectedOrderProductionOutputs)
      .combineLatest(state.generatingProductionFor)
      .combineLatest(profileChoiceRef)
      .render { case ((((profiles, snapshots), outputs), generatingOpt), choices) =>
        val snapOpt = snapshotIdOpt
          .flatMap(sid => snapshots.find(_.id == sid))
          .orElse(snapshots.find(_.artworkId == artworkId))
        val availableProfiles = if profiles.nonEmpty then profiles else ProductionProfiles.all

        snapOpt match
          case None       => UI.empty
          case Some(snap) =>
            val recommended  = ProductionProfiles.recommendFor(snap.document)
            val chosenId     = choices.getOrElse(snap.id, recommended.id)
            val snapOutputs  = outputs.filter(_.snapshotId == snap.id)
            val isGenerating = generatingOpt.contains(snap.id)
            val hasPending   = snapOutputs
              .exists(o => o.status == ProductionOutputStatus.Queued || o.status == ProductionOutputStatus.Generating)

            div(
              flexDirection.column,
              gap             := "8px",
              padding         := "10px",
              borderRadius    := "10px",
              backgroundColor := surface,
              border          := s"1px solid ${Palette.borderDefault}",
              div(
                cls      := "mp-row-between",
                flexWrap := "wrap",
                div(
                  cls := "mp-row-xs",
                  Icons(Icon.FileText, 14),
                  span(fontWeight := ("700"), fontSize := "13px", color := ink, state.i18n.t("adm-od-pdf-title")),
                  badge(s"${snap.name} · r${snap.sourceRevision}", BadgeTone.Neutral)
                ),
                if hasPending then
                  button(
                    cls := "mp-btn mp-btn-secondary mp-btn-sm",
                    onClick.run(state.refreshOrderDetail(orderId)),
                    state.i18n.t("adm-od-pdf-refresh")
                  )
                else UI.empty
              ),
              div(
                flexDirection.row,
                alignItems := "center",
                gap        := "8px",
                flexWrap   := "wrap",
                select(
                  cls        := "mp-select",
                  aria.label := (if lang == Language.Cs then "Cílový RIP / formát tisku"
                                 else "Target RIP / Press Format"),
                  bindValue(chosenId.value),
                  onChange.mapToValue.runWith(raw =>
                    ProductionProfileId(raw).toOption match
                      case Some(pid) => profileChoiceRef.getAndUpdate(_.updated(snap.id, pid)).void
                      case None      => IO.unit
                  ),
                  availableProfiles.map { p =>
                    option(bindValue(p.id.value), selected.bind(p.id == chosenId), p.name)
                  }
                ),
                button(
                  cls := "mp-btn mp-btn-primary mp-btn-sm",
                  disabled.bind(isGenerating),
                  onClick.run(state.generateProductionPdf(orderId, snap.id, chosenId)),
                  state.i18n.t(if isGenerating then "adm-od-pdf-generating" else "adm-od-pdf-generate")
                )
              ),
              if snapOutputs.isEmpty then p(cls := "mp-small", margin := "0px", state.i18n.t("adm-od-pdf-empty"))
              else
                div(
                  cls := "mp-stack-xs",
                  snapOutputs.map { out =>
                    val (stKey, stTone) = out.status match
                      case ProductionOutputStatus.Ready      => ("adm-od-pdf-status-ready", BadgeTone.Emerald)
                      case ProductionOutputStatus.Generating => ("adm-od-pdf-status-generating", BadgeTone.Amber)
                      case ProductionOutputStatus.Queued     => ("adm-od-pdf-status-queued", BadgeTone.Neutral)
                      case ProductionOutputStatus.Failed(_)  => ("adm-od-pdf-status-failed", BadgeTone.Rose)

                    div(
                      flexDirection.column,
                      gap             := "6px",
                      padding         := "8px",
                      borderRadius    := "8px",
                      backgroundColor := surfaceAlt,
                      border          := s"1px solid ${Palette.borderDefault}",
                      div(
                        cls      := "mp-row-between",
                        flexWrap := "wrap",
                        div(
                          cls      := "mp-row-xs",
                          flexWrap := "wrap",
                          span(fontWeight := ("600"), fontSize := "12px", color := ink, out.profileName),
                          badge(out.ripProvider.toString, BadgeTone.Brand),
                          reactiveBadge(state.i18n.t(stKey), stTone),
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
                              button(
                                cls := "mp-btn mp-btn-secondary mp-btn-sm",
                                onClick.run(state.downloadProductionPdf(out.id, f.role)),
                                Icons(Icon.Download, 13),
                                span(state.i18n.t(dlKey))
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
