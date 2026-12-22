import {
  ComponentKey,
  Dimension2D,
  dec,
  deepEqual,
  type FinishId,
  LocalizedString,
  MaterialId,
  Result,
} from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { configure } from '../src/configuration-engine.ts'
import {
  CatalogError,
  type CatalogService,
  type ComponentPredicate,
  createCatalogService,
  InkConfiguration,
  type ProductCatalog,
  SideInk,
} from '../src/index.ts'
import { type CatalogRepository, cachedCatalogRepository } from '../src/ports.ts'
import * as F from './fixtures.ts'

const { Main, Cover, Body, Stand } = ComponentKey
const { catalog, ruleset } = F

const repository = (cat: ProductCatalog = catalog, rules = ruleset): CatalogRepository => ({
  loadCatalog: async () => cat,
  loadRuleset: async () => rules,
  saveCatalog: async c => {
    cat = c
  },
  saveRuleset: async r => {
    rules = r
  },
})
const service: CatalogService = createCatalogService(repository())
const fold = { _tag: 'Folded2D', finishedSize: Dimension2D.DL, foldType: 'Tri' } as const

describe('ink configuration', () => {
  it('distinguishes 4+W/0 from 4/1 and validates special inks & duplex', () => {
    expect(InkConfiguration.notation(InkConfiguration.cmyk4W_0)).toBe('4+W/0')
    expect(InkConfiguration.isSingleSided(InkConfiguration.cmyk4W_0)).toBe(true)
    expect(InkConfiguration.allSpecialInks(InkConfiguration.cmyk4W_0)).toEqual(['White'])
    expect(InkConfiguration.notation(InkConfiguration.cmyk4_1)).toBe('4/1')
    expect(InkConfiguration.isDoubleSided(InkConfiguration.cmyk4_1)).toBe(true)
    expect(InkConfiguration.allSpecialInks(InkConfiguration.cmyk4_1)).toEqual([])
    expect(SideInk.notation({ ...SideInk.pms(2), specialInks: ['ClearSpotVarnish', 'White'] })).toBe('2+W+V')

    const stickers = (method: typeof F.digitalMethod, ink: InkConfiguration) =>
      configure(
        F.command(
          'cfg-stickers',
          F.stickerCatId,
          [F.select(Main, F.clearVinyl, method, ink)],
          F.specs({ _tag: 'Flat2D', size: Dimension2D.unsafeMm(100, 100) }, 50),
        ),
        catalog,
        ruleset,
      )
    expect(stickers(F.uvInkjetMethod, InkConfiguration.cmyk4W_0).ok).toBe(true)
    expect(stickers(F.digitalMethod, InkConfiguration.cmyk4W_0).ok).toBe(false)
    expect(stickers(F.uvInkjetMethod, InkConfiguration.cmyk4_4).ok).toBe(false)
  })
})

