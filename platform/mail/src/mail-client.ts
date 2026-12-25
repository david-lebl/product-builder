import type { AsyncResult, EmailAddress } from '@mpb/shared'

/** An e-mail address with an optional human-readable display name. */
export type Mailbox = { email: EmailAddress; name?: string | undefined }

/** One outbound e-mail message (plain-text + HTML alternatives, plus optional custom headers). */
export type MailMessage = {
  from: Mailbox
  to: Mailbox
  replyTo?: EmailAddress | undefined
  subject: string
  text: string
  html: string
  headers?: Readonly<Record<string, string>> | undefined
}

/** Why a mail could not be handed off to the transport. `permanent` errors (e.g. SMTP 5xx) should not be retried. */
export type MailError = { message: string; permanent: boolean }

/** E-mail transport (SMTP, local file-drop, or a fake in tests). */
export type MailClient = { send(message: MailMessage): AsyncResult<void, MailError> }
