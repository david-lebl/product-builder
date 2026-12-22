import type { ArtworkSubmissionView } from '@mpb/artwork-core'
import { type OrderStatus, OrderView } from '@mpb/ordering-core'
import type { ConfirmDialogConfig, ConfirmDialogHandle } from '@mpb/ui-kit'
import { orderStatusLabel } from '@mpb/ui-shared'
import type { BackofficeState } from '../../state/index.ts'
import type { Tr } from '../view-helpers.tsx'

export type OrderDialogs = ReturnType<typeof orderDialogs>

/** The next step of the manual lifecycle after acceptance. */
export function nextStage(
  status: OrderStatus,
  tr: Tr,
): { target: OrderStatus; buttonLabel: string; title: string } | undefined {
  switch (status._tag) {
    case 'Accepted':
      return {
        target: { _tag: 'InProduction' },
        buttonLabel: tr('Next stage: In Production →', 'Další krok: Ve výrobě →'),
        title: tr('Mark In Production', 'Označit: Ve výrobě'),
      }
    case 'InProduction':
      return {
        target: { _tag: 'ReadyForDispatch' },
        buttonLabel: tr('Next stage: Ready to Dispatch →', 'Další krok: K expedici →'),
        title: tr('Mark Ready for Dispatch', 'Označit: K expedici'),
      }
    case 'ReadyForDispatch':
      return {
        target: { _tag: 'Dispatched' },
        buttonLabel: tr('Next stage: Dispatched →', 'Další krok: Expedováno →'),
        title: tr('Mark Dispatched', 'Označit: Expedováno'),
      }
    case 'Dispatched':
      return {
        target: { _tag: 'Completed' },
        buttonLabel: tr('Next stage: Completed →', 'Další krok: Dokončeno →'),
        title: tr('Mark Completed', 'Označit: Dokončeno'),
      }
    default:
      return undefined
  }
}

