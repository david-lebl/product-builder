import { mkdtemp, readdir, readFile, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { EmailAddress, ok, Result } from '@mpb/shared'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  createFileDropMailClient,
  createFilteredMailClient,
  createSmtpClient,
  type MailClient,
  type MailMessage,
  SmtpConfig,
} from '../src/index.ts'
import { startFakeSmtp } from './fake-smtp.ts'

const message: MailMessage = {
  from: { email: EmailAddress.unsafe('orders@shop.test'), name: 'PrintCraft Studio' },
  to: { email: EmailAddress.unsafe('jana@example.cz'), name: 'Jana Nováková' },
  replyTo: EmailAddress.unsafe('help@shop.test'),
  subject: 'Objednávka ORD-2026-0007 byla pozastavena',
  text: 'Dobrý den,\n\nPotvrďte prosím barvu.',
  html: '<p>Dobrý den,</p><p>Potvrďte prosím barvu.</p>',
  headers: { 'X-Notification-Id': 'order/ord-7/status/OnHold/1', 'X-Custom-Trace': 'trace-42' },
}

beforeEach(() => {
  vi.spyOn(console, 'warn').mockImplementation(() => {})
  vi.spyOn(console, 'info').mockImplementation(() => {})
})
afterEach(() => {
  vi.restoreAllMocks()
})

describe('SMTP client', () => {
  const client = (port: number, extra: Partial<SmtpConfig> = {}) =>
    createSmtpClient({ host: '127.0.0.1', port, security: 'Plain', timeout: 5000, ...extra })
  const sendVia = async (replies: Record<string, string>, extra?: Partial<SmtpConfig>) => {
    const smtp = await startFakeSmtp(replies)
    const result = await client(smtp.port, extra).send(message)
    await smtp.close()
    return { ...smtp, result }
  }

  it('delivers one multipart/alternative message with custom headers to the recipient', async () => {
    const { commands, messages, result } = await sendVia({})
    expect(result).toEqual(ok())
    expect(commands.find(c => c.startsWith('MAIL'))).toMatch(/^MAIL FROM:<orders@shop\.test>/i)
    expect(commands.find(c => c.startsWith('RCPT'))).toMatch(/^RCPT TO:<jana@example\.cz>/i)
    expect(messages).toHaveLength(1)
    // Header names are case-insensitive (nodemailer writes `X-Notification-ID`).
    for (const expected of [
      'multipart/alternative',
      'Reply-To: help@shop.test',
      'X-Notification-Id: order/ord-7/status/OnHold/1',
      'X-Custom-Trace: trace-42',
      'Subject: =?UTF-8?',
      'Content-Type: text/plain',
      'Content-Type: text/html',
    ])
      expect(messages[0]!.toLowerCase()).toContain(expected.toLowerCase())
  })

  it.each([
    ['a 5xx recipient rejection', { RCPT: '550 5.1.1 no such user' }, true, 'SMTP: 550 5.1.1 no such user'],
    ['a 4xx recipient rejection', { RCPT: '451 4.3.0 try again later' }, false, 'SMTP: 451 4.3.0 try again later'],
    ['a 5xx message rejection', { BODY: '554 5.7.1 spam' }, true, 'SMTP: 554 5.7.1 spam'],
  ])('%s: permanent only when the server says so', async (_, replies, permanent, text) => {
    expect((await sendVia(replies)).result).toEqual({ ok: false, error: { permanent, message: text } })
  })

  it('a refused login is transient (a configuration problem, not a bad message)', async () => {
    const { result } = await sendVia({ AUTH: '535 5.7.8 bad credentials' }, { username: 'u', password: 'p' })
    expect(result).toMatchObject({
      error: { permanent: false, message: 'SMTP authentication failed: 535 5.7.8 bad credentials' },
    })
  })

  it('StartTls refuses a server that cannot encrypt', async () => {
    const { messages, result } = await sendVia({}, { security: 'StartTls' })
    expect(result).toMatchObject({ ok: false, error: { permanent: false } })
    expect(messages).toEqual([])
  })

  it('an unreachable server is a transient failure', async () => {
    const { port, close } = await startFakeSmtp()
    await close()
    expect(await client(port).send(message)).toMatchObject({ ok: false, error: { permanent: false } })
  })

  it('never prints the password', () => {
    expect(SmtpConfig.show({ host: 'relay', username: 'u', password: 'secret' })).toBe(
      'SmtpConfig(relay:587, StartTls, user=u, password=***)',
    )
  })
})

