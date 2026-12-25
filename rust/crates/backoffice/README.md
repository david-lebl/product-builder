# mp-backoffice

Rust port of the Staff Backoffice BFF (`modules/backoffice`):

| Rust | Scala |
|---|---|
| `facade` — `BackofficeFacade` (`#[async_trait]`, `Arc<dyn BackofficeFacade>`) | `01-c-api` `BackofficeFacade.scala` |
| `models` — `BackofficeError`, `StaffAuthResult`, `BackofficeDashboardSummary`, `CustomerArtworkEntry`, `StaffArtworkUploadPayload`, `CustomerDetailView`, `MarginSimulationCmd`, `MarginSimulationResult`, `StoreDeliverySettingsView` | `01-c-api` `BackofficeModels.scala` |
| `live` — `BackofficeFacadeLive` (+ `to_pricing_subject`) | `01-c-core` `BackofficeFacadeLive.scala` |
| `api` — `BackofficeApi` (paths), request bodies (`StaffLoginRequest`, `NoteRequest`, …) | `01-i-http-api` `BackofficeApi`, `BackofficeApiModels`, `BackofficeApiCodecs` (= serde derives) |
| `routes` — `routes(...) -> axum::Router` (77 routes) | `02-i-http` `BackofficeRoutes` |

Depends on the context crates (catalog, pricing, customers, identity, artwork, ordering, design), `mp-shared` and
`mp-api-kernel` only.

## Constructor (wiring)

```rust
// Scala BackofficeFacadeLive.make(catalog, pricing, customers, identity, orders, checkoutOptions, artwork,
//                                 designs, production, idSequence, companyRegistry) — same order.
pub fn mp_backoffice::BackofficeFacadeLive::make(
    catalog: Arc<dyn mp_catalog::CatalogService>,
    pricing: Arc<dyn mp_pricing::PricingService>,
    customers: Arc<dyn mp_customers::CustomerService>,
    identity: Arc<dyn mp_identity::IdentityService>,
    orders: Arc<dyn mp_ordering::OrderService>,                    // OrderingServices.orders
    checkout_options: Arc<dyn mp_ordering::CheckoutOptionsService>, // OrderingServices.checkout_options
    artwork: Arc<dyn mp_artwork::ArtworkService>,
    designs: Arc<dyn mp_design::DesignService>,                    // DesignServices.designs
    production: Arc<dyn mp_design::DesignProductionService>,       // DesignServices.production
    id_sequence: Arc<dyn mp_shared::IdSequence>,                   // the runtime's shared sequence
    company_registry: Arc<dyn mp_customers::CompanyRegistry>,
) -> Arc<dyn BackofficeFacade>;
// BackofficeFacadeLive::new(...) takes the same parameters and returns the struct.
```

## Routes (server)

```rust
pub fn mp_backoffice::routes(
    facade: Arc<dyn BackofficeFacade>,
    upload_limit: Option<Arc<mp_api_kernel::server::RateLimiter>>, // Scala `uploadLimit` aspect (None = Throttles.off)
    upload_part_size: mp_shared::ByteSize,                         // ArtworkStoragePolicy.upload_part_size
) -> axum::Router;
```

- Full paths under `/api/v1/admin` (the router nests itself); merge it with the storefront / system routers.
- `upload_limit` guards `POST /uploads` and `PUT /uploads/{uploadId}/parts/{part}`; pass the **same** `Arc` as the
  storefront upload routes (Scala: one `RateLimiter(RateLimit.Uploads)` shared by both BFFs).
- The router is not finished on purpose: on the merged router the server applies
  `mp_api_kernel::server::api_fallbacks` (empty 404 for unknown paths / methods), `request_body_limit(part size +
  1 MiB)` and CORS (Scala `ApiHttpServer.cors`) — CORS preflights (`OPTIONS`) are not handled here.

## Facade & behaviour

