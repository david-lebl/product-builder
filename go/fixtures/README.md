# Golden fixtures (exported from the Scala codecs)

> The exporter lives on the `rust` branch only and writes the `rust/` tree there (`rust/fixtures`, `rust/crates/seed/data`,
> `rust/crates/demo-data/data`). The files here are copies: after a change of the Scala wire format, run the exporter on
> that branch and copy its output.

Everything under `go/fixtures/`, `go/seed/data/` and `go/demodata/data/` is **generated** by the
Scala exporter from the *existing* jsoniter-scala codecs (`modules/json`, `modules/api-kernel` `ApiKernelCodecs`,
`modules/*/01-i-http-api` `*ApiCodecs`) and the real zio-http server. Don't edit it by hand — regenerate it.

## Regenerate

```bash
./mill apps.server.dev.test.runMain mpbuilder.rustfixtures.ExportRustFixtures rust
```

(run from the repository root; the argument is the `rust/` directory; ~10 s after compilation, no Docker needed).
The exporter first deletes its previous output (everything in `go/fixtures/` except this README, and
`go/{seed,demodata}/data/`). Each run ends with `go/fixtures/EXPORT_REPORT.md` (what could not be produced).

The exporter lives in the `apps.server.dev` **test** sources — the one classpath holding every context, the seed &
demo data, all codecs, the zio-http server and the HTTP client facades — so no build change was needed:

| File (`apps/server/dev/src/test/scala/mpbuilder/…`) | What it does |
|---|---|
| `rustfixtures/ExportRustFixtures.scala` | Entry point (`ZIOAppDefault`); `StaticValues` (seed/demo/template values harvested as extra realistic samples) |
| `rustfixtures/SeedExport.scala` | `SeedExport` / `DemoExport` + `ExportCodecs` (codecs derived for types without one in `modules/json`) |
| `rustfixtures/Scenario.scala` | One walk through (almost) every `StorefrontFacade` / `BackofficeFacade` method, happy paths + typed errors |
| `rustfixtures/ScenarioRun.scala` | Runs the scenario in-process (facade fixtures) and over HTTP (transcripts); `RawChecks` (probes, CORS, malformed input, downloads, 429s) |
| `rustfixtures/RecordingTransport.scala` | `HttpTransport` over the JDK client recording every exchange |
| `rustfixtures/WireTables.scala` | facade method → the codec / mapping its HTTP route uses for the response body |
| `rustfixtures/Golden.scala`, `GoldenWriter.scala` | per-type value collection (dedup, shape-based capping, decode/re-encode check) and writing |
| `rustfixtures/Sample.scala`, `DomainSamples.scala` | `Sample` typeclass: one generated value **per case** of every enum / sealed trait (+ leaf values of opaque types) |
| `rustfixtures/FixtureTypes.scala` | the list of every type with a `JsonValueCodec` given (generated from the codec objects) |
| `{customers,ordering,artwork}/RustFixtureCodecs.scala` | codecs for the `private[ctx]` aggregates `Customer`, `Order`, `ArtworkSubmission` |

The scenario runs with the wall clock pinned to `2025-06-15T12:00:00Z` (`ManualClock`, +1 s per facade call / HTTP
exchange — the in-process server inherits the clock) and with `ArtworkStoragePolicy.default` except
`uploadPartSize = 4 KiB` (so uploads take several parts and `partStored` receipts appear; the server's request limit is
then 4 KiB + 1 MiB). Ids from `IdSequence` and session tokens (`sess-token-1009`) are deterministic; upload ids
(`upl_<uuid>`) and guest order access keys are random, so those values (and some transcript file names) change between
runs.

## What each folder holds

### `go/seed/data/` — `apps/runtime/seed` (every runtime, production included; pretty-printed)

