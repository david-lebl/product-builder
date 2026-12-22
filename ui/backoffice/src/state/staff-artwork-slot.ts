import type { ArtworkId, ComponentKey, Dimension2D, OrderId } from '@mpb/shared'

/** An order-detail drop zone: a prepress fix (new revision) of an order artwork, or the missing artwork of an order
 * line's component. Carries what claiming the upload needs.
 */
export type StaffArtworkSlot =
  | { _tag: 'Revision'; orderId: OrderId; artworkId: ArtworkId; expectedTrim: Dimension2D }
  | { _tag: 'Line'; orderId: OrderId; lineIndex: number; componentKey: ComponentKey; expectedTrim: Dimension2D }

export const StaffArtworkSlot = {
  Revision: (orderId: OrderId, artworkId: ArtworkId, expectedTrim: Dimension2D): StaffArtworkSlot => ({
    _tag: 'Revision',
    orderId,
    artworkId,
    expectedTrim,
  }),
  Line: (
    orderId: OrderId,
    lineIndex: number,
    componentKey: ComponentKey,
    expectedTrim: Dimension2D,
  ): StaffArtworkSlot => ({ _tag: 'Line', orderId, lineIndex, componentKey, expectedTrim }),
  /** The drop zone's key: one upload runs per zone. */
  key: (slot: StaffArtworkSlot): string =>
    slot._tag === 'Revision'
      ? `${slot.orderId}/revision/${slot.artworkId}`
      : `${slot.orderId}/line/${slot.lineIndex}/${slot.componentKey}`,
}
