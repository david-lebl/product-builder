import type {
  ComponentSnapshot,
  FinishSnapshot,
  FinishSnapshotParams,
  FinishSnapshotSide,
  ProductSnapshot,
  ProductSpecSnapshot,
  ProductSpecSnapshotBinding,
  ProductSpecSnapshotDeliveryFormat,
  ProductSpecSnapshotDimensions,
  ProductSpecSnapshotFoldType,
  ProductSpecSnapshotOrientation,
} from '@mpb/ordering-core'
import { absurd, type Language, LocalizedString } from '@mpb/shared'
import {
  bindingMethodLabel,
  deliveryFormatLabel,
  finishSideLabel,
  foilColorLabel,
  foldTypeLabel,
} from './domain-labels.ts'
import { formatDimension } from './formatting.ts'

const text = (lang: Language, en: string, cs: string): string => (lang === 'Cs' ? cs : en)

const orientationLabel = (o: ProductSpecSnapshotOrientation, lang: Language): string =>
  o === 'Portrait' ? text(lang, 'Portrait', 'Na výšku') : text(lang, 'Landscape', 'Na šířku')

const foldLabel = (fold: ProductSpecSnapshotFoldType, lang: Language): string => foldTypeLabel(fold, lang)

const bindingLabel = (b: ProductSpecSnapshotBinding, lang: Language): string => {
  const pages = text(lang, `${b.totalPages} pp.`, `${b.totalPages} stran`)
  const selfCover = b.selfCover ? text(lang, ' · self-cover', ' · obálka ze stejného papíru') : ''
  return `${bindingMethodLabel(b.method, lang)} · ${pages}${selfCover}`
}

const deliveryLabel = (format: ProductSpecSnapshotDeliveryFormat, lang: Language): string => {
  const base = deliveryFormatLabel(format, lang)
  if (format._tag !== 'RollLabels') return base
  return `${base}, ${text(lang, 'unwind', 'odvin')} ${format.unwindDirection}`
}

function dimensionsLabel(d: ProductSpecSnapshotDimensions, lang: Language): string {
  switch (d._tag) {
    case 'Flat2D':
      return formatDimension(d.size)
    case 'Folded2D':
      return `${formatDimension(d.finishedSize)} · ${foldLabel(d.foldType, lang)}`
    case 'Box3D': {
      const base = `${d.box.length} × ${d.box.width} × ${d.box.height} mm`
      const blank = d.customBlankSize
      return blank ? `${base} (${text(lang, 'blank', 'výsek')} ${formatDimension(blank)})` : base
    }
    case 'Circular':
      return `⌀ ${d.diameter} mm`
    case 'PrintArea': {
      const base = `${text(lang, 'Print area', 'Tisková plocha')} ${formatDimension(d.area)}`
      return d.variantLabel === undefined ? base : `${base} · ${d.variantLabel}`
    }
    default:
      return absurd(d)
  }
}

/** Ordered (label, value) rows describing the physical spec. */
function specRows(specs: ProductSpecSnapshot, lang: Language): (readonly [label: string, value: string])[] {
  const { orientation, binding } = specs
  return [
    [text(lang, 'Format', 'Formát'), dimensionsLabel(specs.dimensions, lang)] as const,
    orientation && ([text(lang, 'Orientation', 'Orientace'), orientationLabel(orientation, lang)] as const),
    [text(lang, 'Bleed', 'Spadávka'), `${specs.bleed} mm`] as const,
    binding && ([text(lang, 'Binding', 'Vazba'), bindingLabel(binding, lang)] as const),
    [text(lang, 'Delivery', 'Dodání'), deliveryLabel(specs.deliveryFormat, lang)] as const,
  ].filter(row => row !== undefined)
}

/** One-line spec summary for compact places (cart drawer, My orders). Skips the format, which is shown elsewhere. */
const compactSummary = (specs: ProductSpecSnapshot, lang: Language): string =>
  [
    specs.orientation && orientationLabel(specs.orientation, lang),
    `${text(lang, 'bleed', 'spadávka')} ${specs.bleed} mm`,
    specs.binding && bindingLabel(specs.binding, lang),
    specs.deliveryFormat._tag !== 'CutSingles' && deliveryLabel(specs.deliveryFormat, lang),
  ]
    .filter(Boolean)
    .join(' · ')

const sideLabel = (side: FinishSnapshotSide, lang: Language): string => finishSideLabel(side, lang)

function paramsLabel(p: FinishSnapshotParams, lang: Language): string {
  switch (p._tag) {
    case 'RoundCorners':
      return `${p.cornerCount} ${text(lang, 'corners', 'rohy')}, r ${p.radiusMm} mm`
    case 'FoilStamping':
      return foilColorLabel(p.color, lang)
    case 'Grommets':
      return `${text(lang, 'every', 'rozteč')} ${p.spacingMm} mm`
    case 'Perforation':
      return `${text(lang, 'pitch', 'rozteč')} ${p.pitchMm} mm`
    case 'LinearLength':
      return `${p.lengthMeters} m`
    case 'Scoring':
      return `${p.creaseCount} ${text(lang, 'creases', 'bigů')}`
    default:
      return absurd(p)
  }
}

/** "Matte Lamination (Both sides)", "Rounded Corners (4 corners, r 3 mm)". */
const finishLabel = (f: FinishSnapshot, lang: Language): string => {
  const details = [f.side && sideLabel(f.side, lang), f.params && paramsLabel(f.params, lang)].filter(Boolean)
  const name = LocalizedString.text(f.name, lang)
  return details.length > 0 ? `${name} (${details.join(', ')})` : name
}

/** Localized, human-readable rendering of the product configuration frozen on a cart / order line
 * (`ProductSpecSnapshot`, `FinishSnapshot`). Reuses the catalog enum labels, so the cart, My orders and the backoffice
 * describe a line with the same words the configurator used.
 */
export const LineSpecFormat = {
  orientationLabel,
  foldLabel,
  bindingLabel,
  deliveryLabel,
  dimensionsLabel,
  specRows,
  compactSummary,
  sideLabel,
  paramsLabel,
  finishLabel,
  componentFinishes: (c: ComponentSnapshot, lang: Language): string[] => c.finishes.map(f => finishLabel(f, lang)),
  /** Compact spec + finishes line for a cart / order line. */
  lineSummary: (product: ProductSnapshot, lang: Language): string => {
    const finishes = product.components.flatMap(c => c.finishes.map(f => finishLabel(f, lang)))
    return [compactSummary(product.specs, lang), ...new Set(finishes)].join(' · ')
  },
}
