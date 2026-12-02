# 2026-12-02 — ARES Company Autofill (Backend)

**PR:** t3/ares-company-autofill
**Author:** agent (Claude)
**Type:** feature

## Summary

Czech company identifiers (IČO / DIČ) are validated on every write, and both BFFs can look companies up in
ARES by IČO or DIČ to pre-fill company details. Spec: [company-registry-autofill.md](../company-registry-autofill.md).

## Changes Made

- `backend/customers/01-c-core`: `CompanyRegistry.scala` — `Ico` (mod-11), `CzechBusinessIds`, `RegisteredCompany`,
  `CompanyLookupError`, the `CompanyRegistry` port and its combinators (`inMemory`, `orElse`, `cached`);
  `CustomerError.InvalidCompanyIdentifier`; `Customer.register` / `updateProfile` normalise & validate ids.
- New module `backend/customers/02-o-ares` (JVM + JS): `AresCompanyRegistry`, `AresMapping`, platform transports
  (kyo-http client / `window.fetch`), `AresCompanyRegistrySpec`.
- Storefront / backoffice facades: `lookupCompany`; checkout validates & normalises the snapshot's ids; new
  `CompanyLookupFailure` error cases; HTTP routes `GET …/company-registry/{query}`; `RegistryUnavailable` → 503;
  HTTP clients implement the calls.
- Wiring: `SampleCompanyRegistry` (offline fixtures, default of `SampleShowcaseRuntime.make`), server flag
  `--company-registry=ares|sample` (`COMPANY_REGISTRY`, default ARES with a 6 h cache).
- Demo data: all sample IČOs replaced by checksum-valid numbers that do not exist in ARES (`12345678` → `12345601`, …).

## Decisions & Rationale

- Validation on the backend (authoritative) and in the UI (feedback) from the same cross-compiled code; the
  registry lookup is advisory only — see the spec's decision section.
- A storefront lookup needs a session, so the endpoint is not an anonymous ARES relay.
- Only Czech ids (billing country `CZ`) are validated; foreign ones are compacted.
- No DIČ search: ARES cannot be searched by DIČ; a legal-entity DIČ maps to its IČO, a natural-person DIČ is
  reported as `NotResolvable`.

## Issues Encountered

- The existing demo IČOs (`12345678`, …) failed the checksum; `12345679` (the "fixed" one) is a real company in
  ARES, so new numbers were chosen and checked against ARES (404).

## Follow-up Items

- [ ] Rate-limit the storefront lookup route like guest-session creation if abuse shows up.
- [ ] Optionally store "verified in ARES" on the company profile for staff approval.
