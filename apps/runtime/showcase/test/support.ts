import {
  type PartNumber,
  type ReceivedUpload,
  type UploadId,
  UploadParts,
  type UploadProgress,
  type UploadPurpose,
  type UploadTicket,
} from '@mpb/artwork-core'
import type { BackofficeFacade } from '@mpb/backoffice-api'
import { ConfigurationId, type ConfigureProductCmd } from '@mpb/catalog-core'
import type { ContactPerson } from '@mpb/customers-core'
import { SampleDeliveryCatalog, SampleIdentity } from '@mpb/demo-data'
import type { SessionToken } from '@mpb/identity-core'
import type { NotificationSender } from '@mpb/notifications-core'
import type { DeliveryOptionChoice, OrderCustomerSnapshot } from '@mpb/ordering-core'
import { SampleCatalog } from '@mpb/seed'
import {
  Address,
  type AsyncResult,
  ByteSize,
  type ByteStream,
  Bytes,
  type CategoryId,
  EmailAddress,
  NonEmptyString,
  ok,
  Result,
} from '@mpb/shared'
import {
  ArtworkUploadPayload,
  QuickOrderItem,
  type StorefrontFacade,
  type SubmitCheckoutCmd,
} from '@mpb/storefront-api'
import { StorefrontTranslators } from '@mpb/storefront-core'
import { expect } from 'vitest'
import { createShowcaseRuntime, type ShowcaseOptions } from '../src/index.ts'

export const nes = NonEmptyString.unsafe
export const email = EmailAddress.unsafe

const silent: NotificationSender = { send: async () => ok() }

/** A fresh runtime whose notifications go nowhere unless the test brings a sender. */
export const createRuntime = (options: ShowcaseOptions = {}) =>
  createShowcaseRuntime({ notificationSender: silent, ...options })

/** The value of a call that has to succeed. */
export const must = async <A, E>(answer: AsyncResult<A, E>): Promise<A> => Result.orThrow(await answer)

/** The error of a call that has to fail. */
export const failure = async <A, E>(answer: AsyncResult<A, E>): Promise<E> => {
  const r = await answer
  if (r.ok) throw new Error(`Expected a failure, got ${JSON.stringify(r.value)?.slice(0, 200)}`)
  return r.error
}

export const defined = <A>(a: A | undefined): A => {
  expect(a).toBeDefined()
  return a as A
}

// ── Sessions ─────────────────────────────────────────────────────────────────

export const demoCustomerEmail = email('jan@printshoppro.cz')

export const loginCustomer = async (sf: StorefrontFacade, address: EmailAddress = demoCustomerEmail) => {
  const guest = await sf.startSession()
  const signedIn = await must(sf.loginWithPassword(guest.session.token, address, SampleIdentity.demoCustomerPassword))
  return signedIn.session
}

export const loginStaff = async (
  bo: BackofficeFacade,
  address: EmailAddress = SampleIdentity.adminEmployeePrincipal.email,
): Promise<SessionToken> => (await must(bo.loginStaff(address, SampleIdentity.demoEmployeePassword))).session.token

// ── Configurations & checkout ────────────────────────────────────────────────

/** The configuration of a sample category's first (or `index`-th) preset. */
export const presetCmd = (configurationId: string, categoryId: CategoryId, index = 0): ConfigureProductCmd =>
  StorefrontTranslators.presetToConfigureCmd(
    ConfigurationId.unsafe(configurationId),
    categoryId,
    defined(SampleCatalog.catalog.categories[categoryId]?.presets[index]),
  )

/** A "buy now" item of the first business card preset, in CZK. */
export const cardItem = (configurationId: string, more: Partial<QuickOrderItem> = {}): QuickOrderItem =>
  QuickOrderItem.make({ cmd: presetCmd(configurationId, SampleCatalog.businessCardsId), currency: 'CZK', ...more })

export const address = (street: string, city: string, postalCode: string): Address =>
  Address.parse({ street, city, postalCode, countryCode: 'CZ' })
export const praguePickup: DeliveryOptionChoice = {
  _tag: 'ShopPickup',
  locationId: SampleDeliveryCatalog.shopPragueId,
}