| File | Scala value | JSON type |
|---|---|---|
| `catalog.json` | `SampleCatalog.catalog` | `ProductCatalog` |
| `ruleset.json` | `SampleRules.ruleset` | `CompatibilityRuleset` |
| `pricelists-sheet-czk.json` | `SamplePricelist.defaultPricelists(useSheetCzk = true).values.toList` (default; prod & showcase) | `List[Pricelist]` |
| `pricelists-unit-czk.json` | `SamplePricelist.defaultPricelists(useSheetCzk = false).values.toList` | `List[Pricelist]` |
| `agreements.json` | `SampleAgreements.all` | `List[CustomerPriceAgreement]` |
| `promo-codes.json` | `SamplePromoCodes.all` | `List[PromoCode]` |
| `cost-sheets.json` | `List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk)` | `List[ProductionCostSheet]` |
| `speed-policies.json` | `SampleSpeedPolicies.all` (→ `ManufacturingMemory.service`) | `List[SpeedAvailabilityPolicy]` (*exporter codec*) |

### `go/demodata/data/` — `apps/runtime/demo-data` (demo runtimes only; pretty-printed)

| File | Scala value | JSON type |
|---|---|---|
| `customers.json` | `SampleCustomers.all` (→ `CustomerMemory.service`) | `List[Customer]` (*exporter codec*) |
| `customer-views.json` | `SampleCustomers.allViews` | `List[CustomerView]` |
| `company-registry.json`, `company-registry-prospects.json` | `SampleCompanyRegistry.companies` / `.prospects` (offline ARES) | `List[RegisteredCompany]` |
| `demo-credentials.json` | the `RegisterPasswordCmd`s `SampleIdentity.registerDemoCredentials` registers, **in order** (4 customers, then staff admin/prepress/manager); replay each through `IdentityService.registerPasswordCredential`, ignoring failures | `List[RegisterPasswordCmd]` (*exporter codec*; `rawPassword` in clear: `demo1234` / `staff1234`) |
| `employees.json`, `machines.json` | `SampleManufacturing.employees` / `.machines` | `List[Employee]`, `List[Machine]` (*exporter codecs*) |
| `working-hours.json` | `SampleManufacturing.workingHours` (not passed to adapters today) | `WorkingHours` (*exporter codec*: `DayOfWeek` as `"MONDAY"`, `LocalTime` as `"08:00"`) |
| `pickup-locations.json` | `SampleDeliveryCatalog.pickupLocations` | `List[ShopPickupLocation]` |
| `couriers-by-currency.json` | `SampleDeliveryCatalog.courierOptionsByCurrency` | `Map[Currency, List[CourierServiceOption]]` |
| `bank-accounts.json` | `SampleDeliveryCatalog.bankAccounts` | `Map[Currency, BankAccountConfig]` |
| `orders.json` | `SampleSeedOrders.initialOrders` (guest order 0901 carries `accessKey: "demo-guest-order-0901"`) | `List[Order]` (*exporter codec*) |
| `artwork-submissions.json` | `SampleArtworks.submissions` | `List[ArtworkSubmission]` (*exporter codec*) |
| `artwork-files.json` + `artwork-files/<blob key>` | the bytes `SampleArtworks.seedFiles` puts into the blob store: `{key, contentType, size, sha256, path}` per file | manifest + raw files |

### `go/fixtures/<context>/<Type>.json` — one file per type with a `JsonValueCodec` given

Contexts: `shared`, `catalog`, `pricing`, `customers`, `identity`, `artwork`, `ordering`, `manufacturing`, `design`,
`notifications` (the `modules/json` codec objects), `api-kernel` (`ApiKernelCodecs`), `storefront` / `backoffice`
(`StorefrontApiCodecs` / `BackofficeApiCodecs`). 394 types, ~3000 values. Each file is a JSON array, **one value per
line**, in the exact bytes the Scala codec writes. Every value was checked to decode with the Scala codec and to
re-encode identically (exceptions in `EXPORT_REPORT.md`). Values come from, in this order:

1. the showcase scenario's facade results and every value nested in them (matched by runtime class), the JSON request
   bodies the HTTP clients sent (any type they round-trip through exactly), the customer notifications it triggered;
