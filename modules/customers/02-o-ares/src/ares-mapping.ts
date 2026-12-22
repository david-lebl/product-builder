import type { RegisteredCompany } from '@mpb/customers-core'
import { type Address, err, NonEmptyString, ok, Result } from '@mpb/shared'
import { z } from 'zod'

const text = z.string().nullish()
const int = z.int().nullish()

/** An ARES `AdresaEkonomickehoSubjektu` (registered seat). */
const AresSeat = z.object({
  kodStatu: text,
  nazevObce: text,
  nazevMestskehoObvodu: text,
  nazevCastiObce: text,
  nazevUlice: text,
  cisloDomovni: int,
  cisloOrientacni: int,
  cisloOrientacniPismeno: text,
  psc: int,
})
type AresSeat = z.infer<typeof AresSeat>

/** The subset of an ARES `EkonomickySubjekt` the storefront uses (unknown fields are ignored). */
const AresSubject = z.object({
  ico: z.string(),
  obchodniJmeno: z.string(),
  dic: text,
  sidlo: AresSeat.nullish(),
  datumZaniku: text,
})

const clean = (s: string | null | undefined): string | undefined => s?.trim() || undefined

/** Street = street (or village part) + `č.p./č.o.`; Prague districts keep their number (`Praha 4`). */
const toAddress = (seat: AresSeat): Address | undefined => {
  const municipality = clean(seat.nazevObce)
  if (municipality === undefined) return undefined
  const district = clean(seat.nazevMestskehoObvodu)
  const city = district?.startsWith(`${municipality} `) ? district : municipality
  const { cisloDomovni: house, cisloOrientacni: orientation, psc } = seat
  if (psc == null || psc <= 0 || psc > 99999) return undefined
  const number = orientation == null ? house : `${house}/${orientation}${clean(seat.cisloOrientacniPismeno) ?? ''}`
  const base = clean(seat.nazevUlice) ?? clean(seat.nazevCastiObce) ?? city
  return {
    street: NonEmptyString.unsafe(house == null ? base : `${base} ${number}`),
    city: NonEmptyString.unsafe(city),
    postalCode: NonEmptyString.unsafe(String(psc).padStart(5, '0')),
    countryCode: NonEmptyString.unsafe((clean(seat.kodStatu) ?? 'CZ').toUpperCase()),
  }
}

const parseJson = (json: string): Result<unknown, string> => {
  try {
    return ok(JSON.parse(json))
  } catch (e) {
    return err(String(e))
  }
}

/** Maps ARES JSON onto `RegisteredCompany`. */
export const AresMapping = {
  decode: (json: string): Result<RegisteredCompany, string> => {
    const raw = parseJson(json)
    if (!raw.ok) return raw
    const parsed = AresSubject.safeParse(raw.value)
    if (!parsed.success) return err(z.prettifyError(parsed.error))
    const s = parsed.data
    const registrationNumber = NonEmptyString.of(s.ico)
    if (!registrationNumber.ok) return registrationNumber
    const legalName = NonEmptyString.of(s.obchodniJmeno.replace(/\s+/g, ' '))
    if (!legalName.ok) return legalName
    return ok({
      registrationNumber: registrationNumber.value,
      legalName: legalName.value,
      vatId: Result.toOption(NonEmptyString.of(s.dic ?? '')),
      address: s.sidlo ? toAddress(s.sidlo) : undefined,
      active: clean(s.datumZaniku) === undefined,
    })
  },
}
