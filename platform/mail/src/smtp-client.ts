import { err, ok } from '@mpb/shared'
import { createTransport } from 'nodemailer'
import type { Mailbox, MailClient, MailError } from './mail-client.ts'

/** How the connection to the SMTP server is secured:
 *   - `StartTls`: plain connection upgraded with STARTTLS (required) — port 587, the usual submission setup;
 *   - `Tls`: TLS from the first byte ("SMTPS") — port 465;
 *   - `Plain`: no encryption — only for a local catcher such as Mailpit (port 1025).
 */
export type SmtpSecurity = 'StartTls' | 'Tls' | 'Plain'
export const SmtpSecurity = {
  defaultPort: (s: SmtpSecurity): number => ({ StartTls: 587, Tls: 465, Plain: 25 })[s],
}

export type SmtpConfig = {
  host: string
  /** Default: the conventional port of `security`. */
  port?: number | undefined
  /** Default `StartTls`. */
  security?: SmtpSecurity | undefined
  username?: string | undefined
  password?: string | undefined
  /** Connect / greeting / socket timeout in milliseconds (default 20 s). */
  timeout?: number | undefined
}
const securityOf = (c: SmtpConfig): SmtpSecurity => c.security ?? 'StartTls'
const portOf = (c: SmtpConfig): number => c.port ?? SmtpSecurity.defaultPort(securityOf(c))
export const SmtpConfig = {
  /** For logs: hides the password. */
  show: (c: SmtpConfig): string =>
    `SmtpConfig(${c.host}:${portOf(c)}, ${securityOf(c)}, user=${c.username ?? '-'}, ` +
    `password=${c.password === undefined ? '-' : '***'})`,
}

const address = (m: Mailbox) => (m.name === undefined ? m.email : { name: m.name, address: m.email })

/** Only a 5xx reply to the recipient or the message itself is permanent; connection problems, 4xx replies and
 * authentication failures are transient. The server's own reply ("550 5.1.1 no such user") is the message when there
 * is one.
 */
const classify = (cause: unknown): MailError => {
  const e = cause as Error & { code?: string; response?: string; responseCode?: number }
  const what = e.response?.trim() || e.message?.trim() || String(cause)
  if (e.code === 'EAUTH') return { message: `SMTP authentication failed: ${what}`, permanent: false }
  const refused = e.code === 'EENVELOPE' || e.code === 'EMESSAGE'
  const code = e.responseCode ?? 0
  return { message: `SMTP: ${what}`, permanent: refused && code >= 500 && code < 600 }
}

/** Production mail delivery over SMTP: one `multipart/alternative` message (text + HTML) per connection. */
export function createSmtpClient(config: SmtpConfig): MailClient {
  const security = securityOf(config)
  const timeout = config.timeout ?? 20_000
  const transport = createTransport({
    host: config.host,
    port: portOf(config),
    secure: security === 'Tls',
    requireTLS: security === 'StartTls',
    ignoreTLS: security === 'Plain',
    connectionTimeout: timeout,
    greetingTimeout: timeout,
    socketTimeout: timeout,
    ...(config.username !== undefined && { auth: { user: config.username, pass: config.password ?? '' } }),
    // Message content is data: it must never make the server read files or fetch URLs.
    disableFileAccess: true,
    disableUrlAccess: true,
  })
  return {
    send: async message => {
      try {
        await transport.sendMail({
          from: address(message.from),
          to: address(message.to),
          replyTo: message.replyTo,
          subject: message.subject,
          text: message.text,
          html: message.html,
          headers: { ...message.headers },
        })
        return ok()
      } catch (cause) {
        return err(classify(cause))
      }
    },
  }
}
