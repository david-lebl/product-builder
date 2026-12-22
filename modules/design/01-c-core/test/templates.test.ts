import { CategoryId, type Language } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  AssetId,
  type CalendarSpec,
  DesignDocument,
  DesignFormat,
  DesignOps,
  DesignPresets,
  DesignTemplates,
  DesignValidation,
  type ImageAsset,
  PageLayouts,
  PagePolicy,
  Placement,
  Rect,
  type TemplateContext,
} from '../src/index.ts'

const ctx = (language: Language): TemplateContext => ({ language, year: 2027 })
const template = (key: string, context = ctx('En')) => DesignTemplates.instantiate(DesignTemplates.find(key)!, context)
const calendars = (doc: DesignDocument): CalendarSpec[] =>
  DesignDocument.allElements(doc).flatMap(e => (e.content._tag === 'Calendar' ? [e.content.spec] : []))

describe('templates', () => {
  it.each(DesignTemplates.all.map(t => [t.key, t] as const))('%s builds a valid document in both languages', (_, t) => {
    for (const language of ['En', 'Cs'] as const) {
      const doc = DesignTemplates.instantiate(t, ctx(language))
      expect(DesignValidation.validate(doc)).toEqual({ ok: true, value: doc })
      expect(PagePolicy.allows(doc.pagePolicy, doc.pages.length) || PagePolicy.isFixed(doc.pagePolicy)).toBe(true)
    }
  })

  it('wall calendar has a cover and 12 consecutive months', () => {
    const doc = template('wall-calendar-photo', { ...ctx('Cs'), startMonth: 11 })
    expect(doc.pages).toHaveLength(13)
    const specs = calendars(doc)
    expect(specs[0]).toMatchObject({ year: 2027, month: 11 })
    expect(specs[2]).toMatchObject({ year: 2028, month: 1 })
    expect(specs.every(s => s.holidays === 'Czech')).toBe(true)
  })

  it('templates adapt to the configured format and single-sided page count', () => {
    const format = DesignFormat.make(90, 50, { bleedMm: 2, safeMarginMm: 3 })
    const categoryId = CategoryId.unsafe('cat-business-cards')
    const doc = template('bc-classic', {
      ...ctx('En'),
      format,
      pageCount: 1,
      product: { kind: 'BusinessCard', categoryId },
    })
    expect(doc.format).toEqual(format)
    expect(doc.pages).toHaveLength(1)
    expect(PagePolicy.isFixed(doc.pagePolicy)).toBe(true)
    expect(doc.product.categoryId).toBe(categoryId)
    expect(DesignDocument.allElements(doc).every(e => e.frame.x < 90)).toBe(true)
  })

  it.each([
    ['cat-business-cards', 'BusinessCard'],
    ['cat-calendars', 'WallCalendar'],
    ['cat-roll-ups', 'Poster'],
    ['cat-stickers', 'Sticker'],
    ['cat-cups', 'Custom'],
  ])('category %s maps to product kind %s', (category, kind) => {
    expect(DesignPresets.kindForCategory(category)).toBe(kind)
  })
})

describe('operations', () => {
  const base = template('photobook-classic')
  const page1 = base.pages[0]!
  const elementsOf = (doc: DesignDocument, pageId = page1.id) => DesignDocument.page(doc, pageId)!.elements

  it('duplicate, move, reorder and delete keep ids unique', () => {
    const ids = page1.elements.slice(0, 2).map(e => e.id)
    const [dup, newIds] = DesignOps.duplicateElements(base, page1.id, ids)
    expect(newIds).toHaveLength(2)
    expect(DesignValidation.validate(dup).ok).toBe(true)
    const moved = DesignOps.moveElements(dup, page1.id, newIds, 5, -5)
    const back = DesignOps.reorder(moved, page1.id, newIds[0]!, 'ToBack')
    expect(elementsOf(back)[0]!.id).toBe(newIds[0])
    const removed = DesignOps.removeElements(back, page1.id, newIds)
    expect(elementsOf(removed)).toHaveLength(page1.elements.length)
  })

  it('photo book pages are added and removed in sheet pairs within the policy', () => {
    const added = DesignOps.addPages(base, page1.id)
    if (!added.ok) throw new Error(added.error)
    const [doc] = added.value
    expect(doc.pages).toHaveLength(base.pages.length + 2)
    const removed = DesignOps.removePage(doc, doc.pages[3]!.id)
    expect(removed.ok && removed.value.pages.length).toBe(base.pages.length)
    expect(DesignOps.removePage(base, page1.id).ok).toBe(false) // already at minimum
  })

  it('aligning a single element centres it on the trim box', () => {
    const el = page1.elements.at(-1)!
    const doc = DesignOps.align(base, page1.id, [el.id], 'CenterH')
    const { frame } = elementsOf(doc).find(e => e.id === el.id)!
    expect(Rect.centerX(Placement.bounds(frame))).toBeCloseTo(base.format.trimWidthMm / 2, 1)
  })

  it('layouts keep placed photos and calendar start re-targets all months', () => {
    const asset: ImageAsset = {
      id: AssetId.unsafe('img-1'),
      fileName: 'a.jpg',
      mimeType: 'image/jpeg',
      pixelWidth: 3000,
      pixelHeight: 2000,
      sizeBytes: 1000,
      storage: { _tag: 'DeviceOnly' },
    }
    const inner = base.pages[1]!
    const slot = DesignOps.firstEmptySlot(inner)!
    const placed = DesignOps.placeImage(DesignOps.addAsset(base, asset), inner.id, slot, asset.id)
    const grid = PageLayouts.apply(placed, inner.id, 'Grid4', 'En')
    const images = elementsOf(grid, inner.id).flatMap(e => (e.content._tag === 'Image' ? [e.content] : []))
    expect(images).toHaveLength(4)
    expect(images[0]!.asset).toBe(asset.id)
    expect(DesignValidation.validate(grid).ok).toBe(true)

    const months = calendars(DesignOps.setCalendarStart(template('desk-calendar'), 2028, 7))
    expect(months[0]).toMatchObject({ year: 2028, month: 7 })
    expect(months.at(-1)).toMatchObject({ year: 2029, month: 6 })
  })

  it('locked elements stay where they are', () => {
    const el = page1.elements[0]!
    const locked = DesignOps.updateElement(base, page1.id, el.id, e => ({ ...e, locked: true }))
    expect(DesignOps.removeElements(locked, page1.id, [el.id])).toEqual(locked)
    expect(DesignOps.moveElements(locked, page1.id, [el.id], 5, 5)).toEqual(locked)
  })
})
