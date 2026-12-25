# mp-storefront

Rust port of the Storefront BFF: `modules/storefront/01-c-api` (contract), `01-c-core` (orchestration),
`01-i-http-api` (URL layout + wire DTOs) and `02-i-http` (zio-http routes → axum). Depends on the context crates
(catalog, pricing, customers, identity, artwork, ordering, manufacturing, design), `mp-shared` and `mp-api-kernel`.

| Rust | Scala |
|---|---|
| `facade::StorefrontFacade` | `StorefrontFacade` (01-c-api) |
| `models::*` (`StorefrontError`, `ShopperSession`, `SignedIn`, `PriceMatrix*`, `PriceMatrixTiers`, `ChargeFormatter`, `CheckoutSource`, `QuickOrderItem`, `SubmitCheckoutCmd`, `OrderAccess`, …) | `StorefrontModels.scala` |
| `live::StorefrontFacadeLive` | `StorefrontFacadeLive` (01-c-core) |
| `translators` (free functions) | `StorefrontTranslators` |
| `currency::{ExchangeRateProvider, HardcodedExchangeRates, CurrencyConversionService}` | `CurrencyConversionService.scala` |
| `http::api::{StorefrontApi, *Request, CartResponse, CheckDesignAssetsResponse}` | `StorefrontApi`, `StorefrontApiModels`, `StorefrontApiCodecs` |
| `http::routes(...)` | `StorefrontRoutes` |

## Facade

`#[async_trait] pub trait StorefrontFacade: Send + Sync` — every Scala method, snake_case; ids by reference,
commands / payloads / documents by value; Scala default arguments are explicit (`ManufacturingSpeed::Standard`,
`Quantity::ONE`, `Language::En`, empty maps, `None`). `get_catalog` returns `Arc<ProductCatalog>`; Scala `Set`/`Map`
parameters are `IndexSet` / `BTreeMap`; `check_design_assets` returns a `BTreeMap<Sha256Digest, DesignAssetRecord>`;
`open_design_asset` returns `(DesignAssetRecord, BlobContent)`. `StorefrontError::message()` (= `Display`) is the
Scala text; it implements `mp_api_kernel::server::ApiErrorMessage`.

## Constructor (for `mp-wiring`)

```rust
// Scala StorefrontFacadeLive.make(catalog, pricing, customers, identity, artwork, carts, checkoutOptions, orders,
//                                 manufacturing, designs, production, idSequence, companyRegistry, currencyConversion)
let storefront: Arc<dyn StorefrontFacade> = StorefrontFacadeLive::make(
    catalog,                    // Arc<dyn CatalogService>
    pricing,                    // Arc<dyn PricingService>
    customers,                  // Arc<dyn CustomerService>
    identity,                   // Arc<dyn IdentityService>
    artwork,                    // Arc<dyn ArtworkService>
    ordering.carts, ordering.checkout_options, ordering.orders,
    manufacturing,              // Arc<dyn ManufacturingService>
    design.designs, design.production,
    id_sequence,                // Arc<dyn IdSequence> — the same instance the backoffice facade uses
    company_registry,           // Arc<dyn CompanyRegistry>
    CurrencyConversionService::default(), // Scala default: hard-coded 1 EUR = 25.00 CZK
);
```

## Routes

```rust
pub fn mp_storefront::http::routes(
    facade: Arc<dyn StorefrontFacade>,
    upload_limit: Option<Arc<RateLimiter>>,   // POST /uploads + PUT /uploads/{id}/parts/{n}; None = Throttles.off
    session_limit: Option<Arc<RateLimiter>>,  // POST /session; None = off
    upload_part_size: ByteSize,               // ArtworkStoragePolicy.upload_part_size (drained on refused parts)
) -> axum::Router                             // already nested at /api/v1/storefront, state applied
```

