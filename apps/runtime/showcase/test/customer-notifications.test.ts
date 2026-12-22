import type { NotificationId, OutboundNotification, RenderedMessage } from '@mpb/notifications-core'
import { createEmailNotificationRenderer } from '@mpb/notifications-templates'
import { ArtworkId, OrderId } from '@mpb/shared'
import { CheckoutSource } from '@mpb/storefront-api'
import { describe, expect, it } from 'vitest'
import {
  address,
  cardItem,
  checkoutCmd,
  createRuntime,
  defined,
  demoCustomerEmail,
  individual,
  loginStaff,
  must,
  nes,
} from './support.ts'

/** Storefront checkout and backoffice actions → domain events → outbox → sender. */
const createRecordingRuntime = async () => {
  const mails: OutboundNotification[] = []
  const runtime = await createRuntime({
    notificationRenderer: createEmailNotificationRenderer({
      shopName: 'PrintCraft Studio',
      storefrontUrl: 'https://shop.test',
    }),
    notificationSender: {
      send: async n => {
        mails.push(n)
        return { ok: true, value: undefined }
      },
    },
  })
  return { ...runtime, mails, admin: await loginStaff(runtime.backoffice) }
}

const emailOf = (n: OutboundNotification | undefined): Extract<RenderedMessage, { _tag: 'Email' }> => {
  const { message } = defined(n)
  if (message._tag !== 'Email') throw new Error(`Expected an e-mail, got ${message._tag}`)
  return message
}

