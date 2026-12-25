import type { ArtworkSubmissionView } from '@mpb/artwork-core'
import { CategoryId, ComponentKey, EmailAddress, type Language, NonEmptyString, Result } from '@mpb/shared'
import { createShowcaseRuntime, type ShowcaseOptions } from '@mpb/showcase'
import type { SignedIn, StorefrontFacade } from '@mpb/storefront-api'
import type { QuoteStatus } from '@mpb/ui-configurator'
import { type BlobLinks, type BrowserPickedFile, FileSlicer, UploadTransport } from '@mpb/ui-files'
import type { UploadState } from '@mpb/ui-shared'
import { expect, onTestFinished, vi } from 'vitest'
import {
  type CheckoutSession,
  ScriptedAssistant,
  type StorefrontOptions,
  StorefrontState,
  storefrontI18n,
} from '../src/index.ts'

export const cardsId = CategoryId.unsafe('cat-business-cards')
export const flyersId = CategoryId.unsafe('cat-flyers')
export const Main = ComponentKey.Main

/** Fake download links. */
export const links: BlobLinks = { url: key => `/test-blobs/${key}` }

type Setup = Partial<StorefrontOptions> & {
  client?: StorefrontFacade
  lang?: Language
  showcase?: ShowcaseOptions
  /** Intercepts facade calls. */
  wrap?: (client: StorefrontFacade) => Partial<StorefrontFacade>
}

/** A storefront over a fresh in-memory showcase (or over `client`), closed after the test. */
export async function storefront({ client: given, lang = 'En', showcase, wrap, ...options }: Setup = {}) {
  const base = given ?? (await createShowcaseRuntime(showcase)).storefront
  const client: StorefrontFacade = { ...base, ...wrap?.(base) }
  const i18n = storefrontI18n(lang)
  const state = await StorefrontState.init(client, i18n, {
    uploads: UploadTransport.ofStorefront(client, FileSlicer.inMemory),
    blobLinks: links,
    ...options,
  })
  onTestFinished(() => state.close())
  return { state, client, i18n }
}

/** As [[storefront]], with the scripted demo assistant (no typing delay). */
export async function withAssistant({ requiresSignIn = false, ...setup }: Setup & { requiresSignIn?: boolean } = {}) {
  const client = setup.client ?? (await createShowcaseRuntime()).storefront
  const shop = await storefront({
    ...setup,
    client,
    assistant: { port: new ScriptedAssistant(client, 0), requiresSignIn },
  })
  return { ...shop, chat: shop.state.assistant! }
}

export const janEmail = EmailAddress.unsafe('jan@printshoppro.cz')
export const demoPassword = NonEmptyString.unsafe('demo1234')

/** Signs the shopper in as Jan of Print Shop Pro (Gold tier). */
export async function signInJan(state: StorefrontState): Promise<SignedIn> {
  const signedIn = Result.orThrow(await state.client.loginWithPassword(state.sessionToken(), janEmail, demoPassword))
  await state.completeAuth(signedIn)
  return signedIn
}

/** Puts the configurator's draft into the cart and opens the cart checkout. */
export async function checkoutOfDraft(state: StorefrontState): Promise<CheckoutSession> {
  await state.addDraftToCart(state.configurator.draft())
  await state.startCartCheckout()
  return openCheckout(state)
}
export function openCheckout(state: StorefrontState): CheckoutSession {
  const session = state.checkoutSession()
  if (!session) throw new Error('no checkout is open')
  return session
}

export const uploadState = (state: StorefrontState, key = Main): UploadState => state.draftArtworkZone(key).state()

/** Picks `file` for the configurator's main component and waits for the background upload & claim. */
export async function uploadDraft(
  state: StorefrontState,
  file: BrowserPickedFile,
): Promise<ArtworkSubmissionView | undefined> {
  state.draftArtworkZone(Main).pick(file)
  await state.settled()
  return uploadState(state)._tag === 'Done' ? state.configurator.draft().artworks[Main] : undefined
}

export function ready(status: QuoteStatus | undefined) {
  if (status?._tag !== 'Ready') throw new Error(`no quote: ${JSON.stringify(status)}`)
  return status.result
}

/** Missing translations render as `‹key›`. */
export function expectTranslated(...htmls: string[]): void {
  for (const html of htmls) expect(html).not.toMatch(/[‹›]/)
}

/** Waits for a background change that `settled` cannot be asked for (something is held on purpose). */
export const eventually = (check: () => void): Promise<void> => vi.waitFor(check, { interval: 1 })

export function gate(): { opened: Promise<void>; open: () => void } {
  let open = () => {}
  const opened = new Promise<void>(resolve => {
    open = resolve
  })
  return { opened, open }
}
