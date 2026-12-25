import { z } from 'zod'
import { type Brand, idType, stringType } from './newtype.ts'
import { err, ok, type Result } from './result.ts'

export const Language = Object.assign(z.enum(['En', 'Cs']), {
  code: (l: Language): 'en' | 'cs' => (l === 'En' ? 'en' : 'cs'),
  fromCode: (code: string): Result<Language, string> => {
    const c = code.trim().toLowerCase()
    return c === 'en' ? ok('En') : c === 'cs' ? ok('Cs') : err(`Unsupported language code: '${c}'`)
  },
})
export type Language = 'En' | 'Cs'

/** Text per language: `{ En: 'Paper', Cs: 'Papír' }`. */
export type LocalizedString = { En?: string | undefined; Cs?: string | undefined }
export const LocalizedString = Object.assign(z.object({ En: z.string().optional(), Cs: z.string().optional() }), {
  make: (en: string, cs?: string): LocalizedString => (cs === undefined ? { En: en } : { En: en, Cs: cs }),
  fromMap: (m: LocalizedString): Result<LocalizedString, string> =>
    m.En?.trim() || m.Cs?.trim() ? ok(m) : err('LocalizedString must contain at least one non-empty translation'),
  /** The text in `lang`, falling back to English, then to any translation. */
  text: (s: LocalizedString, lang: Language): string => s[lang] ?? s.En ?? s.Cs ?? '',
})

export type NonEmptyString = Brand<string, 'NonEmptyString'>
export const NonEmptyString = stringType<NonEmptyString>(raw => {
  const t = raw.trim()
  return t ? ok(t) : err('String must not be empty')
})

export type EmailAddress = Brand<string, 'EmailAddress'>
const emailType = stringType<EmailAddress>(raw => {
  const normalized = raw.trim().toLowerCase()
  return /^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(normalized) ? ok(normalized) : err(`Invalid email address: '${raw}'`)
})
export const EmailAddress = Object.assign(emailType, {
  unsafe: (raw: string): EmailAddress => raw.trim().toLowerCase() as EmailAddress,
})

export type Version = Brand<string, 'Version'>
export const Version = idType<Version>('Version')

/** Customer-facing production turnaround speed tier (used by ordering, pricing, manufacturing). */
export const ManufacturingSpeed = z.enum(['Express', 'Standard', 'Economy'])
export type ManufacturingSpeed = z.infer<typeof ManufacturingSpeed>

/** Commercial customer tier (owned by customers, referenced by pricing agreements). */
export const CustomerTier = z.enum(['Standard', 'Silver', 'Gold', 'Platinum'])
export type CustomerTier = z.infer<typeof CustomerTier>

/** Customer legal/commercial segment. */
export type CustomerSegment = 'Individual' | 'Business' | 'Agency'
export const CustomerSegment = Object.assign(z.enum(['Individual', 'Business', 'Agency']), {
  /** Companies (business customers and agencies), as opposed to individuals. */
  isB2b: (s: CustomerSegment): boolean => s !== 'Individual',
})

export const Address = z.object({
  street: NonEmptyString,
  city: NonEmptyString,
  postalCode: NonEmptyString,
  countryCode: NonEmptyString,
})
export type Address = z.infer<typeof Address>
