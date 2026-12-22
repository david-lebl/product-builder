import {
  ComponentKey,
  type Decimal,
  Decimals,
  Dimension2D,
  dec,
  err,
  Grams,
  type NonNegativeMm,
  ok,
  PositiveMm,
  type Quantity,
  type Result,
  SquareMeters,
} from '@mpb/shared'
import type {
  ComponentGeometry,
  ComponentWeight,
  ConfiguredComponent,
  ImpositionResult,
  WeightSummary,
} from './configuration.ts'
import type { CatalogError } from './errors.ts'
import type { Material, MediaFormat } from './materials.ts'
import { FoldType, ProductDimensions, type ProductSpecs } from './specs.ts'

/** Flat vs finished size, units per product, best sheet/roll imposition and weight: computed ONCE per configured
 * product and shared by pricing, weight and manufacturing.
 */
export function resolveComponentGeometry(
  key: ComponentKey,
  material: Material,
  printable: boolean,
  specs: ProductSpecs,
): Result<ComponentGeometry, CatalogError> {
  const flatSize = deriveFlatSize(key, printable, specs)
  const unitsPerProduct = deriveUnitsPerProduct(key, printable, specs)
  const totalFlatUnits = unitsPerProduct * specs.quantity
  const imposition = computeImposition(key, material, flatSize, totalFlatUnits, specs.bleed)
  if (!imposition.ok) return imposition
  return ok({
    finishedSize: ProductDimensions.finishedBoundingBox(specs.dimensions),
    flatSize,
    unitsPerProduct,
    totalFlatUnits,
    areaPerUnitSqM: Dimension2D.areaSqM(flatSize),
    perimeterPerUnitM: Dimension2D.perimeterMeters(flatSize),
    imposition: imposition.value,
  })
}

/** The unfolded flat sheet: folded products unfold along `FoldType.panelLayout` (tri-fold DL 99×210 → 297×210),
 * saddle-stitched cover and body sheets are spreads of two pages, non-printable blanks keep their bounding box.
 */
function deriveFlatSize(key: ComponentKey, printable: boolean, specs: ProductSpecs): Dimension2D {
  const base = ProductDimensions.finishedBoundingBox(specs.dimensions)
  const unfolded = (columns: number, rows: number): Dimension2D => ({
    width: PositiveMm.unsafe(base.width.times(columns)),
    height: PositiveMm.unsafe(base.height.times(rows)),
  })
  if (!printable) return base
  if (specs.dimensions._tag === 'Folded2D') return unfolded(...FoldType.panelLayout(specs.dimensions.foldType))
  const isSpread = specs.binding?.method === 'SaddleStitch' && (key === ComponentKey.Cover || key === ComponentKey.Body)
  return isSpread ? unfolded(2, 1) : base
}

/** How many flat sheets of this component one finished product needs (more than 1 only for the body of a bound one). */
function deriveUnitsPerProduct(key: ComponentKey, printable: boolean, { binding }: ProductSpecs): number {
  if (!printable || key !== ComponentKey.Body || !binding) return 1
  const { method, totalPages, selfCover } = binding
  const coverPages = selfCover ? 0 : method === 'SpiralBinding' || method === 'WireOBinding' ? 2 : 4
  const pagesPerSheet = method === 'SaddleStitch' ? 4 : 2
  return Math.max(1, Math.ceil(Math.max(0, totalPages - coverPages) / pagesPerSheet))
}

type Sheet = Extract<MediaFormat, { _tag: 'SheetStock' }>
type Roll = Extract<MediaFormat, { _tag: 'RollStock' }>
type SheetImposition = Extract<ImpositionResult, { _tag: 'SheetImposition' }>
type RollImposition = Extract<ImpositionResult, { _tag: 'RollImposition' }>

/** Picks the material's best stock format: fewest press sheets (then least waste), or the shortest roll length. */
function computeImposition(
  key: ComponentKey,
  material: Material,
  flatSize: Dimension2D,
  totalFlatUnits: number,
  bleed: NonNegativeMm | undefined,
): Result<ImpositionResult, CatalogError> {
  const tooLarge = (): Result<ImpositionResult, CatalogError> =>
    err({ _tag: 'FlatSizeExceedsAllStockFormats', key, materialId: material.id, flatSize })

  const sheets = material.stockFormats.filter(f => f._tag === 'SheetStock')
  if (sheets.length > 0) {
    const [best] = sheets
      .flatMap(sheet => imposeOnSheet(sheet, flatSize, totalFlatUnits, bleed) ?? [])
      .sort((a, b) => a.sheetsNeeded - b.sheetsNeeded || a.wasteRatio.cmp(b.wasteRatio))
    return best ? ok(best) : tooLarge()
  }
  const rolls = material.stockFormats.filter(f => f._tag === 'RollStock')
  if (rolls.length > 0) {
    const [best] = rolls
      .flatMap(roll => imposeOnRoll(roll, flatSize, totalFlatUnits) ?? [])
      .sort((a, b) => a.linearMetersUsed.cmp(b.linearMetersUsed))
    return best ? ok(best) : tooLarge()
  }
  return ok({ _tag: 'DiscreteUnit', totalUnits: totalFlatUnits })
}

