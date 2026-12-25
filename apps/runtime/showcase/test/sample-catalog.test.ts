import {
  BindingMethod,
  type CatalogError,
  type ComponentSelection,
  ConfigurationId,
  type ConfigurationResult,
  type FinishParams,
  type FinishSelection,
  FoldType,
  InkConfiguration,
  type ProductDimensions,
  ProductSpecs,
} from '@mpb/catalog-core'
import { createMemoryCatalogService } from '@mpb/catalog-memory'
import { SampleCatalog as C, SampleRules } from '@mpb/seed'
import {
  type AsyncResult,
  type CategoryId,
  ComponentKey,
  Dimension2D,
  dec,
  type FinishId,
  type MaterialId,
  PositiveMm,
  type PrintingMethodId,
  Quantity,
  Result,
} from '@mpb/shared'
import { describe, expect, it } from 'vitest'

const catalog = createMemoryCatalogService(C.catalog, SampleRules.ruleset)

const configure = (
  categoryId: CategoryId,
  components: ComponentSelection[],
  specs: ProductSpecs,
): AsyncResult<ConfigurationResult, CatalogError> =>
  catalog.configure({ configurationId: ConfigurationId.unsafe('cfg-test'), categoryId, components, specs })

const configured = async (...args: Parameters<typeof configure>) => Result.orThrow(await configure(...args))

/** Ids of all rules the configuration broke; empty when it is valid. */
const violations = async (...args: Parameters<typeof configure>): Promise<string[]> => {
  const idsOf = (e: CatalogError): string[] => {
    switch (e._tag) {
      case 'RuleViolation':
        return [e.ruleId]
      case 'ConfigurationValidationFailed':
        return e.errors.flatMap(idsOf)
      default:
        return []
    }
  }
  const r = await configure(...args)
  expect(r.ok).toBe(false)
  return r.ok ? [] : idsOf(r.error)
}

const part = (
  key: ComponentKey,
  materialId: MaterialId,
  printingMethodId: PrintingMethodId,
  inkConfiguration: InkConfiguration = InkConfiguration.cmyk4_0,
  finishes: FinishSelection[] = [],
): ComponentSelection => ({ key, materialId, printingMethodId, inkConfiguration, finishes })

const single = (
  materialId: MaterialId,
  printingMethodId: PrintingMethodId,
  { ink, finishes }: { ink?: InkConfiguration; finishes?: FinishSelection[] } = {},
) => [part(ComponentKey.Main, materialId, printingMethodId, ink, finishes)]

const fin = (finishId: FinishId, params?: FinishParams): FinishSelection => ({ finishId, params })

const specs = (dimensions: ProductDimensions, quantity: number, more: Partial<ProductSpecs> = {}): ProductSpecs => ({
  ...ProductSpecs.pick({ versionCount: true, deliveryFormat: true }).parse({}),
  dimensions,
  quantity: Quantity.unsafe(quantity),
  ...more,
})
const flat = (width: number, height: number): ProductDimensions => ({
  _tag: 'Flat2D',
  size: Dimension2D.unsafeMm(width, height),
})