export const individual = (
  fullName: string,
  emailAddress: string,
  more: Partial<OrderCustomerSnapshot> = {},
): OrderCustomerSnapshot => ({
  segment: 'Individual',
  fullName: nes(fullName),
  email: email(emailAddress),
  language: 'Cs',
  ...more,
})

/** A checkout picked up in Prague and paid by bank transfer, unless given otherwise. */
export const checkoutCmd = (
  source: SubmitCheckoutCmd['source'],
  customer: OrderCustomerSnapshot,
  more: Partial<SubmitCheckoutCmd> = {},
): SubmitCheckoutCmd => ({
  source,
  customer,
  billingAddress: address('Spálená 12', 'Praha', '11000'),
  deliveryChoice: praguePickup,
  paymentMethod: 'BankTransferQR',
  ...more,
})

export const contact = (
  firstName: string,
  lastName: string,
  emailAddress: string,
  more: Partial<ContactPerson> = {},
): ContactPerson => ({ firstName: nes(firstName), lastName: nes(lastName), email: email(emailAddress), ...more })

// ── Uploads: real file bytes through the begin → send steps ──────────────────

const ascii = (s: string) => new TextEncoder().encode(s)
export const pdf = ascii(`%PDF-1.7\n${'x'.repeat(2000)}\n%%EOF`)
export const svgPreview = ascii('<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>')
export const html = ascii('<html><script>alert(1)</script></html>')
export const sizeOf = (bytes: Uint8Array): ByteSize => ByteSize.bytes(bytes.length)

/** Sends `bytes` as the consecutive parts `ticket` asks for; the upload once the last part completed it. */
export const sendParts = async <E>(
  { target, size }: UploadTicket,
  bytes: Uint8Array,
  send: (part: PartNumber, body: ByteStream) => AsyncResult<UploadProgress, E>,
): AsyncResult<ReceivedUpload, E> => {
  if (target._tag !== 'ThroughApi') throw new Error('not a through-API upload')
  const parts = UploadParts.make(size, target.partSize)
  let last: UploadProgress | undefined
  for (const part of UploadParts.all(parts)) {
    const offset = UploadParts.offsetOf(parts, part)
    const progress = await send(part, Bytes.streamOf(bytes.slice(offset, offset + target.partSize)))
    if (!progress.ok) return progress
    last = progress.value
  }
  if (last?._tag !== 'Complete') throw new Error(`upload not complete: ${JSON.stringify(last)}`)
  return ok(last.upload)
}

/** What both BFF facades offer for uploads. */
type Uploads = {
  beginUpload(
    token: SessionToken,
    purpose: UploadPurpose,
    fileName: NonEmptyString,
    size: ByteSize,
  ): AsyncResult<UploadTicket, unknown>
  receiveUpload(
    token: SessionToken,
    uploadId: UploadId,
    part: PartNumber,
    body: ByteStream,
  ): AsyncResult<UploadProgress, unknown>
}

/** Stages `bytes` as the session's upload (begin, then send through the API). */
export const stage = async (
  facade: Uploads,
  token: SessionToken,
  {
    bytes = pdf,
    purpose = 'Original',
    fileName = 'flyer.pdf',
  }: { bytes?: Uint8Array; purpose?: UploadPurpose; fileName?: string } = {},
): Promise<UploadId> => {
  const ticket = Result.orThrow(await facade.beginUpload(token, purpose, nes(fileName), sizeOf(bytes)))
  await must(sendParts(ticket, bytes, async (part, body) => facade.receiveUpload(token, ticket.id, part, body)))
  return ticket.id
}

/** A payload claiming a freshly staged PDF of the session shopper. */
export const pdfPayload = async (
  sf: StorefrontFacade,
  token: SessionToken,
  { fileName, ...more }: { fileName?: string } & Partial<ArtworkUploadPayload> = {},
): Promise<ArtworkUploadPayload> =>
  ArtworkUploadPayload.make({
    file: { original: await stage(sf, token, fileName === undefined ? {} : { fileName }) },
    pageCount: 2,
    ...more,
  })
