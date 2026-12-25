import {
  CategoryId,
  ComponentKey,
  Dimension2D,
  FinishId,
  Grams,
  LocalizedString,
  MaterialId,
  NonNegativeMm,
  PaperWeight,
  PositiveMm,
  PrintingMethodId,
  Quantity,
  StockFormatId,
  Version,
  VersionCount,
} from '@mpb/shared'
import {
  type CompatibilityRule,
  type CompatibilityRuleset,
  type ComponentPredicate,
  type ComponentSelection,
  type ComponentTemplate,
  type ConfigPredicate,
  ConfigurationId,
  type ConfigureProductCmd,
  type Finish,
  type FinishSelection,
  InkConfiguration,
  type Material,
  type MediaFormat,
  type PrintingMethod,
  type ProductCatalog,
  type ProductCategory,
  type ProductDimensions,
  type ProductSpecs,
  RuleId,
} from '../src/index.ts'

const text = LocalizedString.make

const sra3Stock: MediaFormat = {
  _tag: 'SheetStock',
  formatId: StockFormatId.unsafe('sra3'),
  sheetSize: Dimension2D.SRA3,
  defaultBleed: NonNegativeMm.unsafe(3),
  defaultGutter: NonNegativeMm.unsafe(2),
}
const vinylRollStock: MediaFormat = {
  _tag: 'RollStock',
  formatId: StockFormatId.unsafe('roll-1370'),
  rollWidth: PositiveMm.unsafe(1370),
  printableWidth: PositiveMm.unsafe(1350),
}

const gsm = (weight: number): Material['weight'] => ({ _tag: 'Grammage', weight: PaperWeight.unsafe(weight) })

export const art300: Material = {
  id: MaterialId.unsafe('art-300'),
  name: text('Coated Art Paper 300g', 'Křídový papír 300g'),
  family: 'Paper',
  surfaceCoating: 'CoatedSilk',
  weight: gsm(300),
  stockFormats: [sra3Stock],
  properties: [],
  enabled: true,
}
export const art115: Material = {
  ...art300,
  id: MaterialId.unsafe('art-115'),
  name: text('Coated Art Paper 115g'),
  weight: gsm(115),
}
export const clearVinyl: Material = {
  id: MaterialId.unsafe('clear-vinyl'),
  name: text('Transparent Vinyl Film'),
  family: 'Adhesive',
  surfaceCoating: 'TransparentFilm',
  weight: gsm(140),
  stockFormats: [vinylRollStock],
  properties: ['Transparent', 'SelfAdhesive'],
  enabled: true,
}
export const rollupFilm: Material = {
  id: MaterialId.unsafe('rollup-film'),
  name: text('Roll-Up PP Film 220g'),
  family: 'Synthetic',
  surfaceCoating: 'CoatedMatte',
  weight: gsm(220),
  stockFormats: [vinylRollStock],
  properties: [],
  enabled: true,
}
export const aluStand: Material = {
  id: MaterialId.unsafe('alu-stand-85'),
  name: text('Aluminum Roll-Up Stand 85cm'),
  family: 'Hardware',
  surfaceCoating: 'Metallic',
  weight: { _tag: 'UnitWeight', grams: Grams.unsafe(2000) },
  stockFormats: [{ _tag: 'DiscreteBlank' }],
  properties: [],
  enabled: true,
}

export const digitalMethod: PrintingMethod = {
  id: PrintingMethodId.unsafe('digital'),
  name: text('Digital Press'),
  processType: 'Digital',
  maxColorsPerSide: 4,
  supportsDoubleSided: true,
  supportedSpecialInks: [],
  enabled: true,
}
export const uvInkjetMethod: PrintingMethod = {
  id: PrintingMethodId.unsafe('uv-inkjet'),
  name: text('UV Flatbed/Roll Inkjet'),
  processType: 'UVCurableInkjet',
  maxColorsPerSide: 5,
  supportsDoubleSided: false,
  supportedSpecialInks: ['White', 'ClearSpotVarnish'],
  enabled: true,
}

