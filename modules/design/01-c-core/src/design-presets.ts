import { absurd, LocalizedString } from '@mpb/shared'
import type { DesignProductKind } from './document.ts'
import { CutShape, CutSpec, DesignFormat, PagePolicy } from './format.ts'

/** Default physical formats & page policies per product kind (overridden by the configured product). */

export function format(kind: DesignProductKind): DesignFormat {
  switch (kind) {
    case 'BusinessCard':
      return DesignFormat.make(85, 55)
    case 'Flyer':
      return DesignFormat.make(148, 210, { safeMarginMm: 6 })
    case 'Poster':
      return DesignFormat.make(297, 420, { safeMarginMm: 10 })
    case 'Postcard':
      return DesignFormat.make(148, 105, { safeMarginMm: 5 })
    case 'WallCalendar':
      return DesignFormat.make(210, 297, { safeMarginMm: 8, binding: { edge: 'Top', depthMm: 10 } })
    case 'DeskCalendar':
      return DesignFormat.make(210, 148, { safeMarginMm: 6, binding: { edge: 'Top', depthMm: 9 } })
    case 'PhotoBook':
      return DesignFormat.make(210, 210, { safeMarginMm: 8 })
    case 'Sticker':
      return DesignFormat.make(80, 80, {
        bleedMm: 2,
        safeMarginMm: 3,
        cut: CutSpec.make({ shape: CutShape.Ellipse }),
      })
    case 'Custom':
      return DesignFormat.make(210, 297, { safeMarginMm: 5 })
    default:
      return absurd(kind)
  }
}

const policies: Record<DesignProductKind, PagePolicy> = {
  BusinessCard: PagePolicy.make(1, 2),
  Flyer: PagePolicy.make(1, 2),
  Poster: PagePolicy.make(1, 1),
  Postcard: PagePolicy.make(2, 2),
  WallCalendar: PagePolicy.make(13, 13),
  DeskCalendar: PagePolicy.make(13, 13),
  PhotoBook: PagePolicy.make(12, 60, 2),
  Sticker: PagePolicy.make(1, 1),
  Custom: PagePolicy.make(1, 100),
}
export const pagePolicy = (kind: DesignProductKind): PagePolicy => policies[kind]

/** Category id keywords, first match wins. */
const keywords: readonly [DesignProductKind, readonly string[]][] = [
  ['BusinessCard', ['business-card']],
  ['WallCalendar', ['calendar']],
  ['Postcard', ['postcard']],
  ['Flyer', ['flyer']],
  ['Poster', ['poster', 'banner', 'roll-up']],
  ['PhotoBook', ['booklet', 'photobook', 'photo-book']],
  ['Sticker', ['sticker', 'label']],
]

/** Maps a storefront category to the editor product kind; unknown multi-page products edit like a photo book. */
export function kindForCategory(categoryId: string, pageCount?: number): DesignProductKind {
  const id = categoryId.toLowerCase()
  const match = keywords.find(([, words]) => words.some(w => id.includes(w)))
  return match?.[0] ?? ((pageCount ?? 0) > 2 ? 'PhotoBook' : 'Custom')
}

const labels: Record<DesignProductKind, LocalizedString> = {
  BusinessCard: LocalizedString.make('Business card', 'Vizitka'),
  Flyer: LocalizedString.make('Flyer', 'Leták'),
  Poster: LocalizedString.make('Poster', 'Plakát'),
  Postcard: LocalizedString.make('Postcard', 'Pohlednice'),
  WallCalendar: LocalizedString.make('Wall calendar', 'Nástěnný kalendář'),
  DeskCalendar: LocalizedString.make('Desk calendar', 'Stolní kalendář'),
  PhotoBook: LocalizedString.make('Photo book', 'Fotokniha'),
  Sticker: LocalizedString.make('Sticker', 'Samolepka'),
  Custom: LocalizedString.make('Custom design', 'Vlastní návrh'),
}
export const kindLabel = (kind: DesignProductKind): LocalizedString => labels[kind]
