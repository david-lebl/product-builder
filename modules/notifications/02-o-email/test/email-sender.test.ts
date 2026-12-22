import { NotificationId, type OutboundNotification } from '@mpb/notifications-core'
import type { MailClient, MailError, MailMessage } from '@mpb/platform-mail'
import { EmailAddress, err, NonEmptyString, ok } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { createEmailNotificationSender, type EmailEnvelopeConfig } from '../src/index.ts'

function recordingClient(failure?: MailError): { client: MailClient; sent: MailMessage[] } {
  const sent: MailMessage[] = []
  const client: MailClient = {
    send: async message => {
      sent.push(message)
      return failure ? err(failure) : ok()
    },
  }
  return { client, sent }
}

const notification: OutboundNotification = {
  id: NotificationId.unsafe('order/ord-7/status/Accepted/1/email'),
  kind: 'OrderAccepted',
  recipient: {
    name: '  Jana Nováková  ',
    language: 'Cs',
    address: { _tag: 'Email', address: EmailAddress.unsafe('jana@example.cz') },
  },
  message: {
    _tag: 'Email',
    subject: 'Objednávka ORD-7 přijata',
    text: 'Dobrý den, objednávka byla přijata.',
    html: '<p>Dobrý den, objednávka byla přijata.</p>',
  },
}

describe('EmailNotificationSender', () => {
  it('translates a notification to a MailMessage with the envelope and X-Notification-Id', async () => {
    const { client, sent } = recordingClient()
    const envelope: EmailEnvelopeConfig = {
      from: { email: EmailAddress.unsafe('orders@shop.test'), name: 'PrintCraft' },
      replyTo: EmailAddress.unsafe('support@shop.test'),
    }
    expect((await createEmailNotificationSender(client, envelope).send(notification)).ok).toBe(true)
    expect(sent).toEqual([
      {
        from: envelope.from,
        to: { email: 'jana@example.cz', name: 'Jana Nováková' },
        replyTo: 'support@shop.test',
        subject: 'Objednávka ORD-7 přijata',
        text: 'Dobrý den, objednávka byla přijata.',
        html: '<p>Dobrý den, objednávka byla přijata.</p>',
        headers: { 'X-Notification-Id': 'order/ord-7/status/Accepted/1/email' },
      },
    ])
  })

  it('omits a blank recipient name', async () => {
    const { client, sent } = recordingClient()
    const blank = { ...notification, recipient: { ...notification.recipient, name: '   ' } }
    expect((await createEmailNotificationSender(client).send(blank)).ok).toBe(true)
    expect(sent[0]!.to.name).toBeUndefined()
  })

  it.each([
    { message: '550 no such user', permanent: true },
    { message: '451 try again', permanent: false },
  ])('maps MailError "$message" keeping its permanence', async failure => {
    expect(await createEmailNotificationSender(recordingClient(failure).client).send(notification)).toEqual(
      err(failure),
    )
  })

  it('rejects a non-email recipient or payload permanently without calling the MailClient', async () => {
    const { client, sent } = recordingClient()
    const sender = createEmailNotificationSender(client)
    const message: OutboundNotification['message'] = { _tag: 'Sms', text: 'Objednávka přijata' }
    const sms: OutboundNotification = {
      ...notification,
      recipient: {
        name: 'Jana',
        language: 'Cs',
        address: { _tag: 'Sms', phone: NonEmptyString.unsafe('+420123456789') },
      },
      message,
    }
    for (const n of [sms, { ...notification, message }])
      expect(await sender.send(n)).toMatchObject({ ok: false, error: { permanent: true } })
    expect(sent).toEqual([])
  })
})