`BackofficeFacade` has every Scala method (snake_case; Scala default arguments explicit: `&OrderFilter::default()`,
`&CustomerFilter::default()`, `None`, `override_failures: false`). `BackofficeFacadeLive` is a line-by-line port:
same RBAC sets (any staff / intake = Operator, Manager, Admin / intake + Prepress for line edits / Manager, Admin /
Admin only), same call order into the contexts, same error wrapping. `Forbidden.requiredRoles` keeps Scala's `Set`
iteration order (`RoleSet` = `IndexSet`), so `Forbidden` JSON and messages match byte for byte
(`[Operator, Manager, Admin, Prepress]` for line edits). `to_pricing_subject` is the Scala `toPricingSubject`
(margin simulation). Staff order-line artwork ids are `art-staff-<epochMillis>-<1000..=9998>` (random, as Scala).

`BackofficeError` (wrapped JSON, `message()` = `Display` = Scala text): `Unauthenticated { reason }` (default
`"Authentication required"`, `BackofficeError::unauthenticated()`), `Forbidden { required_roles, actual_roles }`,
`NotAnEmployeeSession {}`, `{Catalog,Pricing,Customer,Identity,Order,Artwork,Design,CompanyLookup}Failure { error }`,
`PresetNotFound { category_id, preset_id }`. HTTP status = `mp_api_kernel::status_of` (it unwraps the `error` field).
`impl ApiErrorMessage for BackofficeError` lives in `routes`.

Routes: every Scala path/method/body/status (`POST /uploads` → 201 `UploadInstruction` with part URLs
`/api/v1/admin/uploads/<id>/parts/`, `Unit` routes → 204, the production-file download is a plain route with
`Content-Disposition: attachment; filename="<sanitized>"`, `X-Content-Type-Options: nosniff`,
`Cache-Control: private, no-store`; bad segments → `MalformedPath`, malformed bodies → `MalformedBody` via the
api-kernel extractors; missing bearer → 401 `Unauthenticated("Authentication required")`).

## Tests

- `tests/wire_format.rs` — every file of `rust/fixtures/backoffice/` (38) and `backoffice/facade/` (73, incl.
  `errors.json`: envelope, message, status) round-trips; an unmapped file fails the test; `BackofficeError.messages.json`
  messages + statuses; request defaults; API paths.
- `tests/http_transcripts.rs` — replays **all 177** recorded backoffice exchanges in scenario order with the clock
  pinned exactly as recorded: **176 / 176 pass**, 1 not applicable (`162`, a CORS preflight: the server's CORS layer).
  The runtime (`tests/support/mod.rs`) mirrors `SampleShowcaseRuntime` (seed + demo data, demo credentials replayed,
  artwork files in an in-memory blob store, 4 KiB parts, manufacturing capacity behind pricing, stub PDF renderer).
  The **storefront** exchanges interleaved in the scenario are re-created on the context services at their recorded
  time (`tests/support/storefront.rs`: 7 checkouts + promo redemptions, artwork uploads / revisions, production notes,
  guest-order linking, address change, the Design Studio design → asset → snapshot → queued PDF; `process_queued`
  between exchanges 6 and 7). Normalized (random in both runs, learnt pairwise from the same JSON positions):
  upload ids, `sess-token-<n>` (the identity counter also counts storefront sessions that are not replayed), the random
  suffix of `art-staff-…` ids and guest order access keys. Status, `content-type` / `content-length` /
  download headers and the JSON / byte bodies must otherwise match exactly.
- No Scala backoffice-only unit specs exist (`modules/backoffice/**/src/test` is empty); the full-graph
  `BackofficeFacadeSpec` belongs to `mp-wiring`.

## Deviations

- Scala `HandlerAspect` upload limit → `Option<Arc<RateLimiter>>`; OpenAPI `RouteRegistry` / `endpoints` and the
  zio-schema `BackofficeApiSchemas` are not ported (see `mp-api-kernel` README).
- `StoreDeliverySettingsView.couriers_by_currency` / bank accounts are `BTreeMap`s (Scala hash maps; JSON object order
  only).
- `get_catalog` / `get_ruleset` clone the shared `Arc` documents of `CatalogService`.
