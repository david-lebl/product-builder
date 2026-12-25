import { type CompanyLookupError, CompanyRegistry, CzechBusinessIds, Ico } from '@mpb/customers-core'
import { err, Result } from '@mpb/shared'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AresMapping, createAresCompanyRegistry } from '../src/index.ts'

// Trimmed real ARES answer (GET /ekonomicke-subjekty/27074358), unknown fields kept on purpose.
const assecoJson = `{"ico":"27074358","obchodniJmeno":"Asseco Central Europe, a.s.","sidlo":{"kodStatu":"CZ","nazevStatu":"Česká republika",
"kodKraje":19,"nazevKraje":"Hlavní město Praha","nazevObce":"Praha","nazevMestskehoObvodu":"Praha 4",
"nazevMestskeCastiObvodu":"Praha 4","nazevUlice":"Budějovická","cisloDomovni":778,"nazevCastiObce":"Michle",
"cisloOrientacni":3,"cisloOrientacniPismeno":"a","psc":14000,"textovaAdresa":"Budějovická 778/3a, Michle, 14000 Praha 4",
"standardizaceAdresy":true,"typCisloDomovni":1},"pravniForma":"121","financniUrad":"004","datumVzniku":"2003-08-06",
"dic":"CZ27074358","icoId":"27074358","czNace":["62"],"seznamRegistraci":{"stavZdrojeDph":"AKTIVNI"}}`

// A village seat without streets, a dissolved company and no VAT registration.
const villageJson = `{"ico":"11009900","obchodniJmeno":"Statek   Dolní Lhota s.r.o.","datumZaniku":"2024-01-31",
"sidlo":{"kodStatu":"CZ","nazevObce":"Dolní Lhota","nazevCastiObce":"Horní Lhota","cisloDomovni":12,"psc":7901}}`

const answers = (byIco: Record<string, [status: number, body: string]>) => async (url: string) => {
  const [status, body] = byIco[url.split('/').at(-1)!] ?? [404, '{}']
  return new Response(body, { status })
}
const failing = async (): Promise<Response> => {
  throw new Error('connection refused')
}
const failure = (error: Partial<CompanyLookupError>) => ({ ok: false, error })
const lookup = CompanyRegistry.lookupQuery

describe('AresMapping', () => {
  it('maps a Prague company with house / orientation numbers and VAT id', () => {
    expect(Result.orThrow(AresMapping.decode(assecoJson))).toEqual({
      registrationNumber: '27074358',
      legalName: 'Asseco Central Europe, a.s.',
      vatId: 'CZ27074358',
      active: true,
      address: { street: 'Budějovická 778/3a', city: 'Praha 4', postalCode: '14000', countryCode: 'CZ' },
    })
  })

  it('maps a village seat (no street), pads the postal code and flags dissolution', () => {
    expect(Result.orThrow(AresMapping.decode(villageJson))).toEqual({
      registrationNumber: '11009900',
      legalName: 'Statek Dolní Lhota s.r.o.',
      active: false,
      address: { street: 'Horní Lhota 12', city: 'Dolní Lhota', postalCode: '07901', countryCode: 'CZ' },
    })
  })
})

describe('ARES company registry', () => {
  const registry = createAresCompanyRegistry({
    fetch: answers({ '27074358': [200, assecoJson], '12345601': [500, 'oops'], '87654326': [404, '{}'] }),
  })

  it('finds a company by IČO and by legal-entity DIČ', async () => {
    const byIco = await lookup(registry, ' 270 74 358 ')
    expect(byIco).toMatchObject({ ok: true, value: { legalName: 'Asseco Central Europe, a.s.' } })
    expect(await lookup(registry, 'cz27074358')).toEqual(byIco)
  })

  it('reports not-found, invalid input, natural-person DIČs and outages', async () => {
    expect(await lookup(registry, '87654326')).toEqual(failure({ _tag: 'NotFound', registrationNumber: '87654326' }))
    expect(await lookup(registry, '27074359')).toMatchObject(failure({ _tag: 'InvalidIdentifier' }))
    expect(await lookup(registry, '1234')).toMatchObject(failure({ _tag: 'InvalidIdentifier' }))
    expect(await lookup(registry, 'CZ8001011234')).toEqual(failure({ _tag: 'NotResolvable', input: 'CZ8001011234' }))
    expect(await lookup(registry, '12345601')).toEqual(
      failure({ _tag: 'RegistryUnavailable', detail: 'ARES answered HTTP 500' }),
    )
    expect(await lookup(createAresCompanyRegistry({ fetch: failing }), '27074358')).toEqual(
      failure({ _tag: 'RegistryUnavailable', detail: 'Error: connection refused' }),
    )
  })

  it('gives up after the timeout and reports unreadable answers', async () => {
    const hanging = (_: string, { signal }: RequestInit) =>
      new Promise<Response>((_, reject) => signal!.addEventListener('abort', () => reject(signal!.reason)))
    expect(await lookup(createAresCompanyRegistry({ fetch: hanging, timeout: 10 }), '27074358')).toEqual(
      failure({ _tag: 'RegistryUnavailable', detail: 'ARES did not answer in time' }),
    )
    const broken = createAresCompanyRegistry({ fetch: answers({ '27074358': [200, '<html>'] }) })
    expect(await lookup(broken, '27074358')).toMatchObject(failure({ _tag: 'RegistryUnavailable' }))
  })
})

describe('CompanyRegistry combinators', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  it('cached answers repeat lookups without asking again (outages are not cached)', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: 0 })
    let down = false
    const underlying = vi.fn(async (ico: Ico) =>
      err<CompanyLookupError>(
        down ? { _tag: 'RegistryUnavailable', detail: 'down' } : { _tag: 'NotFound', registrationNumber: ico },
      ),
    )
    const cached = CompanyRegistry.cached({ lookup: underlying }, 1000, 2)
    await lookup(cached, '87654326')
    await lookup(cached, '87654326')
    expect(underlying).toHaveBeenCalledTimes(1)
    // A third company evicts the oldest entry only.
    await lookup(cached, '27074358')
    await lookup(cached, '25596641')
    await lookup(cached, '27074358')
    expect(underlying).toHaveBeenCalledTimes(3)
    await lookup(cached, '87654326')
    expect(underlying).toHaveBeenCalledTimes(4)
    vi.setSystemTime(1000)
    down = true
    await lookup(cached, '87654326')
    await lookup(cached, '87654326')
    expect(underlying).toHaveBeenCalledTimes(6)
  })

  it('orElse asks the secondary registry only for companies the primary does not know', async () => {
    const sample = CompanyRegistry.inMemory([Result.orThrow(AresMapping.decode(villageJson))])
    const registry = CompanyRegistry.orElse(sample, createAresCompanyRegistry({ fetch: failing }))
    expect(await lookup(registry, '11009900')).toMatchObject({ ok: true })
    expect(await lookup(registry, '87654326')).toMatchObject(failure({ _tag: 'RegistryUnavailable' }))
  })
})

describe('Ico & CzechBusinessIds', () => {
  it('validate the IČO check digit and DIČ format', () => {
    expect(['27074358', '25596641', '27074359', '2707435'].map(s => Ico.of(s).ok)).toEqual([true, true, false, false])
    expect(CzechBusinessIds.validateDic('cz 27074358')).toEqual({ ok: true, value: 'CZ27074358' })
    expect(CzechBusinessIds.validateDic('SK2020123456').ok).toBe(false)
    expect(CzechBusinessIds.icoOfDic('CZ27074358')).toBe('27074358')
    expect(CzechBusinessIds.icoOfDic('CZ8001011234')).toBeUndefined()
  })
})