describe('configure', () => {
  it('does not reject the 300g cover of a saddle-stitched booklet for the body weight rule', async () => {
    const { product, warnings } = Result.orThrow(
      await service.configure(
        F.command(
          'cfg-booklet',
          F.bookletCatId,
          [
            F.select(Cover, F.art300, F.digitalMethod, InkConfiguration.cmyk4_4, [
              { finishId: F.matteLam.id, requestedSide: 'Front' },
            ]),
            F.select(Body, F.art115, F.digitalMethod, InkConfiguration.cmyk4_4),
          ],
          F.specs({ _tag: 'Flat2D', size: Dimension2D.A5 }, 100, {
            binding: { method: 'SaddleStitch', totalPages: 64, selfCover: false },
          }),
        ),
      ),
    )
    const [cover, body] = product.components
    expect(warnings).toEqual([])
    // An A5 saddle-stitch spread unfolds to 296×210 mm.
    expect(deepEqual(cover!.geometry.flatSize, Dimension2D.unsafeMm(296, 210))).toBe(true)
    // A separate cover = 1 spread per booklet, body = (64 - 4) / 4 = 15 spreads.
    expect(cover!.geometry.unitsPerProduct).toBe(1)
    expect(body!.geometry.unitsPerProduct).toBe(15)
    expect(product.weight!.weightPerProduct.gt(0)).toBe(true)
  })

  it('unfolds a tri-fold DL brochure to 297×210 and warns when 300g is unscored', async () => {
    const unscored = Result.orThrow(await service.configure(F.brochure([], { quantity: 200 })))
    const scored = Result.orThrow(
      await service.configure(
        F.brochure([{ finishId: F.scoring.id, params: { _tag: 'Scoring', creaseCount: 2 } }], { quantity: 200 }),
      ),
    )
    const { flatSize, imposition } = unscored.product.components[0]!.geometry
    expect(deepEqual(flatSize, Dimension2D.unsafeMm(297, 210))).toBe(true)
    expect(imposition._tag).toBe('SheetImposition')
    expect(unscored.warnings.map(w => w.ruleId)).toEqual(['heavy-fold-recommend-scoring'])
    expect(scored.warnings).toEqual([])
  })

  it('combines a printed roll-stock banner with an unprinted stand and weighs both', async () => {
    const banner = F.select(Main, F.rollupFilm, F.uvInkjetMethod, InkConfiguration.cmyk4_0)
    const rollup = (stand: typeof banner) =>
      service.configure(
        F.command(
          'cfg-rollup',
          F.rollupCatId,
          [banner, stand],
          F.specs({ _tag: 'Flat2D', size: Dimension2D.unsafeMm(850, 2000) }, 2),
        ),
      )
    const { product } = Result.orThrow(await rollup(F.select(Stand, F.aluStand)))
    const [main, stand] = product.components
    expect(main!.print).toBeDefined()
    expect(stand!.print).toBeUndefined()
    expect(main!.geometry.imposition).toMatchObject({ _tag: 'RollImposition', piecesAcrossRoll: 1 })
    expect(stand!.geometry.imposition).toEqual({ _tag: 'DiscreteUnit', totalUnits: 2 })
    // Banner 0.85 × 2.0 × 220 = 374g, stand 2000g.
    expect(product.weight!.weightPerProduct.toString()).toBe('2374')

    expect(await rollup(F.select(Stand, F.aluStand, F.uvInkjetMethod, InkConfiguration.cmyk4_0))).toEqual({
      ok: false,
      error: { _tag: 'UnexpectedPrintSpec', key: Stand },
    })
  })

  it('validates finish sides and parameters, accumulating errors with readable details', async () => {
    const result = await service.configure(
      F.brochure([
        // Back is not allowed; neither are 3 corners nor a 20mm radius.
        { finishId: F.matteLam.id, requestedSide: 'Back' },
        { finishId: F.roundCorners.id, params: { _tag: 'RoundCorners', cornerCount: 3, radiusMm: 20 } },
      ]),
    )
    if (result.ok || result.error._tag !== 'ConfigurationValidationFailed') throw new Error('expected several errors')
    expect(result.error.errors.map(CatalogError.message)).toEqual([
      "Invalid finish side for 'matte-lam': Side Back not in allowed set Set(Front, Both)",
      "Invalid finish parameters for 'round-corners': cornerCount 3 not in Set(2, 4)",
      "Invalid finish parameters for 'round-corners': radiusMm 20 not in [3, 10]",
    ])
  })

  it.each([
    [F.scoring, undefined, 'Missing required parameters for schema CreaseCountSchema(1,6)'],
    [F.scoring, { _tag: 'Scoring', creaseCount: 7 }, 'Crease count 7 not in [1, 6]'],
    [F.matteLam, { _tag: 'Scoring', creaseCount: 1 }, 'Finish accepts no parameters, got Scoring(1)'],
    [
      F.roundCorners,
      { _tag: 'Grommets', spacingMm: 300 },
      'Parameter Grommets(300) does not match schema RoundCornersSchema(Set(2, 4),3,10)',
    ],
  ] as const)('rejects wrong parameters of %o', async (finish, params, detail) => {
    const result = await service.configure(F.brochure([{ finishId: finish.id, params }]))
    expect(result).toEqual({ ok: false, error: { _tag: 'InvalidFinishParameters', finishId: finish.id, detail } })
  })

  it('reports duplicate, missing and unexpected components and missing specs together', () => {
    const main = F.select(Main, F.art300, F.digitalMethod, InkConfiguration.cmyk4_0)
    const cover = F.select(Cover, F.art300, F.digitalMethod, InkConfiguration.cmyk4_0)
    const result = configure(
      F.command('cfg-roles', F.bookletCatId, [cover, cover, main], F.specs(fold, 10)),
      catalog,
      ruleset,
    )
    expect(result.ok ? [] : result.error.map(e => e._tag)).toEqual([
      'DuplicateComponent',
      'MissingRequiredComponent',
      'UnexpectedComponent',
      'MissingRequiredSpecification',
      'UnexpectedComponent',
    ])
  })

  it('rejects a flat size larger than every stock format', () => {
    const cmd = F.brochure([])
    const size = Dimension2D.unsafeMm(400, 400)
    const result = configure(
      { ...cmd, specs: F.specs({ _tag: 'Folded2D', finishedSize: size, foldType: 'Half' }, 1) },
      catalog,
      ruleset,
    )
    expect(result.ok ? [] : result.error.map(CatalogError.message)).toEqual([
      "Flat size 800×400mm on 'main' exceeds all stock formats of 'art-300'",
    ])
  })

  it('does not take inherited object keys for catalog ids', async () => {
    const id = MaterialId.unsafe('constructor')
    expect(await service.getMaterial(id)).toEqual({ ok: false, error: { _tag: 'MaterialNotFound', materialId: id } })
  })
})

