import { describe, expect, it } from 'vitest'
import {
  type AlphaMask,
  AssetId,
  CalendarSpec,
  ContourTracer,
  CutGeometry,
  CutShape,
  DesignColor,
  type DesignDocument,
  DesignElement,
  DesignFormat,
  DesignOps,
  DesignPage,
  DesignPreflight,
  DesignPresets,
  DesignSvg,
  DesignTemplates,
  DesignValidation,
  ElementContent,
  ElementId,
  Fill,
  type ImageAsset,
  PageId,
  PagePolicy,
  PathSegment,
  Placement,
  Point,
  ProductionProfiles,
  Rect,
  TextStyle,
  VectorContour,
  VectorPath,
} from '../src/index.ts'

const ctx = { language: 'En', year: 2027 } as const
const element = (id: string, frame: Placement, content: ElementContent) =>
  DesignElement.make(ElementId.unsafe(id), frame, content)
const photo = (id: string, pixelWidth: number, pixelHeight: number): ImageAsset => ({
  id: AssetId.unsafe(id),
  fileName: `${id}.jpg`,
  mimeType: 'image/jpeg',
  pixelWidth,
  pixelHeight,
  sizeBytes: 1000,
  storage: { _tag: 'DeviceOnly' },
})

describe('die-cut geometry & contour tracing', () => {
  const makeMask = (size: number, opaque: (x: number, y: number) => boolean): AlphaMask => ({
    width: size,
    height: size,
    alpha: Uint8Array.from({ length: size * size }, (_, i) => (opaque(i % size, Math.floor(i / size)) ? 255 : 0)),
    boundsMm: Rect.make(0, 0, size, size),
  })

  it.each([
    CutShape.Rectangle(0),
    CutShape.Rectangle(8),
    CutShape.Ellipse,
    CutShape.Pill,
    CutShape.Polygon(6, 0),
    CutShape.Polygon(6, 4),
    CutShape.Star(5, 0.5),
    CutShape.Heart,
    CutShape.Arch,
    CutShape.ScallopedBadge(12),
  ])('$_tag produces one closed contour fitting the trim box', shape => {
    const path = CutGeometry.shapePath(shape, Rect.make(0, 0, 80, 60))
    expect(CutGeometry.outerLoopCount(path)).toBe(1)
    const b = CutGeometry.bounds(path)!
    expect(b.width).toBeGreaterThan(50)
    expect(b.height).toBeGreaterThan(40)
    expect(CutGeometry.containsPoint(path, Point.make(40, 30))).toBe(true)
    expect(CutGeometry.toSvgPathD(path)).toMatch(/^M.*Z$/)
  })

  it('a round contour has the area of its circle', () => {
    const circle = CutGeometry.shapePath(CutShape.Ellipse, Rect.make(0, 0, 80, 80))
    expect(Math.abs(CutGeometry.area(circle.contours[0]!) - Math.PI * 40 * 40)).toBeLessThan(25)
  })

  it('auto-contour traces a transparent shape with accurate outward offset and live field reuse', () => {
    // 100×100 px covering 100×100 mm: centered 40×40 mm opaque square at [30..70, 30..70]
    const field = ContourTracer.buildDistanceField(
      makeMask(100, (x, y) => x >= 30 && x < 70 && y >= 30 && y < 70),
      10,
    )
    const trace = (offsetMm: number) =>
      ContourTracer.traceFromField(field, { offsetMm, bridgeGapsMm: 0, smoothingMm: 0.25 })
    const narrow = trace(1)
    const wide = trace(5)
    expect(narrow).toMatchObject({ hasTransparency: true, islandCount: 1, holeCount: 0 })
    expect(wide.islandCount).toBe(1)
    // 40 mm square + 2×offset on each axis
    for (const [result, size] of [
      [narrow, 42],
      [wide, 50],
    ] as const) {
      const b = CutGeometry.bounds(result.path)!
      expect(Math.abs(b.width - size)).toBeLessThan(2)
      expect(Math.abs(b.height - size)).toBeLessThan(2)
    }
    expect(CutGeometry.area(wide.path.contours[0]!)).toBeGreaterThan(CutGeometry.area(narrow.path.contours[0]!))
  })

  it('auto-contour bridges gaps between nearby islands when bridgeGapsMm is enabled', () => {
    // Two 20×20 mm squares separated by a 4 mm gap
    const mask = makeMask(100, (x, y) => y >= 40 && y < 60 && ((x >= 20 && x < 40) || (x >= 44 && x < 64)))
    expect(ContourTracer.trace(mask, { offsetMm: 0.5, bridgeGapsMm: 0 }).islandCount).toBe(2)
    expect(ContourTracer.trace(mask, { offsetMm: 1, bridgeGapsMm: 3 }).islandCount).toBe(1)
  })

  it('auto-contour handles interior holes, fully opaque images and empty masks', () => {
    const ring = makeMask(100, (x, y) => {
      const d = Math.hypot(x - 50, y - 50)
      return d <= 32 && d >= 14
    })
    const noHoles = ContourTracer.trace(ring, { offsetMm: 1, bridgeGapsMm: 0, includeHoles: false })
    const withHoles = ContourTracer.trace(ring, { offsetMm: 1, bridgeGapsMm: 0, includeHoles: true })
    expect(noHoles).toMatchObject({ islandCount: 1, holeCount: 0 })
    expect(noHoles.path.contours).toHaveLength(1)
    expect(withHoles).toMatchObject({ islandCount: 1, holeCount: 1 })
    expect(withHoles.path.contours).toHaveLength(2)

    const opaque = ContourTracer.trace(
      makeMask(40, () => true),
      { offsetMm: 0, bridgeGapsMm: 0 },
    )
    expect(opaque).toMatchObject({ hasTransparency: false, islandCount: 1 })

    const empty = ContourTracer.trace(makeMask(40, () => false))
    expect(empty).toMatchObject({ path: VectorPath.empty, islandCount: 0 })
  })

  it('preflight checks empty cut paths, disconnected islands, sharp corners and shaped safe area', () => {
    const base = DesignTemplates.blank(ctx, 'Sticker')
    const tagsOf = (doc: DesignDocument) => DesignPreflight.check(doc).map(i => i.kind._tag)

    const emptyCut = DesignOps.setCutShape(base, CutShape.AutoContour())
    expect(DesignPreflight.errors(DesignPreflight.check(emptyCut)).map(i => i.kind._tag)).toContain('EmptyCutPath')

    // Disconnected islands: flagged on ThruCut, allowed on KissCut
    const twoLoops = VectorPath.make([
      CutGeometry.roundedRect(Rect.make(5, 25, 25, 25), 2),
      CutGeometry.roundedRect(Rect.make(50, 25, 25, 25), 2),
    ])
    const thruIslands = DesignOps.updateAutoContourPath(emptyCut, twoLoops)
    expect(DesignPreflight.check(thruIslands).map(i => i.kind)).toContainEqual({
      _tag: 'DisconnectedCutIslands',
      count: 2,
    })
    expect(tagsOf(DesignOps.setCutKind(thruIslands, 'KissCut'))).not.toContain('DisconnectedCutIslands')

    expect(tagsOf(DesignOps.setCutShape(base, CutShape.Star(8, 0.2)))).toContain('SharpCutCorners')

    // Text in the corner of an 80×80 circular sticker is inside the rectangular safe box but outside the circle
    const page = base.pages[0]!.id
    const text = (id: string, frame: Placement, t: string) =>
      element(id, frame, ElementContent.Text(t, TextStyle.make({ sizePt: 10 })))
    const withTexts = DesignOps.addElement(
      DesignOps.addElement(base, page, text('corner-txt', Placement.make(5, 5, 12, 8), 'Hi')),
      page,
      text('center-txt', Placement.make(25, 35, 30, 10), 'Ok'),
    )
    const unsafe = DesignPreflight.check(withTexts)
      .filter(i => i.kind._tag === 'OutsideSafeArea')
      .map(i => i.elementId)
    expect(unsafe).toContain('corner-txt')
    expect(unsafe).not.toContain('center-txt')
  })

  it('SVG renderer clips preview to cut contour, shows kiss-cut backing and toggles cut-line layer', () => {
    const doc = DesignTemplates.instantiate(DesignTemplates.find('sticker-rounded-label')!, ctx)
    const page = doc.pages[0]!
    const assetUrl = () => undefined
    const preview = DesignSvg.renderPage(doc, page, { assetUrl, mode: 'Preview', idPrefix: 's', clipToTrim: true })
    expect(preview).toContain('clip-rule="evenodd"')
    expect(preview).toContain('stroke-dasharray') // kiss-cut preview outline
    expect(preview).not.toContain('data-ve-layer="cut"')

    const print = DesignSvg.renderPage(doc, page, { assetUrl, mode: 'Print', idPrefix: 'p' })
    expect(print).not.toContain('data-ve-layer="cut"')

    const withCut = DesignSvg.renderPage(doc, page, { assetUrl, mode: 'Editor', idPrefix: 'e', includeCutLines: true })
    expect(withCut).toContain('data-ve-layer="cut"')
    expect(withCut).toContain('data-ve-cut="kiss-cut"')
    expect(withCut).toContain('data-ve-cut="backing"')
  })

  it.each([
    ['polygon with two sides', CutShape.Polygon(2, 0)],
    ['star turned inside out', CutShape.Star(5, 1.5)],
    ['negative corner radius', CutShape.Rectangle(-2)],
    [
      'NaN coordinates',
      CutShape.AutoContour({
        cachedPath: VectorPath.make([
          VectorContour.make(Point.make(Number.NaN, 0), [PathSegment.LineTo(Point.make(10, 10))]),
        ]),
      }),
    ],
  ])('validation rejects a %s', (_, shape) => {
    const doc = DesignOps.setCutShape(DesignTemplates.blank(ctx, 'Sticker'), shape)
    expect(DesignValidation.validate(doc).ok).toBe(false)
  })

  it('insetPath shrinks contours inward by the choke and drops collapsed shapes', () => {
    const choked = CutGeometry.insetPath(CutGeometry.shapePath(CutShape.Rectangle(0), Rect.make(0, 0, 80, 60)), 0.25)
    const pts = CutGeometry.sampleContour(choked.contours[0]!, 4)
    const xs = pts.map(p => p.x)
    const ys = pts.map(p => p.y)
    for (const [actual, expected] of [
      [Math.min(...xs), 0.25],
      [Math.max(...xs), 79.75],
      [Math.min(...ys), 0.25],
      [Math.max(...ys), 59.75],
    ] as const)
      expect(Math.abs(actual - expected)).toBeLessThan(0.02)
    const tiny = CutGeometry.shapePath(CutShape.Rectangle(0), Rect.make(0, 0, 0.4, 0.4))
    expect(CutGeometry.insetPath(tiny, 0.5).contours).toEqual([])
  })
})

