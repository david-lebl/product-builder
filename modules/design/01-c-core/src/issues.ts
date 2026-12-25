import { tagged, variant } from '@mpb/shared'
import { z } from 'zod'
import type { ElementId, PageId } from './ids.ts'

export const IssueSeverity = z.enum(['Error', 'Warning', 'Info'])
export type IssueSeverity = z.infer<typeof IssueSeverity>

export const IssueKind = tagged(
  /** Photo would print below the minimum acceptable resolution. */
  variant('VeryLowResolution', { dpi: z.int() }),
  /** Photo prints below the recommended resolution (visible softness). */
  variant('LowResolution', { dpi: z.int() }),
  /** A photo slot was left empty (prints as blank paper). */
  variant('EmptyPhotoSlot'),
  /** Text or another important element crosses the safe margin and may be trimmed off. */
  variant('OutsideSafeArea'),
  /** Content touches the trim edge without extending into the bleed (white hairline after cutting). */
  variant('ExtendToBleed'),
  /** Content overlaps the binding holes strip (wire-o / spiral). */
  variant('InBindingZone'),
  variant('TextTooSmall', { sizePt: z.number() }),
  variant('EmptyText'),
  /** The element references an image that is missing from the document. */
  variant('MissingImage'),
  /** The image is only stored on this device; it must be uploaded before ordering or syncing. */
  variant('NotUploaded'),
  /** An auto-contour die-cut has no traced vector path yet. */
  variant('EmptyCutPath'),
  /** A through-cut die-cut contains several disconnected outer shapes (would cut into separate pieces). */
  variant('DisconnectedCutIslands', { count: z.int() }),
  /** The die-cut contour has an acute corner that may tear vinyl during cutting or weeding. */
  variant('SharpCutCorners', { minAngleDeg: z.int() }),
)
export type IssueKind = z.infer<typeof IssueKind>

export type DesignIssue = { severity: IssueSeverity; kind: IssueKind; pageId: PageId; elementId?: ElementId }