export const matteLam: Finish = {
  id: FinishId.unsafe('matte-lam'),
  name: text('Matte Lamination'),
  finishType: 'Lamination',
  sidePolicy: { _tag: 'Selectable', allowed: ['Front', 'Both'], default: 'Front' },
  paramSchema: { _tag: 'NoParams' },
  enabled: true,
}
export const glossLam: Finish = { ...matteLam, id: FinishId.unsafe('gloss-lam'), name: text('Gloss Lamination') }
export const scoring: Finish = {
  id: FinishId.unsafe('scoring'),
  name: text('Scoring / Creasing'),
  finishType: 'Scoring',
  sidePolicy: { _tag: 'NotApplicable' },
  paramSchema: { _tag: 'CreaseCountSchema', minCreases: 1, maxCreases: 6 },
  enabled: true,
}
export const roundCorners: Finish = {
  id: FinishId.unsafe('round-corners'),
  name: text('Round Corners'),
  finishType: 'RoundCorners',
  sidePolicy: { _tag: 'NotApplicable' },
  paramSchema: { _tag: 'RoundCornersSchema', allowedCornerCounts: [2, 4], minRadiusMm: 3, maxRadiusMm: 10 },
  enabled: true,
}

export const bookletCatId = CategoryId.unsafe('booklets')
export const brochureCatId = CategoryId.unsafe('brochures')
export const stickerCatId = CategoryId.unsafe('stickers')
export const rollupCatId = CategoryId.unsafe('rollups')

const template = (
  key: ComponentKey,
  materials: Material[],
  finishes: Finish[],
  more: Partial<ComponentTemplate> = {},
): ComponentTemplate => ({
  key,
  label: text(key),
  required: true,
  printable: true,
  allowedMaterialIds: materials.map(m => m.id),
  allowedFinishIds: finishes.map(f => f.id),
  ...more,
})

const category = (
  id: CategoryId,
  name: string,
  components: ComponentTemplate[],
  methods: PrintingMethod[],
  requires: Partial<ProductCategory['specRequirements']> = {},
): ProductCategory => ({
  id,
  name: text(name),
  components,
  specRequirements: {
    requiresFoldedDimensions: false,
    requiresBinding: false,
    requiresOrientation: false,
    ...requires,
  },
  allowedPrintingMethodIds: methods.map(m => m.id),
  presets: [],
  enabled: true,
})

const byId = <A extends { id: string }>(...as: A[]): Record<string, A> => Object.fromEntries(as.map(a => [a.id, a]))

export const catalog: ProductCatalog = {
  version: Version.unsafe('2026.1'),
  categories: byId(
    category(
      bookletCatId,
      'Booklets',
      [
        template(ComponentKey.Cover, [art300, art115], [matteLam, glossLam]),
        template(ComponentKey.Body, [art115, art300], []),
      ],
      [digitalMethod],
      { requiresBinding: true },
    ),
    category(
      brochureCatId,
      'Folded Brochures',
      [template(ComponentKey.Main, [art300, art115], [matteLam, glossLam, scoring, roundCorners])],
      [digitalMethod],
      { requiresFoldedDimensions: true },
    ),
    category(
      stickerCatId,
      'Stickers',
      [template(ComponentKey.Main, [clearVinyl], [matteLam])],
      [digitalMethod, uvInkjetMethod],
    ),
    category(
      rollupCatId,
      'Roll-Up Banner',
      [
        template(ComponentKey.Main, [rollupFilm], [matteLam], { allowedPrintingMethodIds: [uvInkjetMethod.id] }),
        template(ComponentKey.Stand, [aluStand], [], { printable: false }),
      ],
      [uvInkjetMethod],
    ),
  ),
  materials: byId(art300, art115, clearVinyl, rollupFilm, aluStand),
  finishes: byId(matteLam, glossLam, scoring, roundCorners),
  printingMethods: byId(digitalMethod, uvInkjetMethod),
  showcases: {},
}

