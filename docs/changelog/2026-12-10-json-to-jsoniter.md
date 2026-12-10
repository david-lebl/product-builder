# 2026-12-10 — JSON Encoded with jsoniter-scala

**PR:** [#307](https://github.com/david-lebl/product-builder/pull/307) (stacked on #306)
**Author:** Claude (agent)
**Type:** refactoring

## Summary

Every JSON document (HTTP wire, JSONB columns, browser storage, ARES responses) is now read and written by
jsoniter-scala codecs. zio-schema stays, JVM only, to *describe* the same JSON in the OpenAPI document — zio-http's
Endpoint API needs a `Schema` per body. Two tests keep the two honest. The wire format is unchanged apart from
`None` fields being left out instead of written as `null`.

Motivation: the ZIO rewrite (#306) measured `GET /storefront/catalog` 28 % slower than the Kyo build, most likely
zio-schema-json encoding the whole catalog per request. With jsoniter it serves twice the requests of #306 and
65 % more than `develop`.

## Changes Made

- **build.mill**: `jsonDeps` = `jsoniter-scala-core` + `jsoniter-scala-macros` 2.43.0 (cross-compiled);
  `schemaDeps` (`zio-schema`, `zio-schema-derivation`) only on the JVM modules that build endpoints
  (`modules/json`, `api-kernel`, `01-i-http-api`); `zio-schema-json` only in the `modules/json` tests.
- **modules/json**: `JsonSupport` rewritten for jsoniter (`derived`, `stringOpaque` / `intOpaque` / `longOpaque` /
  `bigDecimalOpaque`, `decimalString`, `enumByName`, `stringKey` / `enumKey` map keys, by-name `nonEmptyChunkCodec`
  / `chunkCodec`, `toJson` / `fromJson`); one `*Codecs` object per context (`DomainCodecs.given`), with a codec for
  every enum, nested ones included. The previous Schemas moved to `src/main/scala-jvm/mpbuilder/json/schema`
  (`*Schemas`, `SchemaSupport`, `DomainSchemas.given`).
- **api-kernel**: `ApiKernelCodecs` (jsoniter; `UploadInstruction` / `UploadReceipt` tagged by `kind` with
  jsoniter's `@named` case names) + JVM `ApiKernelSchemas`; `ApiServer.jsonContent` (`given`) builds zio-http's
  `HttpContentCodec` from a jsoniter codec + a Schema (`JsoniterBinaryCodec`), the error envelopes and
  `errorResponse` use it too.
- **01-i-http-api** (both BFFs): `*ApiCodecs` (jsoniter, incl. the `List[X]` / `Map[K, V]` body types) + JVM-only
  `*ApiSchemas` in `src/main/scala-jvm`. **02-i-http** routes and `SystemRoutes` import `ApiServer.given` and the
  Schemas.
- **platform** `SqlColumns.json[A]` (JSONB) takes a `JsonValueCodec`; **02-o-ares** decodes ARES with
  `JsonCodecMaker.make`; **ui/http-client** encodes/decodes with the jsoniter codecs (JVM + JS).
- **Tests**: `JsonSchemaContractSpec` (`modules/json`: for catalog, rules, pricelists, agreements, promos, cost
  sheets, customers, companies, staff, order lines, statuses, design documents, production profiles and enums, both
  write the same JSON up to `null` / empty collections and each reads the other's) and `EndpointCodecsSpec`
  (`apps/server/core`: every documented endpoint's bodies use `JsoniterBinaryCodec`; verified to fail without the
  `ApiServer.given` import).
- **Docs**: CLAUDE.md (stack, `modules/json`, persistence, new *JSON* convention), README,
  `backend-persistence-and-http-api.md` (wire format), troubleshooting (4 entries).

## Decisions & Rationale

- **Keep zio-schema for OpenAPI** rather than drop typed docs: Swagger UI keeps every request/response model. The
  cost is two derivations per type, guarded by the contract and endpoint specs.
- **Same wire format as zio-schema** (strings for all-object enums, wrapped cases otherwise, decimals as strings),
  so the OpenAPI document stays accurate and stored documents (JSONB, Design Studio IndexedDB) keep decoding.
  Differences: `None` fields are left out (zio-schema wrote `null`) and empty collections of defaulted fields are
  written (zio-schema left them out) — both decoders accept either.
- **Schemas JVM only**: the browser bundles no longer link zio-schema.

## Measured Impact (vs #306, same machine and method as the ZIO changelog)

| | #306 (zio-schema JSON) | jsoniter | Change |
|---|---|---|---|
| `GET …/catalog` req/s (p99) | 26.8 k (4.0 ms) | 52.8 k (1.4 ms) | 2.0× (develop: 32 k) |
| `POST …/builder/preset-quote` req/s (p99) | 62.7 k (1.2–1.4 ms) | 74.1 k (1.0–1.3 ms) | +18 % (develop: 78 k) |
| `GET /healthz` req/s | 111.6 k | 113.1 k | ≈ |
| 16 MiB upload | 0.078 s | 0.078 s | ≈ |
| Dev server start → `/healthz` | 2.3 s | 2.3 s | ≈ |
| Cold `./mill __.compile` | 91 s | 93 s | ≈ (±10 %) |
| `apps.server.prod.assembly` | 114.4 MB | 117.2 MB | +2.5 % |
| `/openapi.json` | 417 714 B | 417 714 B | identical |

`fullLinkJS`, gzip -9: demo 1.70 → 1.59 MB, storefront 1.30 → 1.19 MB, backoffice 1.33 → 1.25 MB,
calculator 0.97 → 0.86 MB, studio 1.09 → 1.00 MB, demo-calculator unchanged (0.89 MB). Every bundle except
demo-calculator is now smaller than on `develop`.

## Issues Encountered

- A nested enum without its own `given` is derived with the enclosing type's configuration (found by the contract
  spec; codecs added for all 60 nested enums). `import JsonSupport.*` misses givens. Same-named auto givens clash
  through `export` (named explicitly). jsoniter `make` configs must be literals (kept inside `inline` helpers).
- zio-http falls back silently to its Schema-based codec when a body has no jsoniter codec — hence
  `EndpointCodecsSpec`.
- A storefront UI spec read the configurator's quote without awaiting it (`state.settled`) and failed now and then;
  fixed on #306.

## Follow-up Items

- [ ] Maybe derive the OpenAPI schemas from the jsoniter codecs (or vice versa) if keeping both becomes a burden.
