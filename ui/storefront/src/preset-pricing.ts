import type { CategoryPreset, PresetId, ProductCatalog, ProductCategory } from '@mpb/catalog-core'
import type { SessionToken } from '@mpb/identity-core'
import type { CategoryId, Currency, Language, ManufacturingSpeed, Quantity } from '@mpb/shared'
import { PriceMatrixTiers, type StorefrontFacade } from '@mpb/storefront-api'
import { ConfiguratorController, type DraftConfig, type QuoteStatus } from '@mpb/ui-configurator'
import { type LoadContext, type Loaders, type Ref, ref } from '@mpb/ui-kit'
import type { PriceMatrixStatus } from '@mpb/ui-shared'
import { batch } from 'solid-js'
import { Semaphore } from './semaphore.ts'

/** How many product-detail quote / matrix (and order-artwork) requests run at once. */
export const PresetLoadConcurrency = 4

/** What a preset's price depends on besides the preset itself. */
export type PricingContext = { currency: Currency; token: SessionToken; language: Language }

type PerPreset<A> = Readonly<Record<PresetId, A>>

/** Live prices of the presets on the product detail page and their quick-start selections. */
export class PresetPricing {
  readonly quotes = ref<PerPreset<QuoteStatus>>({})
  /** Quantity picked per preset in the quick start (absent = the preset's default quantity). */
  readonly quantities = ref<PerPreset<Quantity>>({})
  /** Speed picked per preset in the price matrix (absent = Standard). */
  readonly speeds = ref<PerPreset<ManufacturingSpeed>>({})
  /** Quantity × speed price matrices. */
  readonly matrices = ref<PerPreset<PriceMatrixStatus>>({})

  readonly #client: StorefrontFacade
  readonly #catalog: Ref<ProductCatalog>
  readonly #configurator: ConfiguratorController
  readonly #loaders: Loaders

  constructor(
    client: StorefrontFacade,
    catalog: Ref<ProductCatalog>,
    configurator: ConfiguratorController,
    loaders: Loaders,
  ) {
    this.#client = client
    this.#catalog = catalog
    this.#configurator = configurator
    this.#loaders = loaders
  }

  /** Back to every preset's default quantity & speed, with no prices. */
  reset(): void {
    batch(() => {
      this.quantities.set({})
      this.speeds.set({})
      this.quotes.set({})
      this.matrices.set({})
    })
  }

  /** Prices the category's presets — each one again whenever its quantity / speed changes — and, once every preset has
   * a first quote, their (heavier, below-the-fold) price matrices. Runs in the current `Loaders` scope, so leaving the
   * page or changing the currency stops it.
   */
  show(categoryId: CategoryId, context: PricingContext): void {
    const catalog = this.#catalog.peek()
    const cat = enabledCategory(catalog, categoryId)
    const available = cat ? availablePresets(catalog, cat) : []
    batch(() => {
      this.quotes.set(perPreset(available, { _tag: 'Loading' }))
      this.matrices.set(perPreset(available, { _tag: 'Loading' }))
    })
    if (!cat || available.length === 0) return

    const permits = new Semaphore(PresetLoadConcurrency)
    const unquoted = new Set(available.map(p => p.id))
    const allQuoted = Promise.withResolvers<void>()
    for (const preset of available) {
      const selection = () => ({ quantity: this.quantities()[preset.id], speed: this.speeds()[preset.id] })
      this.#loaders.latest(selection, async ({ quantity, speed }, ctx) => {
        ctx.publish(() => put(this.quotes, preset.id, { _tag: 'Loading' }))
        const status = await permits.withPermit(ctx, () => this.#quote(cat.id, preset, quantity, speed, context))
        ctx.publish(() => put(this.quotes, preset.id, status))
        unquoted.delete(preset.id)
        if (unquoted.size === 0) allQuoted.resolve()
      })
    }
    this.#loaders.fork(async ctx => {
      await ctx.wait(allQuoted.promise)
      await Promise.all(available.map(preset => this.#loadMatrix(permits, ctx, cat, preset, context)))
    })
  }

  /** Sets both quantity and production speed of a preset. Only the selection changes here: that preset's load re-prices
   * it, superseding a quote still in flight.
   */
  select(categoryId: CategoryId, presetId: PresetId, quantity: Quantity, speed?: ManufacturingSpeed): void {
    if (!this.find(categoryId, presetId)) return
    batch(() => {
      put(this.quantities, presetId, quantity)
      put(this.speeds, presetId, speed ?? this.speeds.peek()[presetId] ?? 'Standard')
    })
  }

  /** The preset as a configurator draft with its picked quantity and speed (the backend re-prices it). */
  draft(categoryId: CategoryId, presetId: PresetId): DraftConfig | undefined {
    const found = this.find(categoryId, presetId)
    if (!found) return undefined
    const draft = ConfiguratorController.draftFromPreset(found.category, found.preset)
    const quantity = this.quantities.peek()[presetId] ?? draft.specs.quantity
    return { ...draft, specs: { ...draft.specs, quantity }, speed: this.speeds.peek()[presetId] ?? draft.speed }
  }

  find(
    categoryId: CategoryId,
    presetId: PresetId,
  ): { category: ProductCategory; preset: CategoryPreset } | undefined {
    const catalog = this.#catalog.peek()
    const category = enabledCategory(catalog, categoryId)
    const preset = category && availablePresets(catalog, category).find(p => p.id === presetId)
    return category && preset && { category, preset }
  }

  async #quote(
    categoryId: CategoryId,
    preset: CategoryPreset,
    quantity: Quantity | undefined,
    speed: ManufacturingSpeed = 'Standard',
    context: PricingContext,
  ): Promise<QuoteStatus> {
    const { defaultSpecs } = preset
    const specs =
      quantity === undefined || quantity === defaultSpecs.quantity ? undefined : { ...defaultSpecs, quantity }
    const { currency, token, language } = context
    return ConfiguratorController.quoteStatusOf(
      this.#client.pricePreset(categoryId, preset.id, currency, speed, specs, token, language),
      'preset-quote',
    )
  }

  async #loadMatrix(
    permits: Semaphore,
    ctx: LoadContext,
    cat: ProductCategory,
    preset: CategoryPreset,
    { currency, token }: PricingContext,
  ): Promise<void> {
    const cmd = this.#configurator.buildConfigureCmd(ConfiguratorController.draftFromPreset(cat, preset))
    const tiers = PriceMatrixTiers.forAnchor(preset.defaultSpecs.quantity)
    const status = await permits.withPermit(ctx, () =>
      ConfiguratorController.matrixStatusOf(
        this.#client.quotePriceMatrix(cmd, tiers, currency, token),
        'preset-matrix',
      ),
    )
    ctx.publish(() => put(this.matrices, preset.id, status))
  }
}

const put = <A>(target: Ref<PerPreset<A>>, id: PresetId, value: A): void =>
  target.update(all => ({ ...all, [id]: value }))

const perPreset = <A>(presets: readonly CategoryPreset[], value: A): PerPreset<A> =>
  Object.fromEntries(presets.map(p => [p.id, value]))

const enabledCategory = (catalog: ProductCatalog, id: CategoryId): ProductCategory | undefined => {
  const category = catalog.categories[id]
  return category?.enabled ? category : undefined
}

export const availablePresets = (catalog: ProductCatalog, cat: ProductCategory): CategoryPreset[] =>
  cat.presets.filter(p => ConfiguratorController.isPresetAvailable(p, catalog))