2. the seed / demo data and the Design Studio templates (`DesignTemplates.all`) / `ProductionProfiles.all`;
3. **generated samples: at least one per case of every enum / sealed trait** (errors included — `CatalogError`,
   `PricingError`, `StorefrontError`, `BackofficeError`, …), `Option` fields both `Some` and `None`, collections both
   non-empty and empty, strings with Czech diacritics / quotes / newlines. Ids in generated samples need not exist.

Harvested values are capped at 40 per type (after 6, only values with a new JSON shape are kept).

File names: nested types keep their Scala path (`FinishSnapshot.Side.json`); collection codecs are
`List-OrderView.json`, `Map-FinishType-BigDecimal.json`, `Map-Currency-BankAccountConfig.json`.

Extra files:

- `<ctx>/<XxxError>.messages.json` (also `ContentRejection`): `{"value": <error>, "message": <Scala .message>,
  "status": <ApiConventions.statusOf(value)>}` per error value — the exact message texts and HTTP statuses to port
  (`status` is meaningful for the BFF errors; for inner errors it is what the BFF maps them to after unwrapping).
- `storefront/ApiError-StorefrontError.json`, `backoffice/ApiError-BackofficeError.json`: the error envelope
  `{"message", "error"}` for every BFF error value.

### `go/fixtures/{storefront,backoffice}/facade/<method>.json` — facade results as sent on the wire

For each facade method the scenario calls, the distinct results of the **in-process** run, encoded the way the HTTP
route answers (`WireTables.scala`): `getCart` / `removeCartLine` / `removeCartPromo` → `CartResponse`,
`beginUpload` → `UploadInstruction`, `receiveUpload` → `UploadReceipt`, `checkDesignAssets` →
`CheckDesignAssetsResponse`; the rest as returned. `errors.json`: `{"method", "status", "envelope"}` per typed error
the scenario provoked (40 storefront, 34 backoffice).

Methods without a file: those answering `204 No Content` (`clearCart`, `deleteDraftArtwork`, `deleteDesign`,
`logoutStaff`, `deleteAgreement`, `deletePromoCode`, `resetStaffPassword` — all exercised) and the binary downloads
(`openDesignAsset`, `downloadProductionFile` — see the HTTP transcripts for their headers/bytes; their metadata values
are in `design/DesignAssetRecord.json` / `design/ProductionFile.json`).

### `go/fixtures/http/<bff>/<nnn>-<METHOD>-<path>.json` — HTTP transcripts of the real zio-http server

The same scenario run again through the HTTP client facades (`HttpStorefrontFacade` / `HttpBackofficeFacade` over a
recording JDK transport) against `ApiHttpServer.routes(…)` + `ApiHttpServer.start` on a fresh `SampleShowcaseRuntime`
(stub PDF renderer), followed by `RawChecks`: `/healthz`, `/readyz`, `/openapi.json`, `/docs`, CORS preflights, missing /
foreign / unknown tokens, malformed JSON, missing fields, wrong field types, refused opaque values, unknown enum cases,
malformed path segments, unknown routes, oversized bodies (413), order-link `X-Order-Key` variants, public blob
downloads (PDF inline, SVG attachment + CSP, refused staging / design / production keys), private downloads, and 429s
from a second server with tiny rate limits. `storefront/` 203, `backoffice/` 177, `system/` 11 exchanges; every route is
hit at least once (all 133 BFF routes + `/healthz`, `/readyz`, `/api/v1/blobs/**`, `/openapi.json`, `/docs`).

