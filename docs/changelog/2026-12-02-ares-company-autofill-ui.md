# 2026-12-02 — ARES Company Autofill (UI)

**PR:** t3/ares-company-autofill-ui (stacked on t3/ares-company-autofill)
**Author:** agent (Claude)
**Type:** feature

## Summary

Business customers (checkout) and staff (backoffice customer forms) enter the IČO first; the company name, DIČ and
registered address are filled from ARES and stay editable. The static GitHub Pages demo calls ARES straight from the
browser. Spec: [company-registry-autofill.md](../company-registry-autofill.md) §3.

## Changes Made

- `modules/ui-core`: new `components/CompanyLookup` (controller + field + localised status line); checkout
  *Buying as Individual / Company* switch with an IČO-first company block, client-side company / IČO / DIČ checks;
  EN & CS translations; `mp-lookup-*` styles.
- `modules/ui-admin-core`: `BackofficeClient.lookupCompany`, `BackofficeState.lookupCompany`; create form puts the IČO
  (with lookup) first and fills name, DIČ and billing; profile Company editor gets *Load from ARES*; drafts validate
  Czech IČO / DIČ.
- `modules/ui`, `modules/ui-admin`: in-memory demo runtime uses `cached(orElse(SampleCompanyRegistry, AresCompanyRegistry))`
  — demo companies first, then real ARES via `fetch` (depends on `backend.customers.02-o-ares.js`).
- Tests: checkout company flow (autofill, invalid check digit blocks submit, EN/CS), backoffice create-form autofill and
  validation.

## Decisions & Rationale

- Prefilled fields stay editable (invoice address ≠ registered seat, naming, stale / unavailable ARES, foreign firms);
  the status line shows the data source.
- The lookup fires on its own only for a complete, valid number, so typing never spams ARES; the button forces a retry.
- Checkout company mode is an explicit switch instead of "company name typed ⇒ business", so individuals never see
  company fields and companies start with the IČO.

## Issues Encountered

- Kyo UI labels are flex columns, so the required `*` wrapped below the label — wrapped label + marker in a row span.

## Follow-up Items

- [ ] Debounce / cancel a superseded lookup if users type very fast on slow networks.
