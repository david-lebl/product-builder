import { ArtworkOwner, type ArtworkSubmissionView } from '@mpb/artwork-core'
import type { OrderLineId } from '@mpb/ordering-core'
import { ArtworkId, deepEqual, err, ok, type Shopper } from '@mpb/shared'
import type { ArtworkIds } from '@mpb/storefront-api'
import { type Answer, type StorefrontFacadeDeps, wrap } from './support.ts'

export type Drafts = ReturnType<typeof createDrafts>

/** Checks and copies of the draft artworks attached to cart lines and quick orders. */
export function createDrafts({ artwork, carts, idSequence }: StorefrontFacadeDeps) {
  const nextArtworkId = async (): Promise<ArtworkId> => ArtworkId.unsafe(`art-${await idSequence.next()}`)

  /** Fails with `DraftArtworkNotOwned` unless every artwork exists and satisfies `allowed`. Unknown ids fail the same
   * way as foreign ones, so the check does not reveal which artwork ids exist.
   */
  const verify = async (
    artworkIds: readonly ArtworkId[],
    allowed: (view: ArtworkSubmissionView) => boolean,
  ): Answer<void> => {
    for (const artworkId of artworkIds) {
      const view = await artwork.getById(artworkId)
      if (!view.ok || !allowed(view.value)) return err({ _tag: 'DraftArtworkNotOwned', artworkId })
    }
    return ok()
  }

  return {
    nextArtworkId,
    verify,

    /** Every artwork must be a draft of `shopper` uploaded for the component it is attached to. */
    verifyOwned: async (shopper: Shopper, artworkIds: ArtworkIds): Answer<void> => {
      const owner = ArtworkOwner.Draft(shopper)
      for (const [componentKey, artworkId] of Object.entries(artworkIds)) {
        const owned = await verify([artworkId], v => v.componentKey === componentKey && deepEqual(v.owner, owner))
        if (!owned.ok) return owned
      }
      return ok()
    },

    /** The artworks for cart line `lineId`: each one already backing *another* line of the shopper's cart (a line copied
     * as an alternative) is replaced by a copy, because an artwork belongs to exactly one line.
     */
    forLine: async (shopper: Shopper, lineId: OrderLineId, artworkIds: ArtworkIds): Answer<ArtworkIds> => {
      const otherLines = (await carts.getCart(shopper))?.lines.filter(l => l.lineId !== lineId) ?? []
      const taken = new Set(otherLines.flatMap(l => Object.values(l.artworkIds)))
      const own: Record<string, ArtworkId> = {}
      for (const [componentKey, artworkId] of Object.entries(artworkIds)) {
        own[componentKey] = artworkId
        if (!taken.has(artworkId)) continue
        const copy = await wrap('ArtworkFailure', artwork.copyDraft(artworkId, await nextArtworkId()))
        if (!copy.ok) return copy
        own[componentKey] = copy.value.id
      }
      return ok(own)
    },
  }
}