describe('preflight & rendering', () => {
  const single = (id: string, elements: DesignElement[], background: Fill = Fill.Solid(DesignColor.White)) =>
    DesignPage.make(PageId.unsafe(id), { _tag: 'Single' }, background, elements)

  it('preflight flags empty slots, low resolution, unsafe text and missing bleed', () => {
    const low = photo('low', 400, 300)
    const doc: DesignDocument = {
      formatVersion: 1,
      product: { kind: 'Flyer' },
      format: DesignPresets.format('Flyer'),
      pagePolicy: PagePolicy.make(1, 1),
      pages: [
        single('p', [
          element('e1', Placement.make(10, 10, 50, 40), ElementContent.Image()),
          element('e2', Placement.make(10, 60, 120, 90), ElementContent.Image(low.id)),
          element('e3', Placement.make(1, 160, 100, 20), ElementContent.Text('Hello', TextStyle.make({ sizePt: 5 }))),
          element(
            'e4',
            Placement.make(0, 190, 148, 20),
            ElementContent.Shape('Rectangle', Fill.Solid(DesignColor.Black)),
          ),
        ]),
      ],
      assets: [low],
    }
    const issues = DesignPreflight.check(doc)
    for (const [elementId, kind] of [
      ['e1', { _tag: 'EmptyPhotoSlot' }],
      ['e2', { _tag: 'VeryLowResolution' }],
      ['e3', { _tag: 'OutsideSafeArea' }],
      ['e3', { _tag: 'TextTooSmall', sizePt: 5 }],
      ['e4', { _tag: 'ExtendToBleed' }],
    ] as const)
      expect(issues).toContainEqual(expect.objectContaining({ elementId, kind: expect.objectContaining(kind) }))
    expect(DesignPreflight.minimumDpi(doc)).toBeLessThan(150)
  })

  it('SVG renderer emits trim-relative geometry, escapes text and resolves assets', () => {
    const asset = photo('ph', 1200, 800)
    const page = single(
      'p',
      [
        element(
          't',
          Placement.make(10, 10, 50, 10, 15),
          ElementContent.Text('Tom & <Jerry>', TextStyle.make({ fontKey: 'playfair' })),
        ),
        element('i', Placement.make(0, 20, 60, 40), ElementContent.Image(asset.id, { filter: 'Grayscale' })),
        element(
          'c',
          Placement.make(0, 70, 80, 60),
          ElementContent.Calendar(CalendarSpec.make(2027, 5, { language: 'Cs', holidays: 'Czech' })),
        ),
        element('s', Placement.make(5, 5, 10, 10), ElementContent.Clipart('Heart', DesignColor.unsafe('#ff0000'))),
      ],
      Fill.Gradient(DesignColor.White, DesignColor.Black, 90),
    )
    const doc: DesignDocument = {
      formatVersion: 1,
      product: { kind: 'Poster' },
      format: DesignFormat.make(100, 150),
      pagePolicy: PagePolicy.make(1, 1),
      pages: [page],
      assets: [asset],
    }
    const svg = DesignSvg.renderPage(doc, page, {
      assetUrl: id => (id === asset.id ? 'blob:photo-1' : undefined),
      mode: 'Editor',
      idPrefix: 'x',
    })
    expect(svg).toMatch(/^<svg/)
    for (const part of [
      'viewBox="-30 -30 1060 1560"',
      'Tom &amp; &lt;Jerry&gt;',
      'Playfair Display',
      'rotate(15 350 150)',
      'blob:photo-1',
      'url(#x-gray)',
      'Květen 2027',
      'data-ve-el="i"',
    ])
      expect(svg).toContain(part)
    expect(DesignSvg.renderPage(doc, page, { assetUrl: () => undefined, mode: 'Print' })).not.toContain('data-ve-el')
    expect(DesignSvg.svgDataUrl('<svg/>')).toBe('data:image/svg+xml;base64,PHN2Zy8+')
  })
})

it('recommends Press PDF/X-4 for rectangular prints and Mimaki RasterLink for die-cut stickers', () => {
  const card = DesignTemplates.instantiate(DesignTemplates.find('bc-classic')!, ctx)
  expect(ProductionProfiles.recommendFor(card).id).toBe(ProductionProfiles.GenericPressPdfX4.id)
  expect(ProductionProfiles.recommendFor(DesignTemplates.blank(ctx, 'Sticker')).id).toBe(
    ProductionProfiles.MimakiRasterLink.id,
  )
})
