import {
  type CatalogService,
  ConfigurationId,
  type ConfigurationResult,
  type ConfigureProductCmd,
} from '@mpb/catalog-core'
import type { PriceQuote, PriceQuoteCmd, PricingService } from '@mpb/pricing-core'
import { type CategoryId, type Currency, type ManufacturingSpeed, QuoteId } from '@mpb/shared'
import { StorefrontTranslators } from '@mpb/storefront-core'
import { defined, must } from './support.ts'

/** Configures products in one context and prices them in the other, without the facades on top. */
export type Shop = { catalog: CatalogService; pricing: PricingService }
export type ConfiguredAndQuoted = { configuration: ConfigurationResult; quote: PriceQuote }

type QuoteOptions = Omit<PriceQuoteCmd, 'quoteId' | 'subject' | 'currency'> & {
  currency?: Currency
  speed?: ManufacturingSpeed
}

const priceCmd = async (
  { catalog }: Shop,
  cmd: ConfigureProductCmd,
  quoteId: string,
  { speed = 'Standard', currency = 'CZK', ...customer }: QuoteOptions,
) => {
  const configuration = await must(catalog.configure(cmd))
  const subject = StorefrontTranslators.toPricingSubject(configuration.product, speed)
  return { configuration, quoteCmd: { quoteId: QuoteId.unsafe(quoteId), subject, currency, ...customer } }
}

const presetPriceCmd = async (shop: Shop, categoryId: CategoryId, presetId: string, options: QuoteOptions) => {
  const category = await must(shop.catalog.getCategory(categoryId))
  const preset = defined(category.presets.find(p => p.id === presetId))
  const cmd = StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe(`cfg-${presetId}`), categoryId, preset)
  return priceCmd(shop, cmd, `q-${presetId}`, options)
}

export const configureAndQuote = async (
  shop: Shop,
  cmd: ConfigureProductCmd,
  quoteId: string,
  options: QuoteOptions = {},
): Promise<ConfiguredAndQuoted> => {
  const { configuration, quoteCmd } = await priceCmd(shop, cmd, quoteId, options)
  return { configuration, quote: await must(shop.pricing.quote(quoteCmd)) }
}

export const pricePreset = async (
  shop: Shop,
  categoryId: CategoryId,
  presetId: string,
  options: QuoteOptions = {},
): Promise<ConfiguredAndQuoted> => {
  const { configuration, quoteCmd } = await presetPriceCmd(shop, categoryId, presetId, options)
  return { configuration, quote: await must(shop.pricing.quote(quoteCmd)) }
}

/** Like `pricePreset`, keeping pricing's answer: only the quote itself may be refused. */
export const quotePreset = async (shop: Shop, categoryId: CategoryId, presetId: string, options: QuoteOptions = {}) =>
  shop.pricing.quote((await presetPriceCmd(shop, categoryId, presetId, options)).quoteCmd)