describe('availability', () => {
  const cmd = F.brochure([{ finishId: F.matteLam.id }], { ink: InkConfiguration.cmyk4_0 })
  const brochures = catalog.categories[F.brochureCatId]!
  const off = { enabled: false }

  it.each([
    [
      { categories: { ...catalog.categories, [brochures.id]: { ...brochures, ...off } } },
      { _tag: 'CategoryDisabled', categoryId: brochures.id },
    ],
    [
      { materials: { ...catalog.materials, [F.art300.id]: { ...F.art300, ...off } } },
      { _tag: 'MaterialDisabled', materialId: F.art300.id },
    ],
    [
      { finishes: { ...catalog.finishes, [F.matteLam.id]: { ...F.matteLam, ...off } } },
      { _tag: 'FinishDisabled', finishId: F.matteLam.id },
    ],
    [
      { printingMethods: { ...catalog.printingMethods, [F.digitalMethod.id]: { ...F.digitalMethod, ...off } } },
      { _tag: 'PrintingMethodDisabled', methodId: F.digitalMethod.id },
    ],
  ])('a disabled entity cannot be configured (case %#)', (change, error) => {
    expect(configure(cmd, { ...catalog, ...change }, ruleset)).toEqual({ ok: false, error: [error] })
  })

  it('disabled finishes are not offered and disabled rules are not applied', async () => {
    const withoutMatte = createCatalogService(
      repository({ ...catalog, finishes: { ...catalog.finishes, [F.matteLam.id]: { ...F.matteLam, ...off } } }),
    )
    const offered = Result.orThrow(
      await withoutMatte.compatibleFinishes(F.brochureCatId, Main, F.art300.id, F.digitalMethod.id),
    ).map(f => f.id)
    expect(offered).not.toContain(F.matteLam.id)
    expect(offered).toContain(F.glossLam.id)

    const bothLaminations = F.brochure([{ finishId: F.matteLam.id }, { finishId: F.glossLam.id }])
    const rulesOff = { ...ruleset, rules: ruleset.rules.map(r => ({ ...r, ...off })) }
    expect(configure(bothLaminations, catalog, ruleset).ok).toBe(false)
    expect(configure(bothLaminations, catalog, rulesOff).ok).toBe(true)
  })
})

describe('partial selections', () => {
  it('compatibleFinishes agrees with the full configuration', async () => {
    const finishes = async (selected: FinishId[] = []) =>
      Result.orThrow(
        await service.compatibleFinishes(F.brochureCatId, Main, F.art300.id, F.digitalMethod.id, selected),
      ).map(f => f.id)
    expect(await finishes()).toContain(F.glossLam.id)
    const withMatte = await finishes([F.matteLam.id])
    expect(withMatte).not.toContain(F.glossLam.id)
    expect(withMatte).toContain(F.scoring.id)
    const both = await service.configure(F.brochure([{ finishId: F.matteLam.id }, { finishId: F.glossLam.id }]))
    expect(both.ok).toBe(false)
  })

  it('finishParameterLimits finds the tightest cap before the finish is chosen', async () => {
    const cap = (max: number): ComponentPredicate => ({
      _tag: 'FinishParamMax',
      finishType: 'Scoring',
      maxValue: dec(max),
    })
    const hasScoring: ComponentPredicate = { _tag: 'HasFinishType', finishType: 'Scoring' }
    const heavy: ComponentPredicate = { _tag: 'MinGrammage', minGsm: 250 }
    const rules = [
      F.rule('all', { when: { _tag: 'ExistsComponent', predicate: hasScoring }, mustHold: F.forMain(cap(5)) }),
      // `!(scoring && heavy) || cap`
      F.rule('heavy', {
        mustHold: F.forMain({
          _tag: 'Or',
          left: { _tag: 'Not', inner: { _tag: 'And', left: hasScoring, right: heavy } },
          right: cap(3),
        }),
      }),
      F.rule('digital-only', {
        when: F.forMain({ _tag: 'HasPrintingProcess', processType: 'Digital' }),
        mustHold: F.forMain(cap(2)),
      }),
      F.rule('advice', { severity: 'Warning', mustHold: F.forMain(cap(1)) }),
    ]
    const limited = createCatalogService(repository(catalog, { ...ruleset, rules }))
    const limit = async (material: MaterialId, method?: typeof F.digitalMethod.id) =>
      Result.orThrow(await limited.finishParameterLimits(F.brochureCatId, Main, material, method)).Scoring?.toNumber()
    expect(await limit(F.art115.id)).toBe(5)
    expect(await limit(F.art300.id)).toBe(3)
    expect(await limit(F.art300.id, F.digitalMethod.id)).toBe(2)
  })
})

