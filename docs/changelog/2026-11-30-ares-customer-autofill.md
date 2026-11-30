# 2026-11-30 — ARES Customer Autofill (IČO / DIČ)

**PR:** N/A
**Author:** Antigravity
**Type:** feature

## Summary

Added Czech ARES company lookup & autofill by IČO or DIČ behind a backend outbound port (`CompanyRegistry`),
with a real token-free ARES REST adapter (`backend/customers/02-o-ares`) and deterministic in-memory mock for
tests. Reordered the Backoffice Customer creation/edit forms and Storefront Checkout Step 1 so IČO/DIČ and the
*Fill from ARES* action come first and populate company name, canonical IČO/DIČ and billing address.

## Changes Made

- **Domain port (`backend/customers/01-c-core`)**:
  - Added `CompanyRegistry`, `CompanyRegistryEntry`, `CompanyRegistryError`, `parseIdentifier` (normalizes
    Czech 1–8 digit IČO and `CZ` + 8-digit legal-entity DIČ; flags 9–10 digit birth-number DIČ with a clear
    error), `CompanyRegistry.inMemory`, and `CompanyRegistry.withFallback`.
- **Real ARES outbound adapter (`backend/customers/02-o-ares`, JVM + JS)**:
  - Uses the public, token-free, CORS-enabled ARES endpoint (`https://ares.gov.cz/ekonomicke-subjekty-v-be/rest/ekonomicke-subjekty/{ico}`).
  - Shared `AresCompanyRegistry` parser handles street + `č.p.`/`č.o.`/`č.ev.`, orientation letters, villages
    without street names, postal-code formatting, and non-VAT payers without `dic`.
  - JVM (`PlatformAresRegistry` on `kyo.HttpClient`) wired into `AppRuntime`; browser (`window.fetch`) wired
    with `SampleCompanyRegistry.mock` fallback into the static demo SPAs (`Main`, `AdminMain`).
- **BFF facades, HTTP API & clients**:
  - `StorefrontFacade.lookupCompanyByIdentifier` (`POST /api/v1/storefront/company-registry/lookup`).
  - `BackofficeFacade.lookupCompanyByIdentifier` (`POST /api/v1/admin/customers/registry-lookup`, staff auth).
  - Wired through `CustomerCodecs`, `StorefrontRoutes`, `BackofficeRoutes`, `HttpStorefrontFacade`,
    `HttpBackofficeFacade`, `StorefrontClient`, and `BackofficeClient`.
- **UI/UX (`modules/ui-core`, `modules/ui-admin-core`)**:
  - Shared `AresAutofill` helper & `.mp-ares-*` styles in `AppTheme` + complete EN/CS translations.
  - **Backoffice (`CustomerCreateForm`, `CustomerProfileTab`)**: IČO and DIČ + *Fill from ARES* (also Enter)
    moved to the top of the Company block; Billing address moved directly beneath Company in the create form
    so autofilled fields are immediately visible.
  - **Storefront (`CheckoutView`)**: Step 1 now leads with the optional ARES company lookup (IČO/DIČ → Fill
    from ARES → Company name → Billing address), followed by Contact person.
- **Tests**:
  - `CompanyRegistrySpec`, `AresCompanyRegistrySpec`, `CustomerManagerSpec`, `StorefrontUiSpec`, and
    `PlatformE2ESpec`.