/** The confirmations behind the order detail's actions, one opener per action. */
export function orderDialogs(state: BackofficeState, dialog: ConfirmDialogHandle, tr: Tr) {
  const open = (config: Omit<ConfirmDialogConfig, 'cancelLabel'> & { cancelLabel?: string }) =>
    dialog.open({ cancelLabel: tr('Cancel', 'Zrušit'), ...config })
  const staffNote = () => tr('Optional staff note', 'Volitelná poznámka')

  return {
    accept: (order: OrderView) => {
      const paid = OrderView.isPaid(order)
      open({
        title: tr('Accept Order', 'Přijmout objednávku do výroby'),
        message: tr(
          `Accept order ${order.orderNumber} into production?${paid ? '' : ' (Note: payment is still unpaid — production can proceed independently.)'}`,
          `Přijmout objednávku ${order.orderNumber}?${paid ? '' : ' (Pozor: platba zatím není uhrazena — výroba může pokračovat nezávisle.)'}`,
        ),
        confirmLabel: tr('Accept Order', 'Přijmout'),
        reasonLabel: staffNote(),
        reasonPlaceholder: tr('e.g. Verified and queued for press...', 'Např. data zkontrolována, předáno tisku...'),
        onConfirm: note => state.acceptOrder(order.id, note),
      })
    },

    resume: (order: OrderView) =>
      open({
        title: tr('Resume from Hold', 'Obnovit z pozastavení'),
        message: tr(
          `Resume order ${order.orderNumber} from hold?`,
          `Obnovit objednávku ${order.orderNumber} zpět do zpracování?`,
        ),
        confirmLabel: tr('Resume', 'Obnovit'),
        reasonLabel: staffNote(),
        onConfirm: note => state.resumeOrderFromHold(order.id, note),
      }),

    advance: (order: OrderView, target: OrderStatus, title: string) =>
      open({
        title,
        message: tr(
          `Move order ${order.orderNumber} to stage “${orderStatusLabel(target, 'En')}”?`,
          `Posunout objednávku ${order.orderNumber} do stavu „${orderStatusLabel(target, 'Cs')}“?`,
        ),
        confirmLabel: title,
        reasonLabel: tr('Optional note', 'Volitelná poznámka'),
        onConfirm: note => state.advanceOrderStage(order.id, target, note),
      }),

    markPaid: (order: OrderView) =>
      open({
        title: tr('Mark Order as Paid', 'Označit objednávku jako zaplacenou'),
        message: tr(`Mark order ${order.orderNumber} as Paid?`, `Potvrdit úhradu objednávky ${order.orderNumber}?`),
        confirmLabel: tr('Mark Paid', 'Označit jako zaplaceno'),
        reasonLabel: tr('Optional note (e.g. bank ref)', 'Volitelná poznámka (např. číslo výpisu)'),
        onConfirm: note => state.markOrderPaymentStatus(order.id, 'Confirmed', note),
      }),

    markUnpaid: (order: OrderView) =>
      open({
        title: tr('Mark Order as Unpaid', 'Označit jako nezaplaceno'),
        message: tr(
          `Revert payment status of ${order.orderNumber} to Unpaid?`,
          `Vrátit stav platby objednávky ${order.orderNumber} na Nezaplaceno?`,
        ),
        confirmLabel: tr('Mark Unpaid', 'Označit nezaplaceno'),
        tone: 'Amber',
        reasonLabel: tr('Reason', 'Důvod změny'),
        onConfirm: note => state.markOrderPaymentStatus(order.id, 'Pending', note),
      }),

    hold: (order: OrderView) =>
      open({
        title: tr('Put Order On Hold', 'Pozastavit objednávku'),
        message: tr(
          `Put order ${order.orderNumber} on hold?`,
          `Pozastavit zpracování objednávky ${order.orderNumber}?`,
        ),
        confirmLabel: tr('Put On Hold', 'Pozastavit'),
        tone: 'Amber',
        reasonLabel: tr('Hold reason', 'Důvod pozastavení'),
        reasonPlaceholder: tr('e.g. Waiting for corrected artwork PDF...', 'Např. čekání na opravená tisková data...'),
        reasonRequired: true,
        reasonErrorText: tr('Please enter a hold reason.', 'Zadejte důvod pozastavení.'),
        onConfirm: reason => state.putOrderOnHold(order.id, reason ?? ''),
      }),

    cancel: (order: OrderView) =>
      open({
        title: tr('Cancel Order', 'Zrušit objednávku'),
        message: tr(
          `Permanently cancel order ${order.orderNumber}?`,
          `Opravdu chcete trvale zrušit objednávku ${order.orderNumber}?`,
        ),
        confirmLabel: tr('Cancel Order', 'Zrušit objednávku'),
        cancelLabel: tr('Back', 'Zpět'),
        tone: 'Danger',
        reasonLabel: tr('Cancellation reason', 'Důvod zrušení'),
        reasonPlaceholder: tr('e.g. Cancelled at customer request...', 'Např. storno na žádost zákazníka...'),
        reasonRequired: true,
        reasonErrorText: tr('Please enter a cancellation reason.', 'Zadejte důvod zrušení.'),
        onConfirm: reason => state.cancelOrder(order.id, reason ?? ''),
      }),

    approveArtwork: (order: OrderView, artwork: ArtworkSubmissionView) => {
      const { fileName } = artwork.latestRevision.file
      open({
        title: tr('Approve Artwork', 'Schválit tisková data'),
        message: tr(`Approve “${fileName}” for production?`, `Schválit soubor „${fileName}“ pro výrobu?`),
        confirmLabel: tr('Approve', 'Schválit'),
        onConfirm: () => state.approveArtwork(order.id, artwork.id, false),
      })
    },

    overrideArtwork: (order: OrderView, artwork: ArtworkSubmissionView) => {
      const { fileName } = artwork.latestRevision.file
      open({
        title: tr('Approve with Warning Confirmation', 'Schválit s upozorněním (výjimka)'),
        message: tr(
          `“${fileName}” has preflight warnings or failures. Confirm that you want to override and approve it for press anyway.`,
          `Soubor „${fileName}“ má preflight upozornění/chyby. Potvrďte, že přesto schvalujete data pro tisk.`,
        ),
        confirmLabel: tr('Confirm & Approve', 'Potvrdit a schválit'),
        tone: 'Amber',
        onConfirm: () => state.approveArtwork(order.id, artwork.id, true),
      })
    },

    requestArtworkChanges: (order: OrderView, artwork: ArtworkSubmissionView) =>
      open({
        title: tr('Request Artwork Re-upload', 'Vyžádat nové nahrání dat'),
        message: tr(
          'The customer will see this feedback on their order and be prompted to re-upload a corrected file.',
          'Zákazník uvidí tuto zprávu u objednávky a bude moci nahrát opravený soubor.',
        ),
        confirmLabel: tr('Request Re-upload', 'Odeslat požadavek'),
        tone: 'Amber',
        reasonLabel: tr('Feedback for customer', 'Instrukce pro zákazníka'),
        reasonPlaceholder: tr(
          'e.g. Please re-upload at 300 DPI CMYK with 3mm bleed...',
          'Např. nahrajte prosím PDF 300 DPI CMYK se spadávkou 3 mm...',
        ),
        reasonRequired: true,
        reasonErrorText: tr('Please describe the required fixes.', 'Popište prosím požadované úpravy.'),
        onConfirm: notes => state.requestArtworkChanges(order.id, artwork.id, notes ?? ''),
      }),

    rejectArtwork: (order: OrderView, artwork: ArtworkSubmissionView) => {
      const { fileName } = artwork.latestRevision.file
      open({
        title: tr('Reject Artwork', 'Zamítnout tisková data'),
        message: tr(
          `Reject “${fileName}” as unsuitable for production?`,
          `Zamítnout soubor „${fileName}“ jako nepoužitelný pro výrobu?`,
        ),
        confirmLabel: tr('Reject', 'Zamítnout'),
        tone: 'Danger',
        reasonLabel: tr('Rejection reason', 'Důvod zamítnutí'),
        reasonPlaceholder: tr(
          'e.g. Corrupted file / incompatible format...',
          'Např. poškozený soubor / nekompatibilní formát...',
        ),
        reasonRequired: true,
        reasonErrorText: tr('Please enter a rejection reason.', 'Zadejte důvod zamítnutí.'),
        onConfirm: reason => state.rejectArtwork(order.id, artwork.id, reason ?? ''),
      })
    },
  }
}