describe('file-drop client', () => {
  const drop = async (m: MailMessage) => {
    const dir = join(await mkdtemp(join(tmpdir(), 'mail-drop-')), 'nested')
    expect(await createFileDropMailClient(dir).send(m)).toEqual(ok())
    const files = (await readdir(dir)).sort()
    const contents = await Promise.all(files.map(f => readFile(join(dir, f), 'utf8')))
    return { names: files.map(f => f.replace(/^\d{8}-\d{6}-\d{3}-/, '')), contents }
  }

  it('writes the HTML and a MIME .eml with both alternatives, named by X-Notification-Id', async () => {
    const { names, contents } = await drop(message)
    const [eml, html] = contents as [string, string]
    expect(names).toEqual(['order_ord-7_status_OnHold_1.eml', 'order_ord-7_status_OnHold_1.html'])
    expect(html).toBe(message.html)
    for (const expected of [
      'To: =?UTF-8?B?',
      'Reply-To: help@shop.test',
      'X-Notification-Id: order/ord-7/status/OnHold/1',
      `Subject: =?UTF-8?B?${Buffer.from(message.subject).toString('base64')}?=`,
      'Content-Type: text/plain; charset=UTF-8',
      'Content-Type: text/html; charset=UTF-8',
    ])
      expect(eml).toContain(expected)
    const bodies = eml
      .split('Content-Transfer-Encoding: base64\r\n\r\n')
      .slice(1)
      .map(p => Buffer.from(p.split('\r\n--')[0]!, 'base64').toString('utf8'))
    expect(bodies).toEqual([message.text, message.html])
    expect(console.warn).toHaveBeenCalledWith(expect.stringMatching(/^\[DEV E-MAIL\] to=jana@example\.cz .*file:\/\//))
  })

  it('falls back to the sanitized subject without an X-Notification-Id header', async () => {
    const { names } = await drop({ ...message, subject: 'Order #42 Ready!', headers: undefined })
    expect(names).toEqual(['Order_42_Ready.eml', 'Order_42_Ready.html'])
  })

  it('reports an unusable directory', async () => {
    const file = join(await mkdtemp(join(tmpdir(), 'mail-drop-')), 'file')
    await writeFile(file, '')
    expect(await createFileDropMailClient(join(file, 'x')).send(message)).toMatchObject({
      error: { permanent: false, message: expect.stringContaining('Cannot write mail to') },
    })
  })
})

describe('filtered client', () => {
  const recording = () => {
    const sent: string[] = []
    const client: MailClient = {
      send: async m => {
        sent.push(m.to.email)
        return ok()
      },
    }
    return { client, sent }
  }

  it('forwards matching recipients (case-insensitive) and silently drops the others', async () => {
    const { client, sent } = recording()
    const filtered = createFilteredMailClient(client, [' @Company.CZ ', 'tester@gmail.com'])
    for (const to of ['Alice@company.cz', 'TESTER@GMAIL.COM', 'jan@printshoppro.cz', 'other@gmail.com'])
      Result.orThrow(await filtered.send({ ...message, to: { email: EmailAddress.unsafe(to) } }))
    expect(sent).toEqual(['alice@company.cz', 'tester@gmail.com'])
  })

  it('returns the delegate itself when the allowlist is empty or blank', () => {
    const { client } = recording()
    expect(createFilteredMailClient(client, [])).toBe(client)
    expect(createFilteredMailClient(client, [' ', ''])).toBe(client)
  })
})