export const forMain = (predicate: ComponentPredicate): ConfigPredicate => ({
  _tag: 'ForComponent',
  key: ComponentKey.Main,
  predicate,
})
const saddleStitched: ConfigPredicate = {
  _tag: 'BindingCheck',
  predicate: { _tag: 'MethodIn', methods: ['SaddleStitch'] },
}
export const rule = (id: string, more: Partial<CompatibilityRule>): CompatibilityRule => ({
  id: RuleId.unsafe(id),
  scope: { _tag: 'Global' },
  severity: 'Error',
  when: { _tag: 'Always' },
  mustHold: { _tag: 'Always' },
  reason: text(id),
  enabled: true,
  ...more,
})

export const ruleset: CompatibilityRuleset = {
  version: Version.unsafe('2026.1'),
  rules: [
    // Component-scoped: must not trigger on the 300g cover.
    rule('saddle-body-max-gsm', {
      scope: { _tag: 'Category', categoryId: bookletCatId },
      when: saddleStitched,
      mustHold: { _tag: 'ForComponent', key: ComponentKey.Body, predicate: { _tag: 'MaxGrammage', maxGsm: 170 } },
    }),
    rule('saddle-pages', {
      scope: { _tag: 'Category', categoryId: bookletCatId },
      when: saddleStitched,
      mustHold: {
        _tag: 'And',
        left: { _tag: 'BindingCheck', predicate: { _tag: 'PagesDivisibleBy', divisor: 4 } },
        right: { _tag: 'BindingCheck', predicate: { _tag: 'MaxPages', max: 64 } },
      },
    }),
    rule('heavy-fold-recommend-scoring', {
      scope: { _tag: 'Category', categoryId: brochureCatId },
      severity: 'Warning',
      when: forMain({ _tag: 'MinGrammage', minGsm: 170 }),
      mustHold: forMain({ _tag: 'HasFinishType', finishType: 'Scoring' }),
    }),
    rule('max-one-surface-finish', {
      mustHold: {
        _tag: 'ForAllComponents',
        predicate: { _tag: 'FinishCategoryCountAtMost', category: 'Surface', maxCount: 1 },
      },
    }),
  ],
}

export const select = (
  key: ComponentKey,
  material: Material,
  method?: PrintingMethod,
  ink?: InkConfiguration,
  finishes: FinishSelection[] = [],
): ComponentSelection => ({
  key,
  materialId: material.id,
  printingMethodId: method?.id,
  inkConfiguration: ink,
  finishes,
})

export const specs = (
  dimensions: ProductDimensions,
  quantity: number,
  more: Partial<ProductSpecs> = {},
): ProductSpecs => ({
  dimensions,
  quantity: Quantity.unsafe(quantity),
  versionCount: VersionCount.single,
  deliveryFormat: { _tag: 'CutSingles' },
  ...more,
})

export const command = (
  id: string,
  categoryId: CategoryId,
  components: ComponentSelection[],
  productSpecs: ProductSpecs,
): ConfigureProductCmd => ({
  configurationId: ConfigurationId.unsafe(id),
  categoryId,
  components,
  specs: productSpecs,
})

/** A DL tri-fold brochure on 300g, printed 4/4 (or as given). */
export const brochure = (
  finishes: FinishSelection[],
  { quantity = 100, ink = InkConfiguration.cmyk4_4 }: { quantity?: number; ink?: InkConfiguration } = {},
): ConfigureProductCmd =>
  command(
    'cfg-brochure',
    brochureCatId,
    [select(ComponentKey.Main, art300, digitalMethod, ink, finishes)],
    specs({ _tag: 'Folded2D', finishedSize: Dimension2D.DL, foldType: 'Tri' }, quantity),
  )
