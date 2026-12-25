package mpbuilder.admin.views.orders

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{ActionMenu, Button, ConfirmDialog}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import zio.*

/** What staff can do with an order as a whole: the button moving it to its next stage, and the menu with the payment,
  * hold and cancel actions. Each asks for confirmation first.
  */
private[views] final class OrderActions(
    state: BackofficeState,
    dialog: ConfirmDialog.Handle,
    actionMenu: ActionMenu.Handle
):
  private given i18n: AppI18n[Language] = state.i18n

  def confirmPaid(ord: OrderView, lang: Language): UIO[Unit] =
    val isCs = lang == Language.Cs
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
        onConfirm = noteOpt => state.markOrderPaymentStatus(ord.id, PaymentStatus.Confirmed, noteOpt.getOrElse(""))
      )
    )

  def confirmUnpaid(ord: OrderView, lang: Language): UIO[Unit] =
    val isCs = lang == Language.Cs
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
        onConfirm = noteOpt => state.markOrderPaymentStatus(ord.id, PaymentStatus.Pending, noteOpt.getOrElse(""))
      )
    )

  def bar(ord: OrderView, canIntake: Boolean, canManage: Boolean, lang: Language): HtmlElement =
    val isCs      = lang == Language.Cs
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

    val proceed: Node =
      if !canIntake then emptyNode
      else if canAccept then
        Button(
          if isCs then "Další krok: Přijmout →" else "Next stage: Accept →",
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
        ).primary.small.mods(whiteSpace := "nowrap").ui
      else if isOnHold then
        Button(
          if isCs then "Obnovit objednávku →" else "Resume Order →",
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
        ).primary.small.mods(whiteSpace := "nowrap").ui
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
            Button(
              btnLabel,
              dialog.open(
                ConfirmDialog.Config(
                  title = dialogTitle,
                  message =
                    if isCs then
                      s"Posunout objednávku ${ord.orderNumber.value} do stavu „${orderStatusLabel(target, lang)}“?"
                    else s"Move order ${ord.orderNumber.value} to stage “${orderStatusLabel(target, lang)}”?",
                  confirmLabel = dialogTitle,
                  cancelLabel = if isCs then "Zrušit" else "Cancel",
                  tone = ConfirmDialog.DialogTone.Primary,
                  reasonLabel = Some(if isCs then "Volitelná poznámka" else "Optional note"),
                  reasonRequired = false,
                  onConfirm = noteOpt => state.advanceOrderStage(ord.id, target, noteOpt.getOrElse(""))
                )
              )
            ).primary.small.mods(whiteSpace := "nowrap").ui
          case None => emptyNode

    val paymentMenuItem: List[ActionMenu.Item] =
      if !canManage then Nil
      else if !ord.isPaid then
        List(
          ActionMenu.Item(
            label = span(child.text <-- i18n.t("adm-od-confirm-payment")),
            tone = ActionMenu.ItemTone.Primary,
            onClick = () => confirmPaid(ord, lang)
          )
        )
      else
        List(
          ActionMenu.Item(
            label = span(child.text <-- i18n.t("adm-od-mark-unpaid")),
            tone = ActionMenu.ItemTone.Amber,
            onClick = () => confirmUnpaid(ord, lang)
          )
        )

    val holdMenuItem: List[ActionMenu.Item] =
      if canIntake && canPutOnHold then
        List(
          ActionMenu.Item(
            label = span(child.text <-- i18n.t("adm-od-put-hold")),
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
            label = span(child.text <-- i18n.t("adm-od-cancel")),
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

    val items = paymentMenuItem ++ holdMenuItem ++ cancelMenuItem

    div(
      cls := "mp-action-bar",
      proceed,
      actionMenu.render(
        key = s"ord-${ord.id.value}",
        buttonLabel = span(if isCs then "Akce" else "Actions"),
        items = items
      )
    )