All 56 Scala routes (46 paths) (including the plain `GET /designs/assets/{assetId}` download with its
`Content-Disposition` / `nosniff` / sandbox CSP / `Cache-Control` headers). Like Scala, use **one `RateLimiter`
per budget** (uploads and guest sessions are separate instances, shared with the backoffice routes for uploads). The
server must, on the final merged router: `mp_api_kernel::server::api_fallbacks(..)` (404 for unknown routes and
methods), `.layer(request_body_limit(upload_part_size + 1 MiB))`, and CORS.

## Tests (`cargo test -p mp-storefront`)

- `tests/wire_format.rs` — every file in `rust/fixtures/storefront/` (47 type files incl. `ApiError-StorefrontError`
  and `StorefrontError.messages.json` messages + statuses) and `facade/` (46 method results + `errors.json` with
  envelopes, messages and statuses) round-trips; an unmapped file fails. Scala `Set` fields (`allowed`) compare as
  multisets.
- `tests/core_units.rs` — `CartLineConfigurationRoundTripSpec` (every seed preset: snapshot → configuration →
  snapshot unchanged; CMYK vs spot ink), `PriceMatrixTiers`, hard-coded rates, `CurrencyConversionService` on a real
  quote (incl. the custom 20 CZK/EUR adapter), `ChargeFormatter` labels. (There are no Scala specs inside
  `modules/storefront`; the full-graph `StorefrontFacadeSpec` belongs to `mp-wiring`.)
- `tests/http_transcripts.rs` — replays **all 203** `rust/fixtures/http/storefront/*.json` exchanges through
  `routes(..)` over in-memory services seeded like `SampleShowcaseRuntime` (seed + demo data JSON decoded directly,
  4 KiB parts) with the pinned clock: **201/201 compared exchanges match** (status, `content-type`, download
  headers, `retry-after`, JSON bodies / binary SHA-256), 2 skipped (CORS preflights `178`/`179`, answered by the
  server's CORS layer). What the harness reconstructs / normalizes:
  - the global exchange order (storefront + backoffice + system exchanges interleave and share the clock and id
    sequence; exchange `g` runs at `t0 + g` s) — `timeline()`, verified against recorded timestamps;
  - backoffice exchanges are *emulated* through the context services the way `BackofficeFacadeLive` calls them,
    only where the storefront later observes the effect: staff sign-ins/outs and staff-directory calls (identity
    token counter), accepting `ord-42`, requesting changes on `art-44`, the `pout-N` id draws of
    `generateProductionPdf` (also the failing one), catalog-admin version bumps, Jan's company profile edit;
  - redacted bearer tokens: a per-exchange table of which scenario session was used (the tokens themselves are
    deterministic and compared);
  - random staged-upload ids and guest order access keys: mapped expected ↔ actual (learned from `uploadId` /
    `accessKey` / `original` / `preview` fields), substituted into paths, bodies and `X-Order-Key`, mapped back
    before comparing;
  - upload part bytes > 2 KiB: rebuilt from the scenario files by SHA-256;
  - every exchange is compared order-sensitively, `152` (`GET /designs`, two designs sharing `updatedAt`) included:
    `mp-design`'s `find_by_owner` breaks such ties by id in both adapters, which yields the recorded order.

## Deviations

- Errors of the HTTP layer are `ApiFailure<StorefrontError>` (status from `status_of`); the Scala per-status
  `Failure.*` classes and the OpenAPI registry are not ported (see `mp-api-kernel`).
- `quote_price_matrix` evaluates rows concurrently with `join_all` in the calling task (Scala `foreachPar(8)`);
  results and quote ids are identical.
- `upgrade_session` (sign-in) takes the sign-in as a future and validates the previous session first, as Scala.
- axum route matching: `GET /designs/assets` (no id) answers 404 instead of Scala's `GET /designs/{designId}` with
  `designId = "assets"`; unsupported methods on rate-limited paths pass through the limiter before the 404.
- `ManufacturingSpeed` has no `Display`; labels use its `Debug` (= the case name, as Scala `toString`).
