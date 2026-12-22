import type { ArtworkSubmissionView } from '@mpb/artwork-core'
import type { OrderAccessKey, OrderView } from '@mpb/ordering-core'
import type { ArtworkId, ComponentKey, Dimension2D } from '@mpb/shared'
import type { OrderAccess } from '@mpb/storefront-api'

/** An order drop zone (order history or a guest order link): a new revision of an existing order artwork, or the first
 * artwork of an order line's component. Carries what claiming the upload needs.
 */
export type OrderArtworkSlot =
  | {
      _tag: 'Revision'
      order: OrderAccess
      artworkId: ArtworkId
      expectedTrim: Dimension2D
      expectedPages: number | undefined
    }
  | {
      _tag: 'Line'
      order: OrderAccess
      lineIndex: number
      componentKey: ComponentKey
      expectedTrim: Dimension2D
      expectedPages: number | undefined
    }

export const OrderArtworkSlot = {
  Revision: (
    order: OrderAccess,
    artworkId: ArtworkId,
    expectedTrim: Dimension2D,
    expectedPages: number | undefined,
  ): OrderArtworkSlot => ({ _tag: 'Revision', order, artworkId, expectedTrim, expectedPages }),
  Line: (
    order: OrderAccess,
    lineIndex: number,
    componentKey: ComponentKey,
    expectedTrim: Dimension2D,
    expectedPages: number | undefined,
  ): OrderArtworkSlot => ({ _tag: 'Line', order, lineIndex, componentKey, expectedTrim, expectedPages }),
}

/** The guest order shown on an `OrderLink` page. */
export type LinkedOrder =
  | { _tag: 'Loading' }
  | { _tag: 'Loaded'; key: OrderAccessKey; order: OrderView; artworks: readonly ArtworkSubmissionView[] }
  /** The link's key opens no order. */
  | { _tag: 'NotFound' }
  | { _tag: 'Failed'; message: string }
