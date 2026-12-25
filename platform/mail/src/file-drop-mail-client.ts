import { mkdir, writeFile } from 'node:fs/promises'
import { join, resolve } from 'node:path'
import { pathToFileURL } from 'node:url'
import { err, ok, Sha256 } from '@mpb/shared'
import type { Mailbox, MailClient, MailMessage } from './mail-client.ts'

/** `X-Notification-Id` (else the subject) reduced to characters safe in a file name. */
const fileId = (message: MailMessage): string =>
  (message.headers?.['X-Notification-Id']?.trim() || message.subject)
    .replace(/[^A-Za-z0-9._-]+/g, '_')
    .replace(/^_|_$/g, '') || 'mail'

/** `yyyyMMdd-HHmmss-SSS` (UTC). */
const stamp = () => new Date().toISOString().replace(/[-:Z]/g, '').replace(/[T.]/g, '-')

const base64 = (s: string) => Buffer.from(s, 'utf8').toString('base64')
/** RFC 2047 encoded-word for non-ASCII header text. */
const encodeWord = (s: string) => (/^[ -~]*$/.test(s) ? s : `=?UTF-8?B?${base64(s)}?=`)
const address = (m: Mailbox) => (m.name === undefined ? m.email : `${encodeWord(m.name)} <${m.email}>`)

/** Minimal RFC 5322 / MIME rendering (multipart/alternative, base64 bodies). */
const renderMime = (m: MailMessage, id: string): string => {
  const boundary = `=_mpb_${Sha256.ofText(id).slice(0, 8)}`
  const custom = Object.entries(m.headers ?? {}).sort(([a], [b]) => (a < b ? -1 : 1))
  const headers = [
    `From: ${address(m.from)}`,
    `To: ${address(m.to)}`,
    ...(m.replyTo ? [`Reply-To: ${m.replyTo}`] : []),
    `Subject: ${encodeWord(m.subject)}`,
    `Message-ID: <${id}@mpbuilder>`,
    ...custom.map(([name, value]) => `${name}: ${value}`),
    'MIME-Version: 1.0',
    `Content-Type: multipart/alternative; boundary="${boundary}"`,
  ]
  const part = (type: string, body: string) => [
    `--${boundary}`,
    `Content-Type: ${type}; charset=UTF-8`,
    'Content-Transfer-Encoding: base64',
    '',
    ...(base64(body).match(/.{1,76}/g) ?? ['']),
  ]
  return [...headers, '', ...part('text/plain', m.text), ...part('text/html', m.html), `--${boundary}--`, ''].join(
    '\r\n',
  )
}

/** Local-development `MailClient`: writes every mail into `dir` instead of sending it — `<time>-<id>.html` to open in a
 * browser (what the recipient would see) and `<time>-<id>.eml`, a complete MIME message any mail client opens — and logs
 * the HTML file's `file://` URI.
 */
export const createFileDropMailClient = (dir: string): MailClient => ({
  send: async message => {
    const id = fileId(message)
    const file = join(resolve(dir), `${stamp()}-${id}`)
    try {
      await mkdir(dir, { recursive: true })
      await writeFile(`${file}.html`, message.html)
      await writeFile(`${file}.eml`, renderMime(message, id))
    } catch (e) {
      return err({ message: `Cannot write mail to ${dir}: ${e}`, permanent: false })
    }
    console.warn(`[DEV E-MAIL] to=${message.to.email} "${message.subject}" → ${pathToFileURL(`${file}.html`)}`)
    return ok()
  },
})
