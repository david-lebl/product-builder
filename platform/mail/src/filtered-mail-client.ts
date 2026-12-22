import { ok } from '@mpb/shared'
import type { MailClient } from './mail-client.ts'

/** Forwards only mails whose recipient address ends with one of the case-insensitive `allowedSuffixes` (`@company.cz`,
 * `tester@gmail.com`); others are logged and dropped, so staging can use real SMTP without risking delivery to seeded or
 * external addresses. An empty (or blank) list returns `delegate` itself.
 */
export function createFilteredMailClient(delegate: MailClient, allowedSuffixes: readonly string[]): MailClient {
  const suffixes = [...new Set(allowedSuffixes.map(s => s.trim().toLowerCase()).filter(Boolean))]
  if (suffixes.length === 0) return delegate
  return {
    send: async message => {
      const to = message.to.email
      if (suffixes.some(s => to.toLowerCase().endsWith(s))) return delegate.send(message)
      console.info(
        `Mail suppressed by recipient allowlist (to=${to}, subject=${message.subject}, ` +
          `allowedSuffixes=${suffixes.join(',')})`,
      )
      return ok()
    },
  }
}
