import type { ArtworkId, ComponentKey, EmployeeId, Instant, NonEmptyString } from '@mpb/shared'
import type { ArtworkOwner } from './artwork.ts'

export type ArtworkUploaded = {
  _tag: 'ArtworkUploaded'
  artworkId: ArtworkId
  owner: ArtworkOwner
  componentKey: ComponentKey
  revisionNumber: number
  occurredAt: Instant
}

export type ArtworkApproved = {
  _tag: 'ArtworkApproved'
  artworkId: ArtworkId
  owner: ArtworkOwner
  approvedBy: EmployeeId
  occurredAt: Instant
}

/** Staff asked the customer for a new revision of the file. */
export type ArtworkChangesRequested = {
  _tag: 'ArtworkChangesRequested'
  artworkId: ArtworkId
  owner: ArtworkOwner
  componentKey: ComponentKey
  notes: NonEmptyString
  occurredAt: Instant
}

/** Staff refused the file outright (it cannot be fixed by a small revision). */
export type ArtworkRejected = {
  _tag: 'ArtworkRejected'
  artworkId: ArtworkId
  owner: ArtworkOwner
  componentKey: ComponentKey
  rejectedBy: EmployeeId
  reason: NonEmptyString
  occurredAt: Instant
}

export type ArtworkEvent = ArtworkUploaded | ArtworkApproved | ArtworkChangesRequested | ArtworkRejected
