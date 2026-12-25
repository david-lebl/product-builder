import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { ConfigurationId } from '@mpb/catalog-core'
import { testDatabase } from '@mpb/platform-db/testing'
import { SampleCatalog } from '@mpb/seed'
import { EmailAddress, NonEmptyString, Result } from '@mpb/shared'
import { StorefrontTranslators } from '@mpb/storefront-core'
import { expect, it, onTestFinished } from 'vitest'
import { createProdRuntime, ProdConfig } from '../src/index.ts'

it('bootstraps catalog and pricing on an empty database, without demo customers or staff', async () => {
  const database = await testDatabase([])
  onTestFinished(database.close)
  const blobDir = await mkdtemp(join(tmpdir(), 'prod-blobs-'))
  onTestFinished(() => rm(blobDir, { recursive: true }))

  const env = { DATABASE_URL: database.url, BLOB_DIR: blobDir, HOST: '127.0.0.1' }
  const { storefront, backoffice, readiness, close } = await createProdRuntime(Result.orThrow(ProdConfig.fromEnv(env)))
  try {
    await readiness()
    const { categories } = await storefront.getCatalog()
    const cards = categories[SampleCatalog.businessCardsId]!
    const cmd = StorefrontTranslators.presetToConfigureCmd(
      ConfigurationId.unsafe('cfg-prod'),
      cards.id,
      cards.presets[0]!,
    )
    const quote = Result.orThrow(await storefront.configureAndQuote(cmd, 'CZK'))
    expect(quote.pricing.effectiveQuote.netTotal.gt(0)).toBe(true)

    const staff = await backoffice.loginStaff(
      EmailAddress.unsafe('admin@printshop.cz'),
      NonEmptyString.unsafe('staff1234'),
    )
    expect(staff.ok).toBe(false)
    const guest = await storefront.startSession()
    const customer = await storefront.loginWithPassword(
      guest.session.token,
      EmailAddress.unsafe('jan@printshoppro.cz'),
      NonEmptyString.unsafe('demo1234'),
    )
    expect(customer.ok).toBe(false)
  } finally {
    await close()
  }
}, 300_000)
