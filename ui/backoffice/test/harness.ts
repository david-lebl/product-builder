import type { BackofficeFacade } from '@mpb/backoffice-api'
import type { Language } from '@mpb/shared'
import { createShowcaseRuntime, type ShowcaseRuntime } from '@mpb/showcase'
import type { StorefrontFacade } from '@mpb/storefront-api'
import { type BlobLinks, FileSlicer, UploadTransport } from '@mpb/ui-files'
import type { AppI18n } from '@mpb/ui-kit'
import { expect } from 'vitest'
import { adminI18n } from '../src/i18n/index.ts'
import { BackofficeState, type BackofficeStateOptions } from '../src/state/index.ts'

/** File plumbing of the backoffice tests: in-process uploads of in-memory files and fake download links. */
export const TestFiles = {
  links: { url: key => `/test-blobs/${key}` } satisfies BlobLinks,
  storefront: (client: StorefrontFacade): UploadTransport => UploadTransport.ofStorefront(client, FileSlicer.inMemory),
  staff: (client: BackofficeFacade): UploadTransport => UploadTransport.ofBackoffice(client, FileSlicer.inMemory),
}

/** A backoffice state over `client` with in-process uploads (and English copy unless `i18n` is given). */
export function initState(
  client: BackofficeFacade,
  options: Partial<BackofficeStateOptions> = {},
): Promise<BackofficeState> {
  return BackofficeState.init({
    client,
    i18n: adminI18n('En'),
    uploads: TestFiles.staff(client),
    blobLinks: TestFiles.links,
    ...options,
  })
}

export type Backoffice = {
  runtime: ShowcaseRuntime
  client: BackofficeFacade
  state: BackofficeState
  i18n: AppI18n<Language>
}

/** A fresh in-memory showcase with a backoffice state on top, signed in as the demo admin unless `email` says
 * otherwise (`null` = signed out).
 */
export async function setupBackoffice(
  email: string | null = 'admin@printshop.cz',
  options: Partial<BackofficeStateOptions> = {},
): Promise<Backoffice> {
  const runtime = await createShowcaseRuntime()
  const state = await initState(runtime.backoffice, options)
  if (email !== null) expect((await state.login(email, 'staff1234')).ok).toBe(true)
  return { runtime, client: runtime.backoffice, state, i18n: state.i18n }
}

/** No translation key or argument was missing in `html` (see `AppI18n`). */
export function expectNoMissingCopy(html: string): void {
  expect(html).not.toContain('‹')
  expect(html).not.toContain('›')
}
