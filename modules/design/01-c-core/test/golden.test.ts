import { checkRoundTrip, golden } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import * as Design from '../src/index.ts'

const types = [
  'AssetId',
  'AssetStorage',
  'BindingEdge',
  'BindingGuide',
  'BorderFill',
  'CalendarSpec',
  'ClipartKind',
  'CmykPreview',
  'ColorProfile',
  'ContourSource',
  'CutKind',
  'CutRole',
  'CutShape',
  'CutSpec',
  'DesignAssetRecord',
  'DesignColor',
  'DesignDocument',
  'DesignElement',
  'DesignError',
  'DesignFormat',
  'DesignPage',
  'DesignProductKind',
  'DesignProject',
  'DesignSnapshot',
  'DesignStatus',
  'DesignSummary',
  'ElementContent',
  'ElementId',
  'Fill',
  'HolidaySet',
  'ImageAsset',
  'ImageCrop',
  'ImageFilter',
  'ImageFit',
  'IssueKind',
  'IssueSeverity',
  'OutputPackaging',
  'PageId',
  'PagePolicy',
  'PageRole',
  'PathSegment',
  'PdfStandard',
  'Placement',
  'Point',
  'ProductBinding',
  'ProductionFile',
  'ProductionFileRole',
  'ProductionMarks',
  'ProductionOutput',
  'ProductionOutputId',
  'ProductionOutputStatus',
  'ProductionProfile',
  'ProductionProfileId',
  'RipProvider',
  'ShapeKind',
  'SpecialInkRole',
  'SpotLayerSpec',
  'Stroke',
  'StrokeDash',
  'TextHAlign',
  'TextStyle',
  'TextVAlign',
  'VectorContour',
  'VectorPath',
  'WeekStart',
] as const

describe('design golden values', () => {
  it.each(types)('%s round-trips', name => {
    expect(checkRoundTrip(`design/${name}`, Design[name]).mismatches).toEqual([])
  })

  it('error messages match', () => {
    for (const { value, message } of golden<{ value: Design.DesignError; message: string }[]>(
      'design/DesignError.messages',
    ))
      expect(Design.DesignError.message(value)).toBe(message)
  })

  it('built-in production profiles match', () => {
    // The fixture also holds generated profiles.
    expect(golden('design/ProductionProfile')).toEqual(expect.arrayContaining([...Design.ProductionProfiles.all]))
  })

  it('template documents match', () => {
    const recorded = golden<unknown[]>('design/DesignDocument').map(d => Design.DesignDocument.parse(d))
    // The desk calendar was not recorded.
    for (const t of Design.DesignTemplates.all.filter(t => t.key !== 'desk-calendar'))
      expect(recorded).toContainEqual(Design.DesignTemplates.instantiate(t, { language: 'Cs', year: 2027 }))
  })
})