describe('Sample catalog validation', () => {
  it('all presets across all 15 categories configure cleanly with valid imposition and weight', async () => {
    const published = await catalog.getCatalog()
    expect(Object.keys(published.materials)).toHaveLength(50)
    expect(Object.keys(published.printingMethods)).toHaveLength(9)
    expect(Object.keys(published.finishes)).toHaveLength(29)
    expect(Object.keys(published.categories)).toHaveLength(15)
    expect(Object.keys(published.showcases)).toHaveLength(15)
    let presets = 0
    for (const category of Object.values(published.categories))
      for (const preset of category.presets) {
        const { product } = await configured(category.id, preset.components, preset.defaultSpecs)
        expect(product.weight?.totalWeight.gt(0), preset.id).toBe(true)
        presets++
      }
    expect(presets).toBeGreaterThanOrEqual(20)
  })

  it('material and finish compatibility rules block invalid combinations', async () => {
    const card = specs(flat(85, 55), 100)
    const flyer = specs({ _tag: 'Flat2D', size: Dimension2D.A5 }, 250, { orientation: 'Portrait' })
    const cardWith = (material: MaterialId, ...finishes: FinishSelection[]) =>
      [C.businessCardsId, single(material, C.digitalId, { finishes }), card] as const
    const flyerWith = (material: MaterialId, method: PrintingMethodId, ...finishes: FinishSelection[]) =>
      [C.flyersId, single(material, method, { finishes }), flyer] as const
    const finishCount = (r: ConfigurationResult) => r.product.components[0]?.finishes.length

    expect(await violations(...cardWith(C.kraftId, fin(C.uvCoatingId)))).toContain('rule-textured-no-uv')
    expect(await violations(...flyerWith(C.coatedGlossy130gsmId, C.digitalId, fin(C.matteLaminationId)))).toContain(
      'rule-lamination-min-weight',
    )
    expect(
      finishCount(await configured(...flyerWith(C.coatedMatte250gsmId, C.digitalId, fin(C.matteLaminationId)))),
    ).toBe(1)
    expect(
      await violations(...cardWith(C.coated300gsmId, fin(C.matteLaminationId), fin(C.glossLaminationId))),
    ).toContain('rule-matte-gloss-lam-exclusive')
    expect(await violations(...cardWith(C.coated300gsmId, fin(C.varnishId)))).toContain(
      'rule-spot-varnish-requires-lamination',
    )
    expect(
      finishCount(await configured(...cardWith(C.coated300gsmId, fin(C.matteLaminationId), fin(C.varnishId)))),
    ).toBe(2)
    expect(await violations(...flyerWith(C.coatedGlossy130gsmId, C.digitalId, fin(C.aqueousCoatingId)))).toContain(
      'rule-aqueous-requires-offset',
    )
    expect(
      finishCount(await configured(...flyerWith(C.coatedGlossy130gsmId, C.offsetId, fin(C.aqueousCoatingId)))),
    ).toBe(1)
    expect(
      await violations(...cardWith(C.kraftId, fin(C.foilStampingId, { _tag: 'FoilStamping', color: 'Gold' }))),
    ).toContain('rule-foil-requires-smooth')
  })

  it('brochure Folded2D unfolds to A4, nests 2-up on SRA3 and advises scoring from 170 g/m²', async () => {
    const brochure = specs({ _tag: 'Folded2D', finishedSize: Dimension2D.DL, foldType: FoldType.enum.Tri }, 200)
    const scoredTimes = (creaseCount?: number) =>
      single(C.coatedMatte200gsmId, C.digitalId, {
        ink: InkConfiguration.cmyk4_4,
        finishes: creaseCount === undefined ? [] : [fin(C.scoringId, { _tag: 'Scoring', creaseCount })],
      })
    const unscored = await configured(C.brochuresId, scoredTimes(), brochure)
    expect(unscored.product.components[0]?.geometry).toMatchObject({
      flatSize: Dimension2D.unsafeMm(297, 210),
      imposition: { _tag: 'SheetImposition', piecesPerSheet: 2, sheetsNeeded: 100 },
    })
    expect(unscored.warnings.map(w => w.ruleId)).toContain('rule-brochures-heavy-stock-scoring-advisory')
    expect((await configured(C.brochuresId, scoredTimes(2), brochure)).warnings).toEqual([])
    expect(await violations(C.brochuresId, scoredTimes(6), brochure)).toContain('rule-brochures-max-creases')
  })

  it('booklet saddle-stitch weight rule looks at the body only (300g cover + 130g body passes; 170g body 80pp fails)', async () => {
    const booklet = specs({ _tag: 'Flat2D', size: Dimension2D.A4 }, 100, {
      binding: { method: BindingMethod.enum.SaddleStitch, totalPages: 80, selfCover: false },
    })
    const withBody = (material: MaterialId) => [
      part(ComponentKey.Cover, C.coated300gsmId, C.digitalId, InkConfiguration.cmyk4_4),
      part(ComponentKey.Body, material, C.digitalId, InkConfiguration.cmyk4_4),
    ]
    const { product } = await configured(C.bookletsId, withBody(C.coatedGlossy130gsmId), booklet)
    // 80pp - 4pp cover = 76 body pages / 4 per spread = 19 spreads per booklet
    expect(product.components.find(c => c.key === ComponentKey.Body)?.geometry).toMatchObject({
      unitsPerProduct: 19,
      totalFlatUnits: 1900,
    })
    expect(await violations(C.bookletsId, withBody(C.coatedGlossy170gsmId), booklet)).toContain(
      'rule-booklets-saddle-heavy-body-170',
    )
  })

  it('large-format banners, roll-ups and stickers enforce roll constraints, hardware rules and white ink', async () => {
    const banner = specs(flat(2000, 1000), 2)
    const rollUp = specs(flat(850, 2000), 1)
    const sticker = specs(flat(100, 100), 100)
    const film = single(C.rollUpBannerFilmId, C.solventInkjetId)

    const rope = fin(C.gumRopeId, { _tag: 'LinearLength', lengthMeters: dec(4) })
    expect(
      await violations(C.bannersId, single(C.pvc510gId, C.solventInkjetId, { finishes: [rope] }), banner),
    ).toContain('rule-gum-rope-requires-grommets')
    const duplex = single(C.pvc510gId, C.solventInkjetId, { ink: InkConfiguration.cmyk4_4 })
    expect((await configure(C.bannersId, duplex, banner)).ok).toBe(false)

    expect((await configured(C.rollUpsId, film, rollUp)).product.components).toHaveLength(1)
    const printedStand = [...film, part(ComponentKey.Stand, C.rollUpStandEconomyId, C.solventInkjetId)]
    expect((await configure(C.rollUpsId, printedStand, rollUp)).ok).toBe(false)
    expect(await violations(C.rollUpsId, film, specs(flat(900, 2000), 1))).toContain('rule-rollups-exact-sizes')

    expect(await violations(C.stickersId, single(C.vinylId, C.digitalId), sticker)).toContain(
      'rule-stickers-vinyl-requires-large-format',
    )
    const white = await configured(
      C.stickersId,
      single(C.clearVinylId, C.uvInkjetId, { ink: InkConfiguration.cmyk4W_0, finishes: [fin(C.kissCutId)] }),
      sticker,
    )
    const ink = white.product.components[0]?.print?.ink
    expect(ink && InkConfiguration.notation(ink)).toBe('4+W/0')
    const kissAndDie = single(C.adhesiveStockId, C.digitalId, { finishes: [fin(C.kissCutId), fin(C.dieCutId)] })
    expect(await violations(C.stickersId, kissAndDie, sticker)).toContain('rule-kisscut-diecut-exclusive')
  })

  it('promotional categories enforce fabric/sublimation, pin-badge backs and minimum quantities', async () => {
    const printArea = (width: number, height: number, quantity: number) =>
      specs({ _tag: 'PrintArea', area: Dimension2D.unsafeMm(width, height) }, quantity)
    const shirts = printArea(280, 350, 10)
    const cups = printArea(200, 85, 12)

    expect(await violations(C.tshirtsId, single(C.cottonTshirt180Id, C.sublimationId), shirts)).toContain(
      'rule-tshirts-sublimation-polyester-only',
    )
    const polyester = await configured(C.tshirtsId, single(C.polyesterTshirtId, C.sublimationId), shirts)
    expect(polyester.product.categoryId).toBe(C.tshirtsId)
    expect(await violations(C.tshirtsId, single(C.cottonTshirt180Id, C.screenPrintId), shirts)).toContain(
      'rule-tshirts-min-qty-screenprint',
    )

    const badges = specs({ _tag: 'Circular', diameter: PositiveMm.unsafe(58) }, 50)
    const twoBacks = single(C.tinplateBadgeId, C.digitalId, { finishes: [fin(C.safetyPinId), fin(C.magnetBackId)] })
    expect(await violations(C.pinBadgesId, twoBacks, badges)).toContain('rule-pinbadges-single-back-mechanism')

    expect(await violations(C.cupsId, single(C.ceramicMugWhiteId, C.sublimationId), printArea(200, 85, 3))).toContain(
      'rule-cups-min-qty',
    )
    expect(await violations(C.cupsId, single(C.stainlessTravelMugId, C.sublimationId), cups)).toContain(
      'rule-cups-sublimation-glazed-only',
    )
    const uv = single(C.stainlessTravelMugId, C.uvInkjetId, { ink: InkConfiguration.cmyk4W_0 })
    expect((await configured(C.cupsId, uv, cups)).product.categoryId).toBe(C.cupsId)
  })

  it('compatibleFinishes judges by the same rules as full validation', async () => {
    const idsFor = async (categoryId: CategoryId, materialId: MaterialId, selected?: FinishId[]) =>
      Result.orThrow(
        await catalog.compatibleFinishes(categoryId, ComponentKey.Main, materialId, C.digitalId, selected),
      ).map(f => f.id)

    const onKraft = await idsFor(C.businessCardsId, C.kraftId)
    expect(onKraft).not.toContain(C.uvCoatingId)
    expect(onKraft).not.toContain(C.foilStampingId)

    const onLightPaper = await idsFor(C.flyersId, C.coatedGlossy130gsmId)
    expect(onLightPaper).not.toContain(C.matteLaminationId)
    expect(onLightPaper).not.toContain(C.aqueousCoatingId)

    expect(await idsFor(C.businessCardsId, C.coated300gsmId)).not.toContain(C.varnishId)
    const laminated = await idsFor(C.businessCardsId, C.coated300gsmId, [C.matteLaminationId])
    expect(laminated).toContain(C.varnishId)
    expect(laminated).not.toContain(C.glossLaminationId)
  })
})
