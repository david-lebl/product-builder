import { BlobKey, ByteSize, Dimension2D, FileFormat, Instant, NonNegativeMm } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  ArtworkStoragePolicy,
  type ExtractedFileSpecs,
  PartNumber,
  PreflightReport,
  PreflightRequirement,
  StagingArea,
  UploadId,
  UploadParts,
} from '../src/index.ts'
import { PreflightEvaluator } from '../src/preflight.ts'

const now = Instant.unsafe('2026-03-10T10:00:00Z')
const a5 = PreflightRequirement.make({
  expectedTrimSize: Dimension2D.A5,
  requiredBleed: NonNegativeMm.unsafe(3),
  expectedPageCount: 2,
})
const good: ExtractedFileSpecs = {
  resolutionDpi: 300,
  trimSize: Dimension2D.rotated(Dimension2D.A5),
  bleed: NonNegativeMm.unsafe(3),
  colorSpace: 'CMYK',
  pageCount: 2,
  fontsEmbedded: true,
  hasUnflattenedTransparency: false,
}
const evaluate = (specs: Partial<ExtractedFileSpecs>) => PreflightEvaluator.evaluate({ ...good, ...specs }, a5, now)
const part = PartNumber.unsafe

describe('preflight', () => {
  it('catches low DPI, missing bleed, wrong trim size, page count and unembedded fonts', () => {
    const report = evaluate({
      resolutionDpi: 120,
      trimSize: Dimension2D.A4,
      bleed: NonNegativeMm.zero,
      colorSpace: 'RGB',
      pageCount: 1,
      fontsEmbedded: false,
    })
    expect(PreflightReport.hasFailures(report)).toBe(true)
    expect(report.checks.filter(c => c.outcome._tag === 'Failed')).toHaveLength(5)
    expect(report.checks.find(c => c.kind === 'TrimDimensions')!.outcome).toEqual({
      _tag: 'Failed',
      detail: 'Trim size 210×297mm does not match expected 148×210mm (±1mm)',
    })
  })

  it('passes a rotated trim size', () => {
    expect(PreflightReport.isCleanPass(evaluate({}))).toBe(true)
    expect(PreflightReport.hasFailures(evaluate({}))).toBe(false)
  })

  it('only warns between two thirds of the minimum resolution and the minimum', () => {
    expect(PreflightReport.hasWarnings(evaluate({ resolutionDpi: 200 }))).toBe(true)
    expect(PreflightReport.hasFailures(evaluate({ resolutionDpi: 199 }))).toBe(true)
  })
})

describe('upload parts', () => {
  it('sizes, offsets and counts follow the declared size and the part size', () => {
    const parts = UploadParts.make(ByteSize.bytes(10), ByteSize.bytes(4))
    const exact = UploadParts.make(ByteSize.bytes(8), ByteSize.bytes(4))
    expect(UploadParts.count(parts)).toBe(3)
    expect(UploadParts.all(parts)).toEqual([0, 1, 2])
    expect(UploadParts.all(parts).map(p => UploadParts.sizeOf(parts, p))).toEqual([4, 4, 2])
    expect(UploadParts.sizeOf(parts, part(3))).toBeUndefined()
    expect(UploadParts.isLast(parts, part(2))).toBe(true)
    expect(UploadParts.isLast(parts, part(1))).toBe(false)
    expect(UploadParts.offsetOf(parts, part(2))).toBe(8)
    expect(UploadParts.count(exact)).toBe(2)
    expect(UploadParts.sizeOf(exact, part(1))).toBe(4)
    expect(UploadParts.count(UploadParts.make(ByteSize.bytes(1), ByteSize.mib(8)))).toBe(1)
  })

  it('part numbers come from plain decimal digits only', () => {
    expect(PartNumber.fromString('12')).toEqual({ ok: true, value: 12 })
    for (const raw of ['-1', '+1', 'x', '', '99999999999']) expect(PartNumber.fromString(raw).ok).toBe(false)
  })

  it('upload ids are random and well-formed', () => {
    const id = UploadId.random()
    expect(UploadId.of(id).ok).toBe(true)
    expect(UploadId.random()).not.toBe(id)
    expect(UploadId.of('upl_xyz').ok).toBe(false)
  })
})

it('the staging area is recognised by its first segment, whatever its case', () => {
  const inside = ['staging/upl_1', 'Staging/upl_1.part0', 'STAGING/x', 'staging']
  const outside = ['artwork/staging/x', 'stagingx/y']
  for (const k of inside) expect(StagingArea.contains(BlobKey.unsafe(k))).toBe(true)
  for (const k of outside) expect(StagingArea.contains(BlobKey.unsafe(k))).toBe(false)
})

it('storage policy: defaults are sane, B2B gets more, content rules follow purpose and declared size', () => {
  const p = ArtworkStoragePolicy.default
  expect(p.allowedFormats.length).toBeGreaterThan(0)
  expect(p.standard.maxRevisionsPerArtwork).toBeGreaterThanOrEqual(1)
  expect(p.b2b.maxFileBytes).toBeGreaterThan(p.standard.maxFileBytes)
  expect(p.b2b.maxRevisionsPerArtwork).toBeGreaterThan(p.standard.maxRevisionsPerArtwork)
  expect(ArtworkStoragePolicy.revisionCap(p, 'B2b')).toBe(p.b2b.maxRevisionsPerArtwork)
  expect(ArtworkStoragePolicy.revisionCap(p, 'Staff')).toBeUndefined()
  expect(ArtworkStoragePolicy.maxFileBytes(p, 'Original', 'Staff')).toBe(p.b2b.maxFileBytes)
  expect(ArtworkStoragePolicy.maxFileBytes(p, 'Preview', 'Staff')).toBe(p.maxPreviewBytes)
  expect(p.uploadPartSize).toBeGreaterThanOrEqual(FileFormat.SniffBytes)
  expect(p.uploadPartSize).toBeLessThan(p.standard.maxFileBytes)
  expect(UploadParts.count(UploadParts.make(p.b2b.maxFileBytes, p.uploadPartSize))).toBe(13)
  const mib = ByteSize.mib(1)
  expect(ArtworkStoragePolicy.contentRules(p, 'Preview', mib)).toEqual({
    allowedFormats: p.previewFormats,
    maxSize: mib,
    declaredSize: mib,
    maxSvgSize: p.maxSvgBytes,
  })
  expect(ArtworkStoragePolicy.contentRules(p, 'Original', mib).allowedFormats).toEqual(p.allowedFormats)
})
