import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { type CategoryPreset, ConfigurationId, type ConfigureProductCmd, type ProductCatalog } from '@mpb/catalog-core'
import { SampleDeliveryCatalog, SampleIdentity } from '@mpb/demo-data'
import { testDatabase } from '@mpb/platform-db/testing'
import { SampleCatalog } from '@mpb/seed'
import { Address, type AsyncResult, type CategoryId, EmailAddress, NonEmptyString, Result } from '@mpb/shared'
import { CheckoutSource, QuickOrderItem, type SubmitCheckoutCmd } from '@mpb/storefront-api'
import { StorefrontTranslators } from '@mpb/storefront-core'
import { onTestFinished } from 'vitest'

export const adminEmail = SampleIdentity.adminEmployeePrincipal.email
export const staffPassword = SampleIdentity.demoEmployeePassword

/** The value of a call that has to succeed. */
export const must = async <A, E>(answer: AsyncResult<A, E>): Promise<A> => Result.orThrow(await answer)

/** An empty database of the test's own, dropped after it. */
export async function freshDatabase(): Promise<string> {
  const { url, close } = await testDatabase([])
  onTestFinished(close)
  return url
}

export async function tempDir(): Promise<string> {
  const dir = await mkdtemp(join(tmpdir(), 'mpb-blobs-'))
  onTestFinished(() => rm(dir, { recursive: true, force: true }))
  return dir
}

/** The configuration of a category's first preset, as the product page builds it from the served catalog. */
export function firstPresetCmd(catalog: ProductCatalog, categoryId: CategoryId, id: string): ConfigureProductCmd {
  const preset = catalog.categories[categoryId]?.presets[0] as CategoryPreset
  return StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe(id), categoryId, preset)
}
export const businessCards = (catalog: ProductCatalog, id: string) =>
  firstPresetCmd(catalog, SampleCatalog.businessCardsId, id)

/** An individual's "buy now" order of `cmd` in CZK, picked up in Prague and paid by bank transfer. */
export const buyNow = (cmd: ConfigureProductCmd, fullName: string, email: string): SubmitCheckoutCmd => ({
  source: CheckoutSource.QuickSingleLine(QuickOrderItem.make({ cmd, currency: 'CZK' })),
  customer: {
    segment: 'Individual',
    fullName: NonEmptyString.unsafe(fullName),
    email: EmailAddress.unsafe(email),
    language: 'Cs',
  },
  billingAddress: Address.parse({ street: 'Spálená 12', city: 'Praha', postalCode: '11000', countryCode: 'CZ' }),
  deliveryChoice: { _tag: 'ShopPickup', locationId: SampleDeliveryCatalog.shopPragueId },
  paymentMethod: 'BankTransferQR',
})