describe('administration', () => {
  it('publishes a new version per edit and refuses to delete referenced entities', async () => {
    const svc = createCatalogService(repository())
    const copy = { ...F.art300, id: MaterialId.unsafe('art-copy'), name: LocalizedString.make('Copy') }
    const added = Result.orThrow(await svc.upsertMaterial(copy))
    expect(added.version).toBe('2026.2')
    expect(await svc.getMaterial(copy.id)).toEqual({ ok: true, value: copy })
    const removed = Result.orThrow(await svc.deleteMaterial(copy.id))
    expect(removed.version).toBe('2026.3')
    expect(removed.materials).toEqual(catalog.materials)

    expect(await svc.deleteMaterial(copy.id)).toEqual({
      ok: false,
      error: { _tag: 'MaterialNotFound', materialId: copy.id },
    })
    const inUse = (entityType: string, entityId: string, usedBy: string[]) => ({
      ok: false,
      error: { _tag: 'EntityInUse', entityType, entityId, usedBy },
    })
    expect(await svc.deleteMaterial(F.art300.id)).toEqual(
      inUse('Material', F.art300.id, [F.bookletCatId, F.brochureCatId]),
    )
    expect(await svc.deleteFinish(F.scoring.id)).toEqual(inUse('Finish', F.scoring.id, [F.brochureCatId]))
    expect(await svc.deletePrintingMethod(F.uvInkjetMethod.id)).toEqual(
      inUse('PrintingMethod', F.uvInkjetMethod.id, [F.rollupCatId]),
    )
    expect((await svc.getCatalog()).version).toBe('2026.3')
  })

  it('showcases need their category and disappear with it', async () => {
    const svc = createCatalogService(repository())
    const listing = {
      categoryId: F.stickerCatId,
      group: 'Sheet',
      tagline: LocalizedString.make('Stick'),
      detailedDescription: LocalizedString.make('Stickers'),
      sortOrder: 0,
      enabled: true,
    } as const
    expect(Object.keys(Result.orThrow(await svc.upsertShowcaseListing(listing)).showcases)).toEqual([F.stickerCatId])
    const after = Result.orThrow(await svc.deleteCategory(F.stickerCatId))
    expect(after.showcases).toEqual({})
    expect((await svc.upsertShowcaseListing(listing)).ok).toBe(false)
  })

  it('replaces a rule in place, appends a new one and deletes by id', async () => {
    const svc = createCatalogService(repository())
    const changed = { ...ruleset.rules[1]!, enabled: false }
    const replaced = Result.orThrow(await svc.upsertRule(changed))
    expect(replaced.rules.map(r => r.enabled)).toEqual([true, false, true, true])
    const extra = F.rule('extra', {})
    expect(Result.orThrow(await svc.upsertRule(extra)).rules).toHaveLength(5)
    const after = Result.orThrow(await svc.deleteRule(extra.id))
    expect([after.version, after.rules.length]).toEqual(['2026.4', 4])
    expect(await svc.deleteRule(extra.id)).toEqual({ ok: false, error: { _tag: 'RuleNotFound', ruleId: extra.id } })
  })

  it('the cached repository loads once and reloads after a save', async () => {
    let loads = 0
    const inner = repository()
    const cached = cachedCatalogRepository({
      ...inner,
      loadCatalog: () => {
        loads++
        return inner.loadCatalog()
      },
    })
    await cached.loadCatalog()
    await cached.loadCatalog()
    expect(loads).toBe(1)
    await cached.saveCatalog({ ...catalog, showcases: {}, finishes: {} })
    expect((await cached.loadCatalog()).finishes).toEqual({})
    expect(loads).toBe(2)
  })
})
