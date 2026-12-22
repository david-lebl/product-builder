import {
  ArtworkId,
  BlobKey,
  ByteSize,
  ComponentKey,
  CustomerId,
  DesignId,
  DesignSnapshotId,
  EmployeeId,
  Instant,
  NonEmptyString,
  OrderId,
  ok,
  Sha256,
} from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  AssetId,
  AssetStorage,
  BorderFill,
  CutGeometry,
  CutShape,
  CutSpec,
  DesignColor,
  DesignFormat,
  DesignOps,
  type DesignProject,
  DesignStatus,
  DesignTemplates,
  decodeDocument,
  decodeProject,
  type ImageAsset,
  ProductionOutput,
  ProductionOutputId,
  ProductionProfile,
  ProductionProfiles,
} from '../src/index.ts'

const template = (key: string) =>
  DesignTemplates.instantiate(DesignTemplates.find(key)!, { language: 'En', year: 2027 })

describe('design codecs', () => {
  it.each(DesignTemplates.all.map(t => [t.key, t] as const))('template %s round-trips losslessly', (_, t) => {
    const doc = DesignTemplates.instantiate(t, { language: 'Cs', year: 2027 })
    expect(decodeDocument(JSON.stringify(doc))).toEqual(ok(doc))
  })

  it('projects with owners, statuses and assets round-trip', () => {
    const asset: ImageAsset = {
      id: AssetId.unsafe('sha-abc'),
      fileName: 'photo.jpg',
      mimeType: 'image/jpeg',
      pixelWidth: 4000,
      pixelHeight: 3000,
      sizeBytes: 2_000_000,
      sha256: 'abc',
      storage: AssetStorage.Uploaded('designs/sha-abc'),
    }
    const base = template('poster-photo')
    const page = base.pages[0]!
    const slot = DesignOps.firstEmptySlot(page)!
    const now = Instant.unsafe('2026-11-24T10:00:00Z')
    const project: DesignProject = {
      id: DesignId.unsafe('design-1'),
      name: 'Poster',
      owner: { _tag: 'Customer', customerId: CustomerId.unsafe('c-1') },
      document: DesignOps.placeImage(DesignOps.addAsset(base, asset), page.id, slot, asset.id),
      revision: 7,
      status: DesignStatus.Submitted(ArtworkId.unsafe('art-1'), now),
      createdAt: now,
      updatedAt: now,
    }
    expect(decodeProject(JSON.stringify(project))).toEqual(ok(project))
  })

  it('production profiles and outputs round-trip losslessly', () => {
    for (const profile of ProductionProfiles.all)
      expect(ProductionProfile.parse(JSON.parse(JSON.stringify(profile)))).toEqual(profile)
    const now = Instant.unsafe('2026-12-08T12:00:00Z')
    const { SummaGoSignSplit } = ProductionProfiles
    const out: ProductionOutput = {
      id: ProductionOutputId.unsafe('out-1'),
      snapshotId: DesignSnapshotId.unsafe('snap-1'),
      orderId: OrderId.unsafe('ord-1'),
      lineIndex: 0,
      componentKey: ComponentKey.Main,
      artworkId: ArtworkId.unsafe('art-1'),
      profileId: SummaGoSignSplit.id,
      profileName: SummaGoSignSplit.name,
      ripProvider: 'GoSign',
      packaging: 'SeparatePrintAndCut',
      status: { _tag: 'Ready' },
      files: [
        {
          role: 'Print',
          fileName: NonEmptyString.unsafe('sticker-print.pdf'),
          blobKey: BlobKey.unsafe('production/ord-1/out-1/print.pdf'),
          format: 'pdf',
          size: ByteSize.bytes(1024),
          sha256: Sha256.digest(new TextEncoder().encode('pdf')),
        },
      ],
      requestedBy: EmployeeId.unsafe('emp-1'),
      createdAt: now,
      completedAt: now,
      includeWhiteUnderprint: false,
    }
    expect(ProductionOutput.parse(JSON.parse(JSON.stringify(out)))).toEqual(out)
  })

  it('missing defaulted fields decode (forward-compatible documents)', () => {
    const doc = template('bc-classic')
    const json = JSON.stringify(doc)
      .replaceAll(/,?"locked":false/g, '')
      .replaceAll(/,?"opacity":1(?=[,}])/g, '')
      .replaceAll('{,', '{')
    expect(json).not.toContain('"locked"')
    expect(json).not.toContain('"opacity":1,')
    expect(decodeDocument(json)).toEqual(ok(doc))
  })

  it('invalid colours and broken documents are rejected', () => {
    const json = JSON.stringify(template('bc-bold'))
    expect(json).toContain('#4f46e5')
    expect(decodeDocument(json.replace('#4f46e5', 'purple')).ok).toBe(false)
    expect(decodeDocument('{"formatVersion":1}').ok).toBe(false)
    expect(decodeDocument('not json').ok).toBe(false)
  })

  it('die-cut documents with cached cubic Bézier contours round-trip losslessly', () => {
    const base = DesignTemplates.blank({ language: 'En', year: 2027 }, 'Sticker')
    const doc = DesignOps.setCutSpec(
      base,
      CutSpec.make({
        kind: 'KissCut',
        shape: CutShape.AutoContour({
          offsetMm: 3,
          cachedPath: CutGeometry.shapePath(CutShape.Heart, DesignFormat.trimBox(base.format)),
        }),
        borderFill: BorderFill.Solid(DesignColor.White),
        backingPaddingMm: 5,
      }),
    )
    expect(decodeDocument(JSON.stringify(doc))).toEqual(ok(doc))
  })
})