Each file: `{"note"?, "method", "path" (with query), "requestHeaders" (as sent; `Authorization: Bearer <token>`
redacted), "requestBody" (JSON, a string for non-JSON text, or `null`), "requestBodyBytes"? ({length, sha256,
base64 if ≤ 2 KiB}), "status", "responseHeaders" (lower-cased, `date` dropped), "responseBody" (JSON / text (HTML
truncated at 3000 chars) / `null`), "responseBodyBytes"? (binary: {length, sha256, base64 unless PDF})}`. The JSON
bodies are re-printed (pretty) from the wire bytes — compare as JSON values. Tokens inside response bodies are real.
`http/openapi.json` is the complete generated OpenAPI document (pretty-printed).

## Types without a Scala codec (codecs derived by the exporter)

All with `JsonSupport.derived` (the `modules/json` conventions); the Go side mirrors these derived shapes:
`Customer` (customers), `Order` (ordering), `ArtworkSubmission` (artwork) — the `private[ctx]` aggregates the
in-memory adapters are seeded with — and `SpeedAvailabilityPolicy`, `Employee`, `Machine`, `WorkingHours`,
`RegisterPasswordCmd` (+ their `List` codecs). Every JSONB column of the `02-o-db` adapters already uses a public
codec (`ProductCatalog`, `CompatibilityRuleset`, `Pricelist`, `CustomerPriceAgreement`, `ProductionCostSheet`,
`ProductSnapshot`, `LocalizedString`, `DesignDocument`, `RenderedMessage`), so no adapter-private codec exists.

Codec'd types the scenario never produced (their fixtures hold generated samples only — still valid, decodable values):
see the list in `EXPORT_REPORT.md` (mostly manufacturing internals, notification contents, cut-contour geometry,
`PricingSubject` / `DynamicPricingContext`, `PlaceOrderCmd`, `UploadOwner`, `PresignedRequest` / `TransferMethod` —
no direct-to-store upload mode exists yet). Opaque ids & scalars are always generated (`shared/CustomerId.json`, …).

## Wire-format quirks the Go side must reproduce

Beyond `rust/CONVENTIONS.md` § Wire format (on the `rust` branch) (all confirmed by these fixtures):

1. **`Option[Option[A]]` is a wrapped ADT**, not `null`: `EditOrderLineCmd.specNote` is `{"Some":{"value":"…"}}`
   (set), `{"None":{}}` (clear) or absent (keep). (Inner `Option` is derived inline as a sum type.)
2. **An empty JSON array for a collection field with a non-empty default decodes to the default**:
   `PreflightRequirement.allowedColorSpaces: []` → `["CMYK","Grayscale","CMYKWithSpot"]` (jsoniter returns the
   field default for an empty collection). It is the only such field; a missing field also gets the default.
3. Missing fields: `Option` → `None`; collections → empty (or their default); fields with a default value → the
   default; any other missing field → 400 `missing required field "x"`. **Unknown fields are ignored**
   (`http/backoffice/*-orders_search.json`).
4. Wrapped sums: `{"Case":{…}}`, singleton cases `{"Case":{}}` (e.g. `OrderStatus` is wrapped because it has
   `OnHold(reason)` — `{"Accepted":{}}` — while `OrderStatusKind`, `CustomerStatus`, `Currency` are bare strings).
   A bare string where a wrapped sum is expected is refused (400 `MalformedBody`); an unknown case (wrapped or
   string enum) is 400 `illegal discriminator`.
5. `UploadInstruction` / `UploadReceipt` are **flat objects tagged by `"kind"`** (first field), names from `@named`:
   `{"kind":"parts","uploadId":…,"url":…,"partSize":4096,"headers":{…},"expiresAt":…}`, `{"kind":"single",…}`,
   `{"kind":"partStored","uploadId":…,"nextPart":1}`, `{"kind":"complete",…,"format":"pdf"}`. `PartNumber` is
   0-based; part URL = `url` + part number.
6. Custom scalar encodings: `FileFormat` by id (`"pdf"`, `"jpeg"`, `"svg"`…), `TransferMethod` by verb (`"PUT"`),
   `ByteSize` as a byte-count number, `MediaType` / `BlobKey` / `Sha256Digest` (lower-case hex) as validated strings,
   `ProductionFileRole` and `OrderPriority` (enums with constructor params) by case name, `DesignColor` as
   normalized lower-case `#rrggbb`, `LocalizedString` as `{"En":…,"Cs":…}` with only the present languages.
