import type { DesignDocument } from './document.ts'
import { ProductionProfileId } from './ids.ts'
import {
  type CmykPreview,
  type CutRole,
  ProductionMarks,
  type ProductionProfile,
  type SpotLayerSpec,
} from './production.ts'

const cmyk = (c: number, m: number, y: number, k: number): CmykPreview => ({ c, m, y, k })
const Magenta = cmyk(0, 1, 0, 0)
const Cyan = cmyk(1, 0, 0, 0)
const Green = cmyk(1, 0, 1, 0)
const Orange = cmyk(0, 0.65, 1, 0)
const Violet = cmyk(0.5, 1, 0, 0)
const SpotW = cmyk(0.15, 0, 0, 0)
const SpotV = cmyk(0, 0.15, 0.35, 0)

/** A hairline cut path. */
const cut = (spotColorName: string, layerName: string, previewCmyk: CmykPreview): SpotLayerSpec => ({
  spotColorName,
  layerName,
  previewCmyk,
  strokeWidthPt: 0.25,
  overprint: true,
  chokeMm: 0,
})
/** A filled special-ink plate. */
const ink = (spotColorName: string, layerName: string, previewCmyk: CmykPreview, chokeMm = 0): SpotLayerSpec => ({
  spotColorName,
  layerName,
  previewCmyk,
  strokeWidthPt: 0,
  overprint: true,
  chokeMm,
})
/** White is choked so it never peeks past the CMYK edges. */
const white = (spotColorName: string, layerName: string) => ink(spotColorName, layerName, SpotW, 0.15)

type CutSpots = Record<'kiss' | 'thru' | 'perf' | 'crease', readonly [spot: string, layer: string]>
const cutMappings = ({ kiss, thru, perf, crease }: CutSpots): Record<CutRole, SpotLayerSpec> => ({
  KissCut: cut(...kiss, Magenta),
  ThruCut: cut(...thru, Cyan),
  BackingCut: cut(...thru, Cyan),
  PerfCut: cut(...perf, Orange),
  Crease: cut(...crease, Green),
})

const GenericPressPdfX4: ProductionProfile = {
  id: ProductionProfileId.unsafe('press-pdfx4'),
  name: 'Press PDF/X-4 (CMYK FOGRA51)',
  description: 'Print-only CMYK PDF/X-4 with TrimBox, BleedBox, and crop marks for digital & offset presses.',
  ripProvider: 'GenericPress',
  packaging: 'PrintOnly',
  pdfStandard: 'PdfX4',
  colorProfile: 'Fogra51',
  cutMappings: {},
  specialInkMappings: { White: white('White', 'White'), Varnish: ink('Varnish', 'Varnish', SpotV) },
  marks: ProductionMarks.make({ cropMarks: true }),
  supportsCutPaths: false,
}

type RipProfile = Omit<ProductionProfile, 'id' | 'pdfStandard' | 'colorProfile' | 'marks' | 'supportsCutPaths'>
/** A print-and-cut RIP: PDF/X-4 with cut paths, without marks (the RIP adds optical marks itself). */
const rip = (id: string, profile: RipProfile): ProductionProfile => ({
  ...profile,
  id: ProductionProfileId.unsafe(id),
  pdfStandard: 'PdfX4',
  colorProfile: 'Fogra51',
  marks: ProductionMarks.make(),
  supportsCutPaths: true,
})

const MimakiRasterLink = rip('rip-rasterlink', {
  name: 'Mimaki RasterLink (Print + Cut)',
  description:
    'Combined PDF/X-4 with overprinted CutContour / CutContourPerf spots and White/Clear plates; optical marks added by RasterLink.',
  ripProvider: 'RasterLink',
  packaging: 'CombinedPdf',
  cutMappings: cutMappings({
    kiss: ['CutContour', 'CutContour'],
    thru: ['CutContourThru', 'CutContourThru'],
    perf: ['CutContourPerf', 'CutContourPerf'],
    crease: ['CutContourCrease', 'CutContourCrease'],
  }),
  specialInkMappings: {
    White: white('White', 'White'),
    Varnish: ink('Clear', 'Clear', SpotV),
    Primer: ink('Primer', 'Primer', Violet),
  },
})

