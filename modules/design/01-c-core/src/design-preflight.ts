import * as CutGeometry from './cut-geometry.ts'
import { effectiveDpi } from './design-geometry.ts'
import { DesignDocument, type DesignPage } from './document.ts'
import type { DesignElement } from './elements.ts'
import { DesignFormat, VectorContour, VectorPath } from './format.ts'
import { Placement, Rect } from './geometry.ts'
import type { DesignIssue, IssueKind, IssueSeverity } from './issues.ts'

/** Print-readiness checks the editor shows live and the order flow evaluates before the design is submitted. */

export const MinDpi = 150
export const RecommendedDpi = 250
export const MinTextPt = 6
export const MinCutAngleDeg = 30
const Epsilon = 0.05

type Report = (severity: IssueSeverity, kind: IssueKind) => void

export function check(doc: DesignDocument, includeUploadState = false): DesignIssue[] {
  const path = CutGeometry.resolvePath(doc.format)
  const issues: DesignIssue[] = []
  for (const page of doc.pages) {
    if (path) checkCut(doc.format, path, (severity, kind) => issues.push({ severity, kind, pageId: page.id }))
    for (const el of page.elements)
      checkElement(doc, el, path, includeUploadState, (severity, kind) =>
        issues.push({ severity, kind, pageId: page.id, elementId: el.id }),
      )
  }
  return issues
}

function checkCut(format: DesignFormat, path: VectorPath, report: Report): void {
  if (VectorPath.isEmpty(path)) {
    report('Error', { _tag: 'EmptyCutPath' })
    return
  }
  if (format.cut?.kind === 'ThruCut') {
    const count = CutGeometry.outerLoopCount(path)
    if (count > 1) report('Warning', { _tag: 'DisconnectedCutIslands', count })
  }
  const minAngle = Math.min(...path.contours.filter(c => !VectorContour.isEmpty(c)).map(CutGeometry.minCornerAngleDeg))
  if (minAngle < MinCutAngleDeg) report('Warning', { _tag: 'SharpCutCorners', minAngleDeg: Math.round(minAngle) })
}

function checkElement(
  doc: DesignDocument,
  el: DesignElement,
  path: VectorPath | undefined,
  includeUploadState: boolean,
  report: Report,
): void {
  const f = doc.format
  const trim = DesignFormat.trimBox(f)
  const b = Placement.bounds(el.frame)
  const onPage = Rect.intersects(b, trim)
  const c = el.content

  if (c._tag === 'Image') {
    const asset = c.asset && DesignDocument.asset(doc, c.asset)
    if (!c.asset) report('Warning', { _tag: 'EmptyPhotoSlot' })
    else if (!asset) report('Error', { _tag: 'MissingImage' })
    else {
      const dpi = effectiveDpi(el.frame, c.crop, asset.pixelWidth, asset.pixelHeight)
      if (dpi < MinDpi) report('Error', { _tag: 'VeryLowResolution', dpi })
      else if (dpi < RecommendedDpi) report('Warning', { _tag: 'LowResolution', dpi })
      if (includeUploadState && asset.storage._tag === 'DeviceOnly') report('Info', { _tag: 'NotUploaded' })
    }
  } else if (c._tag === 'Text') {
    if (!c.text.trim()) report('Info', { _tag: 'EmptyText' })
    if (c.style.sizePt < MinTextPt) report('Warning', { _tag: 'TextTooSmall', sizePt: c.style.sizePt })
  }

  // Text & calendars must stay inside the safe area (rectangular or cut contour); decorative graphics may bleed.
  const needsSafety = c._tag === 'Text' || c._tag === 'Calendar'
  if (needsSafety && onPage && !insideSafeArea(f, path, el.frame, b)) report('Warning', { _tag: 'OutsideSafeArea' })

  // Images and shapes touching a trim edge should run into the bleed (rectangular products only).
  if ((c._tag === 'Image' || c._tag === 'Shape') && !f.cut && onPage && f.bleedMm > 0 && el.frame.rotation === 0) {
    const bleed = DesignFormat.bleedBox(f)
    const near = 1.5
    const touches =
      (Math.abs(b.x - trim.x) <= near && b.x > bleed.x + Epsilon) ||
      (Math.abs(b.y - trim.y) <= near && b.y > bleed.y + Epsilon) ||
      (Math.abs(Rect.right(b) - Rect.right(trim)) <= near && Rect.right(b) < Rect.right(bleed) - Epsilon) ||
      (Math.abs(Rect.bottom(b) - Rect.bottom(trim)) <= near && Rect.bottom(b) < Rect.bottom(bleed) - Epsilon)
    if (touches) report('Warning', { _tag: 'ExtendToBleed' })
  }

  const binding = DesignFormat.bindingZone(f)
  if (needsSafety && binding && Rect.intersects(b, binding)) report('Warning', { _tag: 'InBindingZone' })
}

function insideSafeArea(f: DesignFormat, path: VectorPath | undefined, frame: Placement, b: Rect): boolean {
  if (path && !VectorPath.isEmpty(path)) return CutGeometry.isFrameInsideSafe(path, frame, f.safeMarginMm, Epsilon)
  const safe = DesignFormat.safeBox(f)
  return (
    b.x >= safe.x - Epsilon &&
    b.y >= safe.y - Epsilon &&
    Rect.right(b) <= Rect.right(safe) + Epsilon &&
    Rect.bottom(b) <= Rect.bottom(safe) + Epsilon
  )
}

export const errors = (issues: readonly DesignIssue[]): DesignIssue[] => issues.filter(i => i.severity === 'Error')
export const warnings = (issues: readonly DesignIssue[]): DesignIssue[] => issues.filter(i => i.severity === 'Warning')

/** Lowest effective resolution of any placed photo (`undefined` for purely vector designs). */
export function minimumDpi(doc: DesignDocument): number | undefined {
  const dpis = doc.pages.flatMap((p: DesignPage) =>
    p.elements.flatMap(({ frame, content }) => {
      const asset = content._tag === 'Image' && content.asset && DesignDocument.asset(doc, content.asset)
      return asset ? [effectiveDpi(frame, content.crop, asset.pixelWidth, asset.pixelHeight)] : []
    }),
  )
  return dpis.length ? Math.min(...dpis) : undefined
}
