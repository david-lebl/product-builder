import {
  Address,
  type AsyncResult,
  absurd,
  type Brand,
  Durations,
  err,
  NonEmptyString,
  ok,
  Result,
  stringType,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'
import type { CompanyProfile, CustomerError } from './model.ts'

/** Strips all whitespace and upper-cases (`'cz 2707 4358'` → `'CZ27074358'`). */
const compact = (raw: string): string => raw.replace(/\s+/g, '').toUpperCase()

/** The mod-11 check digit of the first 7 IČO digits (weights 8…2). */
const checkDigit = (first7: string): number => {
  const sum = [...first7].reduce((acc, c, i) => acc + Number(c) * (8 - i), 0)
  return (11 - (sum % 11)) % 10 // remainder 0 → 1, remainder 1 → 0, otherwise 11 - remainder
}

/** A Czech company registration number (IČO): 8 digits, the last one a check digit. Whitespace is ignored on input. */
export type Ico = Brand<string, 'Ico'>
export const Ico = Object.assign(
  stringType<Ico>(raw => {
    const s = compact(raw)
    if (!/^[0-9]{8}$/.test(s)) return err(`IČO must have exactly 8 digits, got '${raw}'`)
    return checkDigit(s.slice(0, 7)) === Number(s[7]) ? ok(s) : err(`IČO '${s}' has an invalid check digit`)
  }),
  { unsafe: (raw: string): Ico => compact(raw) as Ico, checkDigit },
)

const isCzech = (countryCode: string): boolean => countryCode.trim().toUpperCase() === 'CZ'

/** A Czech VAT id (DIČ): `CZ` + 8 digits (legal entities; equals `CZ` + IČO) or 9–10 digits (natural persons). */
const validateDic = (raw: string): Result<string, string> => {
  const s = compact(raw)
  return /^CZ[0-9]{8,10}$/.test(s) ? ok(s) : err(`DIČ must be 'CZ' followed by 8–10 digits, got '${raw}'`)
}

const invalidIdentifier = (detail: string): CustomerError => ({ _tag: 'InvalidCompanyIdentifier', detail })

/** Normalisation & validation of Czech company identifiers (IČO, DIČ), shared by the write paths (registration,
 * profile edits, checkout) and the UI's instant form feedback. Only Czech companies (billing country `CZ`) are
 * validated: foreign registration and VAT numbers are kept as typed, without whitespace.
 */
export const CzechBusinessIds = {
  compact,
  isCzech,
  validateDic,

  /** The IČO a DIČ resolves to: only legal-entity DIČs, as a natural person's carries a birth number instead. */
  icoOfDic: (dic: string): Ico | undefined => {
    const s = compact(dic)
    return s.length === 10 && s.startsWith('CZ') ? Result.toOption(Ico.of(s.slice(2))) : undefined
  },

  /** Normalises a company profile's identifiers for its billing country; Czech ones must be valid. */
  normalizeProfile: (company: CompanyProfile, countryCode: string): Result<CompanyProfile, CustomerError> => {
    if (!isCzech(countryCode))
      return ok({
        ...company,
        registrationNumber: NonEmptyString.unsafe(compact(company.registrationNumber)),
        vatId: company.vatId && NonEmptyString.unsafe(compact(company.vatId)),
      })
    const ico = Ico.of(company.registrationNumber)
    if (!ico.ok) return err(invalidIdentifier(ico.error))
    const registrationNumber = NonEmptyString.unsafe(ico.value)
    if (company.vatId === undefined) return ok({ ...company, registrationNumber })
    const dic = validateDic(company.vatId)
    if (!dic.ok) return err(invalidIdentifier(dic.error))
    return ok({ ...company, registrationNumber, vatId: NonEmptyString.unsafe(dic.value) })
  },
}

/** A company as recorded in a public business registry (ARES). Pre-fills company details in forms: advisory data,
 * never a gate for registration or checkout.
 */
export const RegisteredCompany = z.object({
  registrationNumber: NonEmptyString,
  legalName: NonEmptyString,
  /** Present only when the company is a registered VAT payer. */
  vatId: NonEmptyString.optional(),
  /** The registered seat; absent when the registry holds no structured address. */
  address: Address.optional(),
  /** `false` when the company has been dissolved (still returned, so the form can warn). */
  active: z.boolean(),
})
export type RegisteredCompany = z.infer<typeof RegisteredCompany>

const companyLookupError = tagged(
  variant('InvalidIdentifier', { input: z.string(), reason: z.string() }),
  /** A natural person's DIČ (birth-number based): the registry can only be searched by IČO. */
  variant('NotResolvable', { input: z.string() }),
  variant('NotFound', { registrationNumber: z.string() }),
  variant('RegistryUnavailable', { detail: z.string() }),
)
export type CompanyLookupError = z.infer<typeof companyLookupError>
export const CompanyLookupError = Object.assign(companyLookupError, {
  message: (e: CompanyLookupError): string => {
    switch (e._tag) {
      case 'InvalidIdentifier':
        return `'${e.input}' is not a valid IČO or DIČ: ${e.reason}`
      case 'NotResolvable':
        return `DIČ '${e.input}' belongs to a natural person; search by IČO instead`
      case 'NotFound':
        return `No company with IČO '${e.registrationNumber}' is registered`
      case 'RegistryUnavailable':
        return `The company registry is unavailable: ${e.detail}`
      default:
        return absurd(e)
    }
  },
})

/** Outbound port: a public business registry, looked up by IČO. */
export type CompanyRegistry = { lookup(ico: Ico): AsyncResult<RegisteredCompany, CompanyLookupError> }

/** Parses user input, an IČO (`27074358`) or a legal-entity DIČ (`CZ27074358`), into the IČO to look up. */
const parseQuery = (input: string): Result<Ico, CompanyLookupError> => {
  const invalid = (reason: string): CompanyLookupError => ({ _tag: 'InvalidIdentifier', input, reason })
  const s = compact(input)
  if (!s.startsWith('CZ')) return Result.mapError(Ico.of(s), invalid)
  const dic = validateDic(s)
  if (!dic.ok) return err(invalid(dic.error))
  if (dic.value.length > 10) return err({ _tag: 'NotResolvable', input: dic.value })
  return Result.mapError(Ico.of(dic.value.slice(2)), invalid)
}

export const CompanyRegistry = {
  parseQuery,

  /** Looks up a company by IČO or DIČ typed by a user. */
  lookupQuery: async (registry: CompanyRegistry, input: string): AsyncResult<RegisteredCompany, CompanyLookupError> => {
    const ico = parseQuery(input)
    return ico.ok ? registry.lookup(ico.value) : ico
  },

  /** A fixed set of companies (tests, offline demo). */
  inMemory: (companies: readonly RegisteredCompany[]): CompanyRegistry => {
    const byIco = new Map<string, RegisteredCompany>(companies.map(c => [c.registrationNumber, c]))
    return {
      lookup: async ico =>
        Result.fromOption(byIco.get(ico), () => ({ _tag: 'NotFound' as const, registrationNumber: ico })),
    }
  },

  /** Answers from `primary`, asking `secondary` for the companies `primary` does not know (e.g. demo fixtures in front
   * of the real registry).
   */
  orElse: (primary: CompanyRegistry, secondary: CompanyRegistry): CompanyRegistry => ({
    lookup: async ico => {
      const r = await primary.lookup(ico)
      return !r.ok && r.error._tag === 'NotFound' ? secondary.lookup(ico) : r
    },
  }),

  /** Caches found / not-found answers for `ttl` ms (outages are never cached), keeping at most `maxEntries` (the oldest
   * are evicted first).
   */
  cached: (underlying: CompanyRegistry, ttl = Durations.hours(6), maxEntries = 1000): CompanyRegistry => {
    // Insertion order is age order: a refreshed entry is deleted before it is stored again.
    const cache = new Map<Ico, { at: number; answer: Result<RegisteredCompany, CompanyLookupError> }>()
    return {
      lookup: async ico => {
        const now = Date.now()
        const hit = cache.get(ico)
        if (hit && now < hit.at + ttl) return hit.answer
        const answer = await underlying.lookup(ico)
        if (!answer.ok && answer.error._tag === 'RegistryUnavailable') return answer
        cache.delete(ico)
        for (const [key, entry] of cache) {
          if (cache.size < maxEntries && now < entry.at + ttl) break
          cache.delete(key)
        }
        cache.set(ico, { at: now, answer })
        return answer
      },
    }
  },
}