const SummaGoSignCombined = rip('rip-gosign-combined', {
  name: 'Summa GoSign (Combined Layers)',
  description:
    'Combined PDF/X-4 with GoSign-named OCG layers & spot colors (Kiss-cut, Thru-cut, Crease) for RIPs that pass cut layers through.',
  ripProvider: 'GoSign',
  packaging: 'CombinedPdf',
  cutMappings: cutMappings({
    kiss: ['Kiss-cut', 'Kiss-cut'],
    thru: ['Thru-cut', 'Thru-cut'],
    perf: ['FlexCut', 'FlexCut'],
    crease: ['Crease', 'Crease'],
  }),
  specialInkMappings: { White: white('Spot1', 'White'), Varnish: ink('Spot2', 'Varnish', SpotV) },
})

const SummaGoSignSplit = rip('rip-gosign-split', {
  name: 'Summa GoSign (Split Print + Cut)',
  description:
    'Produces two box-matched PDFs: a clean CMYK Print PDF for the printer RIP and a vector Cut PDF with GoSign OCG layers (Kiss-cut, Thru-cut).',
  ripProvider: 'GoSign',
  packaging: 'SeparatePrintAndCut',
  cutMappings: SummaGoSignCombined.cutMappings,
  specialInkMappings: SummaGoSignCombined.specialInkMappings,
})

const RolandVersaWorks = rip('rip-versaworks', {
  name: 'Roland VersaWorks (Print + Cut)',
  description:
    'Combined PDF/X-4 using Roland VersaWorks spot names (CutContour, PerfCutContour, RDG_WHITE, RDG_GLOSS).',
  ripProvider: 'VersaWorks',
  packaging: 'CombinedPdf',
  cutMappings: cutMappings({
    kiss: ['CutContour', 'CutContour'],
    thru: ['PerfCutContour', 'PerfCutContour'],
    perf: ['PerfCutContour', 'PerfCutContour'],
    crease: ['Crease', 'Crease'],
  }),
  specialInkMappings: {
    White: white('RDG_WHITE', 'RDG_WHITE'),
    Varnish: ink('RDG_GLOSS', 'RDG_GLOSS', SpotV),
    Primer: ink('RDG_PRIMER', 'RDG_PRIMER', Violet),
  },
})

const OnyxCaldera = rip('rip-onyx-caldera', {
  name: 'Onyx / Caldera (Print + Cut)',
  description:
    'Combined PDF/X-4 with CutContour / Thru-cut / Kiss-cut spot colors and OCG layers for large-format RIP workflows.',
  ripProvider: 'OnyxCaldera',
  packaging: 'CombinedPdf',
  cutMappings: cutMappings({
    kiss: ['CutContour', 'Kiss-cut'],
    thru: ['Thru-cut', 'Thru-cut'],
    perf: ['PerfCut', 'PerfCut'],
    crease: ['Crease', 'Crease'],
  }),
  specialInkMappings: { White: white('Spot1', 'White'), Varnish: ink('Spot2', 'Varnish', SpotV) },
})

const all: readonly ProductionProfile[] = [
  GenericPressPdfX4,
  MimakiRasterLink,
  SummaGoSignCombined,
  SummaGoSignSplit,
  RolandVersaWorks,
  OnyxCaldera,
]

/** Built-in manufacturing profiles (code-defined, easily extensible). */
export const ProductionProfiles = {
  GenericPressPdfX4,
  MimakiRasterLink,
  SummaGoSignCombined,
  SummaGoSignSplit,
  RolandVersaWorks,
  OnyxCaldera,
  all,
  find: (id: ProductionProfileId): ProductionProfile | undefined => all.find(p => p.id === id),
  /** The default profile of a design (cut-enabled products → Mimaki RasterLink; rectangular print products → Press
   * PDF/X-4). Staff can always re-generate with any other RIP profile.
   */
  recommendFor: (doc: DesignDocument): ProductionProfile => (doc.format.cut ? MimakiRasterLink : GenericPressPdfX4),
}
