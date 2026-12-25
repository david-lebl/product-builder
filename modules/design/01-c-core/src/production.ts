import {
  ArtworkId,
  BlobKey,
  ByteSize,
  ComponentKey,
  DesignSnapshotId,
  EmployeeId,
  enumDict,
  FileFormat,
  Instant,
  NonEmptyString,
  OrderId,
  type Result,
  Sha256Digest,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'
import { ProductionOutputId, ProductionProfileId } from './ids.ts'

// ── Multi-RIP manufacturing profile model ───────────────────────────────────

/** Target RIP / press ecosystem that consumes the generated manufacturing PDF(s). */
export const RipProvider = z.enum(['GenericPress', 'RasterLink', 'GoSign', 'VersaWorks', 'OnyxCaldera', 'Custom'])
export type RipProvider = z.infer<typeof RipProvider>

export const PdfStandard = z.enum(['PdfX4', 'PdfX1a', 'Pdf17'])
export type PdfStandard = z.infer<typeof PdfStandard>

export const ColorProfile = z.enum(['Fogra51', 'Fogra39', 'SwopV2', 'PreserveRgb'])
export type ColorProfile = z.infer<typeof ColorProfile>

/** How print artwork and vector cut contours are packaged into output file(s):
 *   - `CombinedPdf`: artwork + named `/Separation` spot colour / OCG cut layers in one PDF.
 *   - `SeparatePrintAndCut`: two matching-box PDFs, a clean print PDF and a vector cut PDF.
 *   - `PrintOnly`: no contour cut strokes (guillotine trim via TrimBox/BleedBox).
 *   - `CutOnly`: vector cut only (standalone cutters such as Summa GoSign).
 */
export const OutputPackaging = z.enum(['CombinedPdf', 'SeparatePrintAndCut', 'PrintOnly', 'CutOnly'])
export type OutputPackaging = z.infer<typeof OutputPackaging>

/** Semantic cutting action inside a design — each [[ProductionProfile]] maps it to RIP-specific spot & layer names. */
export const CutRole = z.enum(['ThruCut', 'KissCut', 'BackingCut', 'PerfCut', 'Crease'])
export type CutRole = z.infer<typeof CutRole>

/** Semantic special-ink separation, mapped like [[CutRole]]. */
export const SpecialInkRole = z.enum(['White', 'Varnish', 'Primer', 'Metallic'])
export type SpecialInkRole = z.infer<typeof SpecialInkRole>

/** Alternate CMYK preview colour (each channel 0..1) shown in PDF viewers and RIP job previews. */
export const CmykPreview = z.object({ c: z.number(), m: z.number(), y: z.number(), k: z.number() })
export type CmykPreview = z.infer<typeof CmykPreview>

/** How a semantic cut or special-ink role is emitted in PDF (`/Separation` spot colour + PDF OCG layer). */
export const SpotLayerSpec = z.object({
  spotColorName: z.string(),
  layerName: z.string(),
  previewCmyk: CmykPreview,
  strokeWidthPt: z.number().default(0.25),
  overprint: z.boolean().default(true),
  /** Inward choke in mm (e.g. 0.15 mm for white ink underprint so white never peeks past CMYK edges). */
  chokeMm: z.number().default(0),
})
export type SpotLayerSpec = z.infer<typeof SpotLayerSpec>

/** Press marks baked into the PDF (typically off for print-and-cut RIPs, which add optical marks themselves). */
const productionMarks = z.object({
  cropMarks: z.boolean().default(false),
  bleedMarks: z.boolean().default(false),
  registrationMarks: z.boolean().default(false),
  pageInfoSlug: z.boolean().default(false),
})
export type ProductionMarks = z.infer<typeof productionMarks>
const noMarks = productionMarks.parse({})
export const ProductionMarks = Object.assign(productionMarks, {
  make: (marks: Partial<ProductionMarks> = {}): ProductionMarks => ({ ...noMarks, ...marks }),
})

/** Code-defined manufacturing output profile targeting a specific press or print/cut RIP. */
export const ProductionProfile = z.object({
  id: ProductionProfileId,
  name: z.string(),
  description: z.string(),
  ripProvider: RipProvider,
  packaging: OutputPackaging,
  pdfStandard: PdfStandard,
  colorProfile: ColorProfile,
  cutMappings: enumDict(CutRole, SpotLayerSpec).default({}),
  specialInkMappings: enumDict(SpecialInkRole, SpotLayerSpec).default({}),
  marks: productionMarks.default(noMarks),
  supportsCutPaths: z.boolean().default(false),
})
export type ProductionProfile = z.infer<typeof ProductionProfile>

// ── Generated production outputs (backoffice only) ──────────────────────────

const productionFileRole = z.enum(['Combined', 'Print', 'Cut'])
export type ProductionFileRole = z.infer<typeof productionFileRole>
export const ProductionFileRole = Object.assign(productionFileRole, {
  /** `combined` / `print` / `cut`: the role in file names and storage keys. */
  fileSlug: (r: ProductionFileRole): string => r.toLowerCase(),
})

/** Private storage namespace of backoffice-only manufacturing PDFs (`production/<orderId>/<outputId>/<role>.pdf`).
 * Never served through the unauthenticated `/api/v1/blobs/` endpoint or any customer storefront route.
 */
export const ProductionArea = {
  Folder: 'production',
  contains: (key: BlobKey): boolean => key.split('/')[0]!.toLowerCase() === 'production',
  fileKey: (orderId: OrderId, outputId: ProductionOutputId, role: ProductionFileRole): Result<BlobKey, string> =>
    BlobKey.of(`production/${orderId}/${outputId}/${ProductionFileRole.fileSlug(role)}.pdf`),
}

export const ProductionFile = z.object({
  role: productionFileRole,
  fileName: NonEmptyString,
  blobKey: BlobKey,
  format: FileFormat,
  size: ByteSize,
  sha256: Sha256Digest,
})
export type ProductionFile = z.infer<typeof ProductionFile>

const productionOutputStatus = tagged(
  variant('Queued'),
  variant('Generating'),
  variant('Ready'),
  variant('Failed', { reason: z.string() }),
)
export type ProductionOutputStatus = z.infer<typeof productionOutputStatus>
export const ProductionOutputStatus = Object.assign(productionOutputStatus, {
  Queued: { _tag: 'Queued' } as ProductionOutputStatus,
  Generating: { _tag: 'Generating' } as ProductionOutputStatus,
  Ready: { _tag: 'Ready' } as ProductionOutputStatus,
  Failed: (reason: string): ProductionOutputStatus => ({ _tag: 'Failed', reason }),
})

/** One backoffice-only manufacturing export of a frozen `DesignSnapshot` for a [[ProductionProfile]]. */
export const ProductionOutput = z.object({
  id: ProductionOutputId,
  snapshotId: DesignSnapshotId,
  orderId: OrderId,
  lineIndex: z.int(),
  componentKey: ComponentKey,
  artworkId: ArtworkId,
  profileId: ProductionProfileId,
  profileName: z.string(),
  ripProvider: RipProvider,
  packaging: OutputPackaging,
  status: productionOutputStatus,
  files: z.array(ProductionFile).default([]),
  requestedBy: EmployeeId.optional(),
  createdAt: Instant,
  completedAt: Instant.optional(),
  includeWhiteUnderprint: z.boolean().default(false),
})
export type ProductionOutput = z.infer<typeof ProductionOutput>

/** Outcome of one background queue drain cycle. */
export type ProductionDispatchReport = { processed: number; ready: number; failed: number }