function imposeOnSheet(
  sheet: Sheet,
  flatSize: Dimension2D,
  totalFlatUnits: number,
  bleed: NonNegativeMm = sheet.defaultBleed,
): SheetImposition | undefined {
  const piecesPerSheet = nestOnSheet(sheet.sheetSize, flatSize, bleed, sheet.defaultGutter)
  if (piecesPerSheet === 0) return undefined
  const usedArea = Dimension2D.areaSqM(flatSize).times(piecesPerSheet)
  const waste = dec(1).minus(usedArea.dividedBy(Dimension2D.areaSqM(sheet.sheetSize)))
  return {
    _tag: 'SheetImposition',
    stockFormatId: sheet.formatId,
    sheetSize: sheet.sheetSize,
    piecesPerSheet,
    sheetsNeeded: Math.ceil(totalFlatUnits / piecesPerSheet),
    guillotineCutsPerSheet: piecesPerSheet - 1,
    wasteRatio: Decimals.round(Decimals.max(waste, Decimals.zero), 4),
  }
}

/** How many times `length` fits into `available`. */
const fitCount = (available: Decimal, length: Decimal): number => Decimals.floor(available.dividedBy(length)).toNumber()

/** Pieces per sheet in the better of both orientations. */
function nestOnSheet(sheet: Dimension2D, item: Dimension2D, bleed: Decimal, gutter: Decimal): number {
  const width = item.width.plus(bleed.times(2)).plus(gutter)
  const height = item.height.plus(bleed.times(2)).plus(gutter)
  const sheetWidth = sheet.width.plus(gutter)
  const sheetHeight = sheet.height.plus(gutter)
  return Math.max(
    fitCount(sheetWidth, width) * fitCount(sheetHeight, height),
    fitCount(sheetWidth, height) * fitCount(sheetHeight, width),
  )
}

function imposeOnRoll(roll: Roll, flatSize: Dimension2D, totalFlatUnits: number): RollImposition | undefined {
  const upright = { across: fitCount(roll.printableWidth, flatSize.width), stepMm: flatSize.height }
  const turned = { across: fitCount(roll.printableWidth, flatSize.height), stepMm: flatSize.width }
  const { across, stepMm } = upright.across >= turned.across ? upright : turned
  if (across === 0) return undefined
  const rows = Math.ceil(totalFlatUnits / across)
  return {
    _tag: 'RollImposition',
    stockFormatId: roll.formatId,
    rollWidth: roll.rollWidth,
    piecesAcrossRoll: across,
    linearMetersUsed: Decimals.round(stepMm.times(rows).dividedBy(1000), 3),
    totalAreaSqM: SquareMeters.mul(Dimension2D.areaSqM(flatSize), totalFlatUnits),
  }
}

/** Weight per product and in total; `undefined` when any material has no known weight. */
export function computeWeight(
  components: readonly ConfiguredComponent[],
  quantity: Quantity,
): WeightSummary | undefined {
  const weights: ComponentWeight[] = []
  for (const component of components) {
    const unit = unitWeight(component)
    if (!unit) return undefined
    const weightPerProduct = Grams.unsafe(Decimals.round(unit.times(component.geometry.unitsPerProduct), 2))
    weights.push({ key: component.key, weightPerProduct, totalWeight: Grams.mul(weightPerProduct, quantity) })
  }
  if (weights.length === 0) return undefined
  const weightPerProduct = weights.reduce((sum, w) => Grams.add(sum, w.weightPerProduct), Grams.zero)
  return { components: weights, weightPerProduct, totalWeight: Grams.mul(weightPerProduct, quantity) }
}

/** Grams of one flat unit. */
function unitWeight({ material: { weight }, geometry }: ConfiguredComponent): Decimal | undefined {
  switch (weight._tag) {
    case 'Grammage':
      return geometry.areaPerUnitSqM.times(weight.weight)
    case 'Thickness':
      return weight.densityGsm === undefined ? undefined : geometry.areaPerUnitSqM.times(weight.densityGsm)
    case 'UnitWeight':
      return weight.grams
  }
}
