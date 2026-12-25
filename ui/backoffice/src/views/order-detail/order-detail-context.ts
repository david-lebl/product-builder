import type { ArtworkSubmissionView } from '@mpb/artwork-core'
import type { ComponentSnapshot, OrderLine, OrderStatus, OrderView } from '@mpb/ordering-core'
import { type ArtworkId, type Language, LocalizedString } from '@mpb/shared'
import type { ConfirmDialogHandle, Ref } from '@mpb/ui-kit'
import type { BackofficeState } from '../../state/index.ts'
import type { Tr } from '../view-helpers.tsx'
import type { OrderDialogs } from './order-dialogs.ts'

/** What every section of the order detail works with; the accessors are tracked. */
export type OrderDetailContext = {
  state: BackofficeState
  order: () => OrderView
  artworks: () => readonly ArtworkSubmissionView[]
  lang: () => Language
  tr: Tr
  dialog: ConfirmDialogHandle
  dialogs: OrderDialogs
  /** The artwork whose "upload fix" drop zone is open, and those showing their revision history. */
  fixTarget: Ref<ArtworkId | undefined>
  expandedRevisions: Ref<readonly ArtworkId[]>
}

const editable: readonly OrderStatus['_tag'][] = ['Placed', 'AwaitingPayment', 'Confirmed', 'Accepted', 'OnHold']
const holdable: readonly OrderStatus['_tag'][] = [
  'Placed',
  'AwaitingPayment',
  'Confirmed',
  'Accepted',
  'InProduction',
  'ReadyForDispatch',
]

/** Which intake actions the order's status allows. */
export const canAccept = (o: OrderView): boolean => ['Placed', 'AwaitingPayment', 'Confirmed'].includes(o.status._tag)
export const canPutOnHold = (o: OrderView): boolean => holdable.includes(o.status._tag)
export const canCancel = (o: OrderView): boolean => editable.includes(o.status._tag)
export const canEditLines = (o: OrderView): boolean => editable.includes(o.status._tag)

export const productName = (line: OrderLine, lang: Language): string =>
  LocalizedString.text(line.product.categoryName, lang)

export const isArtworkOfLine = (artwork: ArtworkSubmissionView, order: OrderView, lineIndex: number): boolean =>
  artwork.owner._tag === 'OrderLineRef' && artwork.owner.orderId === order.id && artwork.owner.lineIndex === lineIndex

export type MissingArtwork = { lineIndex: number; line: OrderLine; component: ComponentSnapshot }

/** The printed components (else the first one) of every line that still have no artwork. */
export function missingArtwork(order: OrderView, artworks: readonly ArtworkSubmissionView[]): MissingArtwork[] {
  return order.lines.flatMap((line, lineIndex) => {
    const printed = line.product.components.filter(c => c.printingMethodId !== undefined)
    return (printed.length > 0 ? printed : line.product.components.slice(0, 1))
      .filter(c => !artworks.some(a => a.componentKey === c.key && isArtworkOfLine(a, order, lineIndex)))
      .map(component => ({ lineIndex, line, component }))
  })
}
