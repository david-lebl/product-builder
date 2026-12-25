import { type AsyncResult, NonEmptyString, ok } from '@mpb/shared'
import { Units } from './geometry.ts'
import type { AssetId } from './ids.ts'
import { type CutRole, type OutputPackaging, ProductionFileRole, type ProductionProfile } from './production.ts'
import type { DesignAssetRecord, DesignSnapshot } from './project.ts'

export type RenderProductionPdfRequest = {
  snapshot: DesignSnapshot
  profile: ProductionProfile
  /** The uploaded photo originals the document uses. */
  assets: Record<AssetId, DesignAssetRecord>
  includeWhiteUnderprint: boolean
}

export type RenderedPdfFile = { role: ProductionFileRole; fileName: NonEmptyString; bytes: Uint8Array<ArrayBuffer> }

/** Outbound port generating manufacturing PDFs from a frozen `DesignSnapshot` and a [[ProductionProfile]]; fails with a
 * reason shown to the staff.
 */
export type PdfRenderer = {
  render(req: RenderProductionPdfRequest): AsyncResult<RenderedPdfFile[], string>
}

const printable = (raw: string): string => raw.replace(/[^\x20-\x7e]|[()\\]/g, ' ')

const slug = (raw: string): string => {
  const s = raw
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9._-]+/g, '-')
    .replace(/^-/, '')
    .replace(/-$/, '')
  return s ? s.slice(0, 48) : 'design'
}

type PageBoxes = { width: number; height: number; trim: readonly [number, number, number, number] }

/** A minimal PDF 1.4 (ASCII only, so character offsets are byte offsets) with `lines` of text on each page. */
const minimalPdf = (title: string, pages: readonly string[][], boxes: PageBoxes): Uint8Array<ArrayBuffer> => {
  const media = `[0 0 ${boxes.width.toFixed(2)} ${boxes.height.toFixed(2)}]`
  const trim = `[${boxes.trim.map(v => v.toFixed(2)).join(' ')}]`
  const pageId = (i: number) => 4 + 2 * i
  const objects = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    `<< /Type /Pages /Kids [${pages.map((_, i) => `${pageId(i)} 0 R`).join(' ')}] /Count ${pages.length} >>`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
    ...pages.flatMap((lines, i) => {
      const stream = lines
        .map((line, n) => {
          const y = Math.max(18, boxes.height - 28 - n * 14)
          return `BT /F1 9 Tf 18 ${y.toFixed(2)} Td (${printable(line)}) Tj ET`
        })
        .join('\n')
      return [
        `<< /Type /Page /Parent 2 0 R /MediaBox ${media} /BleedBox ${media} /TrimBox ${trim} /Resources << /Font << /F1 3 0 R >> >> /Contents ${pageId(i) + 1} 0 R >>`,
        `<< /Length ${stream.length} >>\nstream\n${stream}\nendstream`,
      ]
    }),
  ]
  let pdf = `%PDF-1.4\n% PrintCraft Stub Manufacturing PDF (${printable(title)})\n`
  const offsets = objects.map((content, i) => {
    const offset = pdf.length
    pdf += `${i + 1} 0 obj\n${content}\nendobj\n`
    return offset
  })
  const xref = pdf.length
  pdf += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`
  pdf += offsets.map(o => `${String(o).padStart(10, '0')} 00000 n \n`).join('')
  pdf += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`
  return new TextEncoder().encode(pdf)
}

const rolesOf: Record<OutputPackaging, readonly ProductionFileRole[]> = {
  CombinedPdf: ['Combined'],
  SeparatePrintAndCut: ['Print', 'Cut'],
  PrintOnly: ['Print'],
  CutOnly: ['Cut'],
}

/** Stand-in renderer: valid PDFs with the design's page count and page boxes whose pages only describe the job, so the
 * whole order → queue → download flow works without a rendering engine.
 */
export const StubPdfRenderer: PdfRenderer = {
  render: async ({ snapshot, profile, assets, includeWhiteUnderprint }) => {
    const { format, pages } = snapshot.document
    const cutLine = () => {
      if (!format.cut) return 'Cut: none'
      const role: CutRole = format.cut.kind
      const spot = profile.cutMappings[role]
      return `Cut: ${format.cut.kind} -> ${spot ? `${spot.spotColorName}/${spot.layerName}` : 'none'}`
    }
    const jobLines = [
      `Snapshot: ${snapshot.id} (design ${snapshot.designId} r${snapshot.sourceRevision})`,
      `Order: ${snapshot.orderId} line ${snapshot.lineIndex + 1} (${snapshot.componentKey})`,
      `Profile: ${profile.name} [${profile.ripProvider}]`,
      `Trim: ${format.trimWidthMm.toFixed(1)}x${format.trimHeightMm.toFixed(1)} mm, Bleed: ${format.bleedMm.toFixed(1)} mm, Pages: ${pages.length}`,
      `Assets: ${Object.keys(assets).length}, White underprint: ${includeWhiteUnderprint}`,
      cutLine(),
    ]
    const bleed = Units.mmToPt(format.bleedMm)
    const trimWidth = Units.mmToPt(format.trimWidthMm)
    const trimHeight = Units.mmToPt(format.trimHeightMm)
    const boxes: PageBoxes = {
      // PDF viewers refuse tiny pages: at least one inch.
      width: Math.max(72, trimWidth + 2 * bleed),
      height: Math.max(72, trimHeight + 2 * bleed),
      trim: [bleed, bleed, bleed + trimWidth, bleed + trimHeight],
    }
    const base = `${snapshot.orderId}-${slug(snapshot.name)}-${profile.id}`
    const roles = rolesOf[profile.packaging]
    return ok(
      roles.map(role => {
        const name = ProductionFileRole.fileSlug(role)
        const content = pages.map((_, i) => [
          `Role: ${name.toUpperCase()}, page ${i + 1} of ${pages.length}`,
          ...jobLines,
        ])
        return {
          role,
          fileName: NonEmptyString.unsafe(`${base}${roles.length === 1 ? '' : `-${name}`}.pdf`),
          bytes: minimalPdf(`${profile.name} (${name})`, content, boxes),
        }
      }),
    )
  },
}
