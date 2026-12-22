import type { CategoryPreset, PresetId, ProductCatalog, ProductCategory, ShowcaseListing } from '@mpb/catalog-core'
import { ProductDimensions } from '@mpb/catalog-core'
import type { Currency, Language, ManufacturingSpeed, Quantity } from '@mpb/shared'
import type { QuoteStatus } from '@mpb/ui-configurator'
import type { Ref } from '@mpb/ui-kit'
import { bindingMethodLabel, formatDimension, type PriceMatrixStatus } from '@mpb/ui-shared'
import { availablePresets } from '../preset-pricing.ts'
import type { StorefrontState } from '../storefront-state.ts'

export type ProductDetailProps = {
  state: StorefrontState
  /** Preset picked in the buy box (falls back to the first available preset). */
  selectedPreset: Ref<PresetId | undefined>
  /** Opens the Design Studio on the chosen preset (storefront hosts that embed the editor). */
  onDesignInStudio?: ((category: ProductCategory, preset: PresetId) => unknown) | undefined
  /** Plain link to the standalone Design Studio page (fallback when not embedded). */
  designStudioHref?: string | undefined
}

/** What the sections of the product page read; every accessor is tracked, and each price reads only its own preset's
 * quote, so a quote landing updates only that preset's price.
 */
export class DetailContext {
  readonly state: StorefrontState
  readonly props: ProductDetailProps
  readonly cat: () => ProductCategory

  constructor(props: ProductDetailProps, cat: () => ProductCategory) {
    this.state = props.state
    this.props = props
    this.cat = cat
  }

  t = (key: string, args?: Record<string, string>): string => this.state.i18n.t(key, args)
  lang = (): Language => this.state.i18n.language()
  isCs = (): boolean => this.lang() === 'Cs'
  currency = (): Currency => this.state.currency()
  catalog = (): ProductCatalog => this.state.catalogRef()
  listing = (): ShowcaseListing | undefined => this.catalog().showcases[this.cat().id]
  presets = (): CategoryPreset[] => availablePresets(this.catalog(), this.cat())

  activePreset = (): CategoryPreset | undefined => {
    const presets = this.presets()
    return presets.find(p => p.id === this.props.selectedPreset()) ?? presets[0]
  }

  /** Quick-start quantity of a preset (the preset's default until the customer changes it). */
  quantityOf = (p: CategoryPreset): Quantity => this.state.presetQuantities()[p.id] ?? p.defaultSpecs.quantity
  /** Quick-start production speed of a preset (Standard until changed from the price matrix). */
  speedOf = (p: CategoryPreset): ManufacturingSpeed => this.state.presetSpeeds()[p.id] ?? 'Standard'
  quoteOf = (p: CategoryPreset): QuoteStatus => this.state.presetQuotes()[p.id] ?? { _tag: 'Loading' }
  matrixOf = (p: CategoryPreset): PriceMatrixStatus => this.state.presetMatrices()[p.id] ?? { _tag: 'Loading' }

  /** `90 × 50 mm · 250 pcs · Saddle Stitch (V1), 16 pp`. */
  presetSummary = ({ defaultSpecs: specs }: CategoryPreset, quantity: number): string => {
    const { binding } = specs
    return [
      formatDimension(ProductDimensions.finishedBoundingBox(specs.dimensions)),
      `${quantity} ${this.isCs() ? 'ks' : 'pcs'}`,
      ...(binding
        ? [`${bindingMethodLabel(binding.method, this.lang())}, ${binding.totalPages} ${this.isCs() ? 'str.' : 'pp'}`]
        : []),
    ].join(' · ')
  }
}
