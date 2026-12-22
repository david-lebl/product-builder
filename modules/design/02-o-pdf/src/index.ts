import { type PdfRenderer, StubPdfRenderer } from '@mpb/design-core'

/** The manufacturing PDF renderer used by the servers. For now the stub (valid PDFs describing the job); a real engine
 * (browser HTML → PDF of `DesignSvg` pages, CMYK/ICC conversion, `/Separation` cut & white layers from `CutGeometry`)
 * plugs in here without touching the core.
 */
export const createPdfRenderer = (): PdfRenderer => StubPdfRenderer
