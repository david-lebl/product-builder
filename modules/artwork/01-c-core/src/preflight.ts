import type { Decimal, Instant } from '@mpb/shared'
import type {
  CheckOutcome,
  ExtractedFileSpecs,
  PreflightCheckKind,
  PreflightReport,
  PreflightRequirement,
} from './artwork.ts'

const passed: CheckOutcome = { _tag: 'Passed' }
const warning = (detail: string): CheckOutcome => ({ _tag: 'Warning', detail })
const failed = (detail: string): CheckOutcome => ({ _tag: 'Failed', detail })

const resolution = (specs: ExtractedFileSpecs, req: PreflightRequirement): CheckOutcome => {
  const [actual, min] = [specs.resolutionDpi, req.minResolutionDpi]
  if (actual >= min) return passed
  // Down to two thirds of the minimum the print is still acceptable, just softer.
  return actual >= Math.floor((min * 2) / 3)
    ? warning(`Resolution ${actual} DPI is below recommended ${min} DPI`)
    : failed(`Resolution ${actual} DPI is below minimum ${min} DPI`)
}

const trimDimensions = (specs: ExtractedFileSpecs, req: PreflightRequirement): CheckOutcome => {
  const { trimSize: actual } = specs
  const { expectedTrimSize: expected, dimensionToleranceMm: tolerance } = req
  const near = (a: Decimal, b: Decimal) => a.minus(b).abs().lte(tolerance)
  const matches = near(actual.width, expected.width) && near(actual.height, expected.height)
  const matchesRotated = near(actual.width, expected.height) && near(actual.height, expected.width)
  return matches || matchesRotated
    ? passed
    : failed(
        `Trim size ${actual.width}×${actual.height}mm does not match expected ` +
          `${expected.width}×${expected.height}mm (±${tolerance}mm)`,
      )
}

const colorSpace = (specs: ExtractedFileSpecs, req: PreflightRequirement): CheckOutcome => {
  if (req.allowedColorSpaces.includes(specs.colorSpace)) return passed
  return specs.colorSpace === 'RGB'
    ? warning('RGB artwork will be auto-converted to CMYK; minor color shift possible')
    : failed(`Color space ${specs.colorSpace} not allowed (expected one of ${req.allowedColorSpaces.join(', ')})`)
}

/** Automated prepress preflight. */
export const PreflightEvaluator = {
  evaluate: (specs: ExtractedFileSpecs, req: PreflightRequirement, now: Instant): PreflightReport => {
    const checks: [PreflightCheckKind, CheckOutcome][] = [
      ['Resolution', resolution(specs, req)],
      [
        'Bleed',
        specs.bleed.gte(req.requiredBleed)
          ? passed
          : failed(`Bleed ${specs.bleed}mm is less than required ${req.requiredBleed}mm`),
      ],
      ['TrimDimensions', trimDimensions(specs, req)],
      ['ColorSpace', colorSpace(specs, req)],
      [
        'FontEmbedding',
        !req.requireEmbeddedFonts || specs.fontsEmbedded
          ? passed
          : failed('Fonts are not embedded or converted to outlines'),
      ],
      [
        'Transparency',
        specs.hasUnflattenedTransparency
          ? warning('Unflattened transparency detected — verify overprint preview')
          : passed,
      ],
    ]
    if (req.expectedPageCount !== undefined)
      checks.push([
        'PageCount',
        specs.pageCount === req.expectedPageCount
          ? passed
          : failed(`Expected ${req.expectedPageCount} page(s), found ${specs.pageCount}`),
      ])
    return { checks: checks.map(([kind, outcome]) => ({ kind, outcome })), evaluatedAt: now }
  },
}
