import { absurd, err, isNonEmpty, type NonEmpty, ok, type Result } from '@mpb/shared'
import { DesignDocument } from './document.ts'
import type { DesignElement } from './elements.ts'
import { FontCatalog } from './font-catalog.ts'
import { type CutSpec, VectorPath } from './format.ts'
import type { Point } from './geometry.ts'
import type { AssetId } from './ids.ts'

/** Structural invariants of a design document, enforced when a design is persisted (locally or on the server). */

export const MaxPages = 200
export const MaxElementsPerPage = 300
export const MaxTextLength = 5000
export const MaxAssets = 1000
export const MaxTrimMm = 3000
export const MaxCutContours = 200
export const MaxCutSegments = 5000

const finite = Number.isFinite
const within = (v: number, min: number, max: number): boolean => v >= min && v <= max
const finitePoint = (p: Point) => finite(p.x) && finite(p.y)

/** Collects the message of every violated rule. */
type Check = (cond: boolean, message: string) => void

export function validate(doc: DesignDocument): Result<DesignDocument, NonEmpty<string>> {
  const errors: string[] = []
  const check: Check = (cond, message) => {
    if (!cond) errors.push(message)
  }

  check(
    within(doc.formatVersion, 1, DesignDocument.CurrentFormatVersion),
    `Unsupported format version ${doc.formatVersion}`,
  )
  const f = doc.format
  check(f.trimWidthMm > 0 && f.trimWidthMm <= MaxTrimMm, 'Trim width out of range')
  check(f.trimHeightMm > 0 && f.trimHeightMm <= MaxTrimMm, 'Trim height out of range')
  check(within(f.bleedMm, 0, 25), 'Bleed out of range')
  check(within(f.safeMarginMm, 0, 50), 'Safe margin out of range')
  if (f.cut) checkCut(f.cut, check)

  const policy = doc.pagePolicy
  check(
    policy.minPages >= 1 && policy.maxPages >= policy.minPages && policy.maxPages <= MaxPages && policy.step >= 1,
    'Invalid page policy',
  )
  check(doc.pages.length > 0, 'A design needs at least one page')
  check(doc.pages.length <= MaxPages, `At most ${MaxPages} pages`)
  check(allDistinct(doc.pages), 'Duplicate page ids')
  check(doc.assets.length <= MaxAssets, `At most ${MaxAssets} images`)
  check(allDistinct(doc.assets), 'Duplicate asset ids')
  check(allDistinct(DesignDocument.allElements(doc)), 'Duplicate element ids')

  const assetIds = new Set(doc.assets.map(a => a.id))
  for (const page of doc.pages) {
    check(page.elements.length <= MaxElementsPerPage, `Page ${page.id} has more than ${MaxElementsPerPage} elements`)
    for (const el of page.elements) checkElement(el, assetIds, check)
  }
  return isNonEmpty(errors) ? err(errors) : ok(doc)
}

const allDistinct = (items: readonly { id: string }[]): boolean => new Set(items.map(i => i.id)).size === items.length

function checkCut({ backingPaddingMm, shape }: CutSpec, check: Check): void {
  check(within(backingPaddingMm, 0, 50), 'Cut backing padding out of range')
  switch (shape._tag) {
    case 'Rectangle':
      check(finite(shape.cornerRadiusMm) && shape.cornerRadiusMm >= 0, 'Cut corner radius must be non-negative')
      break
    case 'Polygon':
      check(within(shape.sides, 3, 32), 'Cut polygon sides out of range')
      check(finite(shape.cornerRadiusMm) && shape.cornerRadiusMm >= 0, 'Cut polygon corner radius must be non-negative')
      break
    case 'Star':
      check(within(shape.points, 3, 32), 'Cut star points out of range')
      check(shape.innerRatio > 0.1 && shape.innerRatio < 1, 'Cut star inner ratio out of range')
      break
    case 'ScallopedBadge':
      check(within(shape.scallops, 4, 64), 'Cut badge scallops out of range')
      break
    case 'AutoContour': {
      const { contours } = shape.cachedPath
      check(within(shape.offsetMm, 0, 30), 'Auto-contour offset out of range')
      check(within(shape.smoothingMm, 0.02, 10), 'Auto-contour smoothing out of range')
      check(within(shape.bridgeGapsMm, 0, 30), 'Auto-contour gap bridge out of range')
      check(contours.length <= MaxCutContours, `At most ${MaxCutContours} cut contours`)
      check(VectorPath.segmentCount(shape.cachedPath) <= MaxCutSegments, `At most ${MaxCutSegments} cut segments`)
      check(
        contours.every(
          c =>
            finitePoint(c.start) &&
            c.segments.every(
              s => finitePoint(s.to) && (s._tag === 'LineTo' || (finitePoint(s.c1) && finitePoint(s.c2))),
            ),
        ),
        'Auto-contour contains non-finite coordinates',
      )
      break
    }
    case 'Ellipse':
    case 'Pill':
    case 'Heart':
    case 'Arch':
      return
    default:
      absurd(shape)
  }
}

function checkElement(el: DesignElement, assetIds: ReadonlySet<AssetId>, check: Check): void {
  const { x, y, width, height, rotation } = el.frame
  check(
    [x, y, width, height, rotation].every(finite) && width > 0 && height > 0,
    `Element ${el.id} has an invalid frame`,
  )
  check(within(el.opacity, 0, 1), `Element ${el.id} opacity out of range`)
  const c = el.content
  switch (c._tag) {
    case 'Text':
      check(c.text.length <= MaxTextLength, `Element ${el.id} text too long`)
      check(c.style.sizePt > 0 && c.style.sizePt <= 1000, `Element ${el.id} font size out of range`)
      check(FontCatalog.contains(c.style.fontKey), `Element ${el.id} uses unknown font '${c.style.fontKey}'`)
      break
    case 'Image':
      if (c.asset) check(assetIds.has(c.asset), `Element ${el.id} references missing image ${c.asset}`)
      check(within(c.crop.zoom, 0.1, 10), `Element ${el.id} zoom out of range`)
      break
    case 'Calendar':
      check(
        within(c.spec.month, 1, 12) && within(c.spec.year, 1900, 2200),
        `Element ${el.id} has an invalid calendar month`,
      )
      check(FontCatalog.contains(c.spec.fontKey), `Element ${el.id} uses unknown font '${c.spec.fontKey}'`)
      break
    case 'Shape':
    case 'Clipart':
      return
    default:
      absurd(c)
  }
}
