# Company Registry Autofill (ARES, IČO / DIČ)

Business customers type their **IČO** (Czech company registration number) or a legal-entity **DIČ** (VAT id),
and the company name, VAT id and registered seat are filled in from **ARES**, the Czech public register of
economic subjects. Czech company identifiers are also validated on every write.

## 1. What is validated, and where

| Rule | Where it is enforced |
|---|---|
| **IČO** = exactly 8 digits; the last one is the mod-11 check digit of the first seven (weights 8…2; remainder 0 → 1, 1 → 0, otherwise 11 − remainder). Whitespace is ignored. | `Ico` (customers core, cross-compiled) |
| **DIČ** = `CZ` + 8 digits (legal entity, equals `CZ` + IČO) or 9–10 digits (natural person, birth-number based). Upper-cased, whitespace removed. | `CzechBusinessIds` |
| Rules apply only when the **billing country is `CZ`**; foreign registration / VAT numbers are only compacted (whitespace removed, upper-cased). | — |
| Customer registration and profile edits normalise the ids and reject invalid Czech ones (`CustomerError.InvalidCompanyIdentifier`). | `CustomerService.register` / `updateProfile` |
| Checkout normalises the IČO / DIČ on the order's customer snapshot and rejects invalid Czech ones (`StorefrontError.CustomerFailure(InvalidCompanyIdentifier)`). | `StorefrontFacade.submitCheckout` |

The same pure functions run in the UI for instant feedback, so the user rarely meets the server-side error.

## 2. Registry lookup

`CompanyRegistry` (outbound port, `mpbuilder.customers`) looks a company up by IČO:

```scala
trait CompanyRegistry:
  def lookup(ico: Ico): RegisteredCompany < (Async & Abort[CompanyLookupError])

final case class RegisteredCompany(
    registrationNumber: NonEmptyString,
    legalName: NonEmptyString,
    vatId: Option[NonEmptyString],   // only for registered VAT payers
    address: Option[Address],        // registered seat
    active: Boolean,                 // false once dissolved (still returned, so forms can warn)
)
```

`CompanyRegistry.parseQuery` accepts user input — an IČO (`270 74 358`) or a legal-entity DIČ (`cz27074358`).
A natural person's DIČ cannot be resolved (ARES cannot be searched by DIČ, and that DIČ is not derived from an IČO).

| Error | Meaning | HTTP |
|---|---|---|
| `InvalidIdentifier` | not an IČO / DIČ, or the check digit is wrong | 400 |
| `NotResolvable` | DIČ of a natural person — search by IČO | 400 |
| `NotFound` | no such company in the registry | 404 |
| `RegistryUnavailable` | ARES error, timeout (5 s) or network failure | 503 |

**ARES mapping** (`backend/customers/02-o-ares`, `GET https://ares.gov.cz/ekonomicke-subjekty-v-be/rest/ekonomicke-subjekty/{ico}`):
`obchodniJmeno` → legal name (whitespace collapsed); `dic` → VAT id; `datumZaniku` present → inactive;
`sidlo` → address: street = `nazevUlice` (or `nazevCastiObce` / `nazevObce` for villages without streets) +
`cisloDomovni[/cisloOrientacni + cisloOrientacniPismeno]`, city = `nazevObce` (Prague keeps its district:
`Praha 4`), PSČ zero-padded to 5 digits, country = `kodStatu` (default `CZ`).

**Combinators:** `CompanyRegistry.inMemory(companies)`, `orElse(primary, secondary)` (asks `secondary` only on
`NotFound`), `cached(underlying, ttl = 6.hours, maxEntries = 1000)` (caches found / not-found answers, never outages).

### Entry points

| Caller | Call | Access |
|---|---|---|
| Storefront | `StorefrontFacade.lookupCompany(session, query)` · `GET /api/v1/storefront/company-registry/{query}` | any valid storefront session (guest or customer) — the endpoint is not an anonymous ARES relay |
| Backoffice | `BackofficeFacade.lookupCompany(token, query)` · `GET /api/v1/admin/company-registry/{query}` | any staff role |

### Wiring per runtime

| Runtime | Registry |
|---|---|
| API server (`backend/app`) | `--company-registry=ares` (default): `CompanyRegistry.cached(AresCompanyRegistry())`; `--company-registry=sample`: offline fixtures |
| `SampleShowcaseRuntime.make` (tests, default) | `SampleCompanyRegistry.registry` — the demo B2B accounts plus a few registry-only "prospects" (e.g. `28991125` Atelier Nova s.r.o., `11009918` dissolved) |
| Static browser demo (GitHub Pages) | demo fixtures first, then the real ARES via `window.fetch` (`CompanyRegistry.orElse`) |

All demo IČOs have a valid check digit but are **not** registered in the real ARES, so demo companies never
collide with real ones.

## 3. Decision: backend checks, frontend checks, or both?

**Both — with different responsibilities.**

- **Format & checksum validation is enforced on the backend** (registration, profile edits, checkout), because
  the HTTP API can be called without the UI. The same cross-compiled functions give the forms instant feedback.
- **The registry lookup is advisory, not a gate.** ARES data pre-fills the form; it never blocks registration
  or checkout: ARES can be down, foreign companies are not in it, and B2B accounts are approved by staff anyway
  (`PendingApproval`). The prefilled fields stay editable — the invoicing address often differs from the
  registered seat and names are formatted differently on invoices.
- **The lookup goes through the facade port in every runtime**, so the UI code is identical everywhere. In server
  mode the backend proxies ARES (one mapping, caching, no browser dependency on a third-party origin, room for
  rate limiting / verification later). The JS-only demo has no server, but ARES sends
  `Access-Control-Allow-Origin: *`, so the in-browser runtime calls ARES directly with the same adapter code.