describe('customer notifications', () => {
  it('follow a guest order through the steps the customer cares about, in their language', async () => {
    const { storefront, backoffice, notifications, mails, admin } = await createRecordingRuntime()
    const guest = await storefront.startSession()
    const { order } = await must(
      storefront.submitCheckout(
        guest.session.token,
        checkoutCmd(
          CheckoutSource.QuickSingleLine(cardItem('cfg-mail')),
          individual('Emma Brown', 'emma@example.com', { language: 'En' }),
          { billingAddress: address('Spálená 12', 'Praha', '11000') },
        ),
      ),
    )
    await must(backoffice.acceptOrder(admin, order.id))
    await must(backoffice.confirmOrderPayment(admin, order.id))
    await must(backoffice.putOrderOnHold(admin, order.id, nes('Which paper finish do you prefer?')))
    await must(backoffice.resumeOrderFromHold(admin, order.id))
    await must(backoffice.advanceOrderStage(admin, order.id, { _tag: 'InProduction' }))
    await must(backoffice.advanceOrderStage(admin, order.id, { _tag: 'ReadyForDispatch' }))
    await must(backoffice.advanceOrderStage(admin, order.id, { _tag: 'Completed' }))

    // Mails sent in the same millisecond tie in the log, so the order is the sender's.
    const log = await notifications.listForOrder(order.id)
    const kindOf = (id: NotificationId) => log.find(n => n.id === id)?.kind
    expect(mails.map(m => kindOf(m.id))).toEqual([
      'OrderReceived',
      'OrderAccepted',
      'PaymentReceived',
      'OrderOnHold',
      'OrderResumed',
      'ReadyForPickup',
    ])
    expect(log).toHaveLength(mails.length)
    for (const n of log) expect(n).toMatchObject({ status: 'Sent', recipient: { language: 'En' } })
    for (const m of mails) expect(m.recipient.address).toMatchObject({ _tag: 'Email', address: 'emma@example.com' })

    const received = emailOf(mails[0])
    expect(received.subject).toBe(`We received your order ${order.orderNumber} | PrintCraft Studio`)
    for (const text of ['Variable symbol', 'Account (IBAN)', 'Keep this e-mail']) expect(received.text).toContain(text)
    // Guests have no account: every mail links to the order's own page instead.
    for (const mail of mails) {
      expect(emailOf(mail).text).toContain(`https://shop.test/#/order/${defined(order.accessKey)}`)
      expect(emailOf(mail).text).not.toContain('#/account')
    }
    expect(emailOf(mails[3]).text).toContain('Which paper finish do you prefer?')
    expect(emailOf(mails.at(-1)).subject).toContain('ready for pickup')
  })

  it('of courier dispatch, cancellation and artwork review reach the right customers', async () => {
    const { backoffice, notifications, mails, admin } = await createRecordingRuntime()
    const courier = OrderId.unsafe('ord-seed-0904') // English customer, courier, in production
    await must(backoffice.advanceOrderStage(admin, courier, { _tag: 'ReadyForDispatch' }))
    await must(backoffice.advanceOrderStage(admin, courier, { _tag: 'Dispatched' }))
    await must(backoffice.cancelOrder(admin, OrderId.unsafe('ord-seed-0903'), nes('Duplicate of ORD-2026-0902')))
    await must(
      backoffice.requestArtworkChanges(admin, ArtworkId.unsafe('art-seed-0901'), nes('Please add 3 mm bleed.')),
    )
    await must(backoffice.rejectArtwork(admin, ArtworkId.unsafe('art-seed-0902'), nes('This is a different product.')))

    const recent = await notifications.listRecent()
    const logged = (id: NotificationId) => defined(recent.find(n => n.id === id))
    expect(mails.map(m => [logged(m.id).kind, logged(m.id).orderId])).toEqual([
      ['OrderDispatched', 'ord-seed-0904'],
      ['OrderCancelled', 'ord-seed-0903'],
      ['ArtworkChangesRequested', 'ord-seed-0901'],
      ['ArtworkRejected', 'ord-seed-0902'],
    ])
    const [dispatched, cancelled, changes, rejected] = mails
    expect(dispatched?.recipient.address).toMatchObject({ address: 'marie@graphicdesign.cz' })
    expect(emailOf(dispatched).subject).toContain('is on its way')
    expect(emailOf(dispatched).text, 'registered customers get a link').toContain('https://shop.test/#/account')
    expect(emailOf(cancelled).subject).toContain('byla zrušena')
    expect(emailOf(cancelled).text).toContain('Duplicate of ORD-2026-0902')
    expect(changes?.recipient.address).toMatchObject({ address: 'lukas.dvorak@email.cz' })
    expect(emailOf(changes).text).toContain('Please add 3 mm bleed.')
    expect(emailOf(changes).text, 'guests upload the corrected file on their order page').toContain(
      'Nahrát upravený soubor: https://shop.test/#/order/demo-guest-order-0901',
    )
    expect(emailOf(rejected).text).toContain('This is a different product.')
  })

  it('are not sent for staff-only changes', async () => {
    const { backoffice, mails, admin } = await createRecordingRuntime()
    await must(backoffice.addOrderInternalNote(admin, OrderId.unsafe('ord-seed-0901'), nes('Check the paper stock')))
    await must(backoffice.advanceOrderStage(admin, OrderId.unsafe('ord-seed-0904'), { _tag: 'ReadyForDispatch' }))
    expect(mails).toEqual([])
  })

  it('e-mail sign-in codes in the requested language without storing them in the outbox', async () => {
    const { storefront, otpInbox, notifications, mails } = await createRecordingRuntime()
    const identifier = { _tag: 'Email', email: demoCustomerEmail } as const
    const cs = await must(storefront.requestCustomerOtp(identifier, 'Cs'))
    const en = await must(storefront.requestCustomerOtp(identifier, 'En'))

    expect(mails).toHaveLength(2)
    for (const m of mails) {
      expect(m.kind).toBe('LoginOtp')
      expect(m.recipient.address).toMatchObject({ address: demoCustomerEmail })
    }
    const [csMail, enMail] = mails.map(emailOf)
    expect(csMail?.subject).toContain('přihlašovací kód')
    expect(csMail?.text).toContain(defined(await otpInbox.codeFor(cs.challengeId)))
    expect(enMail?.subject).toContain('sign-in code')
    expect(enMail?.text).toContain(defined(await otpInbox.codeFor(en.challengeId)))
    expect(await notifications.listRecent(), 'codes never reach the persistent outbox').toEqual([])
  })
})