7. Decimals are strings via `toPlainString` with the value's own scale: `"99.00"`, `"21"`, `"0.0425"`, `"-3.5"`;
   a JSON number where a decimal string is expected is a 400. `Double` geometry is written with a fraction
   (`10.0`, `-3.0`). `Instant` like `Instant.toString` (`2025-06-15T12:00:00Z`, `…:56.789Z`).
8. **Sets are arrays in Scala's iteration order** (insertion order up to 4 elements, hash order beyond):
   e.g. `Forbidden.requiredRoles: ["Operator","Manager","Admin"]`. Round-trip tests must either keep decode order
   (`indexmap::IndexSet`) or compare sets order-insensitively. Map / object key order also follows Scala's (hash)
   order — compare as `serde_json::Value` (default, unordered maps).
9. Maps keyed by ids / enums are JSON objects (`Map[FinishType, BigDecimal]` → `{"Scoring":"4"}`,
   `Map[Currency, …]` → `{"CZK":…}`); `None` results in wrappers disappear: `CartResponse(None)` is `{}`.
10. `ApiError` envelope `{"message": <e.message>, "error": <typed error>}`; BFF wrapper errors carry the inner error's
    message (`CatalogFailure(e).message == e.message`). Messages embed Scala `toString`s, e.g.
    `"The file is 52428801.bytes, more than the maximum of 50.mib"` (`ByteSize.show`),
    `"…in status OperatorApproved(emp-prepress,2025-02-19T23:50:00Z)"`, `"from Cancelled(Duplicate order) to …"`.
    `*.messages.json` has them all.
11. HTTP status mapping = `ApiConventions.statusOf` (unwraps single-field `*Error` / `*Rejection` wrappers; name-based:
    401/403/404/409/410/413/415/422/429/503, else 400) — e.g. `InvalidStatusTransition` → **400**,
    `PaymentMethodNotAllowed` → 400, `OtpInvalid` → 400.
12. **zio-http's own errors are not the `ApiError` envelope**: malformed / undecodable bodies → 400
    `{"name":"MalformedBody","message":"Malformed request body failed to decode: <jsoniter message + hex dump>"}`;
    bad path segments → 400 `{"name":"MalformedPath","message":"Malformed path … failed to decode using …: <reason>"}`
    (plain download routes: `"Malformed path segment 'NoSuchRole': unknown value 'NoSuchRole'"`). A non-JSON
    `Content-Type` is also `MalformedBody`. Unknown routes **and unsupported methods on known paths** → 404 with an
    empty body; body over the limit → 413 empty; rate limited → 429 empty with `retry-after: 600`.
13. Missing / non-bearer `Authorization`: storefront answers 401 `IdentityFailure(SessionNotFound)`, backoffice 401
    `Unauthenticated{"reason":"Authentication required"}`; an unknown token on the backoffice is 401
    `Unauthenticated{"reason":"Session not found or has been revoked"}`.
14. JSON responses are `content-type: application/json` (no charset); `/docs` is `text/html; charset=utf-8`.
    CORS: preflight → 204 with `access-control-allow-origin: *`, `-allow-methods: *`, `-allow-credentials: false` and
    `-allow-headers` echoing the requested names as sent; plain cross-origin responses add
    `access-control-expose-headers: *`. Blob downloads: `content-type` = stored type, `content-disposition`
    `inline` (PDF/PNG/JPEG/WebP) or `attachment` (SVG, …) with the key's last segment as `filename`,
    `x-content-type-options: nosniff`, `cross-origin-resource-policy: cross-origin`,
    `cache-control: private, max-age=3600`, and the sandbox CSP on everything but PDF.
15. `POST …/uploads` answers **201**; `DELETE`s and other `Unit` routes answer **204** with an empty body.
