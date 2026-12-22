import { type EmailAddress, Sha256 } from '@mpb/shared'

const hash = (secret: string, salt: string): string => Sha256.ofText(`${salt}:${secret}`)

/** Compares without leaking the position of the first difference through timing. */
const constantTimeEquals = (a: string, b: string): boolean => {
  if (a.length !== b.length) return false
  let diff = 0
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i)
  return diff === 0
}

/** Salted SHA-256 (lowercase hex of `<salt>:<secret>`) for passwords and one-time codes. */
export const SecretHasher = {
  hash,
  verify: (secret: string, salt: string, expectedHash: string): boolean =>
    constantTimeEquals(hash(secret, salt), expectedHash),
}

/** `jan@example.cz` → `ja***@example.cz`. */
export const maskEmail = (email: EmailAddress): string => {
  const at = email.indexOf('@')
  return at > 0 ? `${email.slice(0, at > 2 ? 2 : 1)}***${email.slice(at)}` : '***'
}
