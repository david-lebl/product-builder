import { absurd, type Language } from '@mpb/shared'
import { DesignIds } from './design-ops.ts'
import { DesignDocument } from './document.ts'
import { DesignElement, ElementContent, TextStyle } from './elements.ts'
import type { DesignFormat } from './format.ts'
import { Placement, Units } from './geometry.ts'
import type { PageId } from './ids.ts'

/** Ready-made photo arrangements that can be applied to any page ("Layouts" panel). */
const layouts = ['FullBleed', 'Framed', 'TwoColumns', 'TwoRows', 'Grid4', 'PhotoWithCaption'] as const
export type PageLayout = (typeof layouts)[number]
export const PageLayout = { values: layouts as readonly PageLayout[] }

/** Photo-slot frames of a layout for the given format (mm). */
function slots(layout: PageLayout, format: DesignFormat): Placement[] {
  const { trimWidthMm: w, trimHeightMm: h, bleedMm: b, safeMarginMm: m } = format
  const gap = Math.max(2, Math.min(w, h) * 0.025)
  const innerW = w - 2 * m
  const innerH = h - 2 * m
  const colW = (innerW - gap) / 2
  const rowH = (innerH - gap) / 2
  switch (layout) {
    case 'FullBleed':
      return [Placement.make(0 - b, 0 - b, w + 2 * b, h + 2 * b)]
    case 'Framed':
      return [Placement.make(m, m, innerW, innerH)]
    case 'TwoColumns':
      return [Placement.make(m, m, colW, innerH), Placement.make(m + colW + gap, m, colW, innerH)]
    case 'TwoRows':
      return [Placement.make(m, m, innerW, rowH), Placement.make(m, m + rowH + gap, innerW, rowH)]
    case 'Grid4':
      return [0, 1].flatMap(r =>
        [0, 1].map(c => Placement.make(m + c * (colW + gap), m + r * (rowH + gap), colW, rowH)),
      )
    case 'PhotoWithCaption':
      return [Placement.make(m, m, innerW, innerH * 0.78)]
    default:
      return absurd(layout)
  }
}

/** Caption frame for layouts that include one. */
function caption(layout: PageLayout, format: DesignFormat): Placement | undefined {
  if (layout !== 'PhotoWithCaption') return undefined
  const m = format.safeMarginMm
  const innerH = format.trimHeightMm - 2 * m
  return Placement.make(m, m + innerH * 0.82, format.trimWidthMm - 2 * m, innerH * 0.16)
}

/** Replaces the page's photo slots with the layout, keeping placed photos (in order) and all other elements. */
function apply(doc: DesignDocument, pageId: PageId, layout: PageLayout, language: Language): DesignDocument {
  const page = DesignDocument.page(doc, pageId)
  if (!page) return doc
  const isSlot = (e: DesignElement) => e.content._tag === 'Image' && !e.locked
  const photos = page.elements.flatMap(e =>
    isSlot(e) && e.content._tag === 'Image' && e.content.asset ? [e.content.asset] : [],
  )
  const others = page.elements.filter(e => !isSlot(e))
  const withElements = (elements: DesignElement[]): DesignDocument => ({
    ...doc,
    pages: doc.pages.map(p => (p.id === pageId ? { ...p, elements } : p)),
  })
  const frames = slots(layout, doc.format)
  const ids = DesignIds.freshElementIds(withElements(others), frames.length + 1, 'slot')
  const elements = [
    ...frames.map((frame, i) => DesignElement.make(ids[i]!, frame, ElementContent.Image(photos[i]))),
    ...others,
  ]
  const captionFrame = others.some(DesignElement.isText) ? undefined : caption(layout, doc.format)
  if (captionFrame) {
    const style = TextStyle.make({
      fontKey: 'lora',
      sizePt: Math.max(8, Units.mmToPt(captionFrame.height * 0.32)),
      italic: true,
      align: 'Center',
      verticalAlign: 'Middle',
    })
    const text = language === 'Cs' ? 'Popisek fotografie' : 'Photo caption'
    elements.push(DesignElement.make(ids.at(-1)!, captionFrame, ElementContent.Text(text, style)))
  }
  return withElements(elements)
}

export const PageLayouts = { slots, caption, apply }
