import { createShowcaseRuntime } from '@mpb/showcase'
import { ShopperSession, type StorefrontFacade } from '@mpb/storefront-api'
import { Languages } from '@mpb/ui-shared'
import { onTestFinished } from 'vitest'
import {
  ConfiguratorController,
  type ConfiguratorOptions,
  configuratorBundles,
  type QuoteStatus,
} from '../src/index.ts'

/** A configurator over a fresh showcase, with a guest session; `wrap` intercepts facade calls. */
export async function configurator(
  options: Partial<ConfiguratorOptions> = {},
  wrap: (client: StorefrontFacade) => Partial<StorefrontFacade> = () => ({}),
) {
  const runtime = await createShowcaseRuntime()
  const client = { ...runtime.storefront, ...wrap(runtime.storefront) }
  const token = ShopperSession.token(await client.startSession())
  const catalog = await client.getCatalog()
  const i18n = Languages.init('En', configuratorBundles)
  const ctrl = new ConfiguratorController({
    client,
    catalog,
    i18n,
    currency: () => 'CZK',
    sessionToken: () => token,
    ...options,
  })
  onTestFinished(() => ctrl.loaders.close())
  await ctrl.settled()
  return { ctrl, client, catalog, i18n, token, runtime }
}

export function ready(status: QuoteStatus) {
  if (status._tag !== 'Ready') throw new Error(`no quote: ${JSON.stringify(status)}`)
  return status.result
}
