# Troubleshooting

> Known build, ZIO backend, Laminar/Scala.js, pricing, and environment issues with solutions.
> Add new entries to the matching topic file (or create a new topic file if a section grows large), then add a searchable symptom row below.

## Index by Symptom

### [Build, Mill & Environment](build-and-env.md)
| Symptom | Entry |
|---|---|
| `StackOverflowError` compiling `DeriveJsonCodec.gen[PricingRule]` | [Mill StackOverflow on `PricingRule`](build-and-env.md#mill-stackoverflow-on-derivejsoncodecgenpricingrule) |
| `OutOfMemoryError: Java heap space` linking Scala.js bundles | [`OutOfMemoryError` while linking Scala.js](build-and-env.md#outofmemoryerror-java-heap-space-while-linking-scalajs-bundles) |
| `mill: command not found` in CI/sandbox | [Mill not pre-installed](build-and-env.md#mill-not-pre-installed-in-cisandbox-environments) |
| `UnsupportedClassVersionError` (class file version 69.0) | [Mill compile fails with JDK version mismatch](build-and-env.md#mill-compile-fails-with-unsupportedclassversionerror-class-file-version-690) |
| `Connect to 127.0.0.1:<port> failed … Connection refused` (PostgreSQL tests) | [PostgreSQL tests refused on Colima / Docker VM](build-and-env.md#postgresql-tests-connect-to-127001port-failed--connection-refused-colima--docker-vm) |
| `Could not find a valid Docker environment` (Testcontainers + colima) | [Testcontainers Docker context / colima](build-and-env.md#testcontainers-could-not-find-a-valid-docker-environment-colima) |
| `Cannot find module 'jsdom'` or `node: command not found` | [Scala.js UI tests require Node + `npm ci`](build-and-env.md#scalajs-ui-tests-fail-with-cannot-find-module-jsdom-or-node-command-not-found) |
| Git push fails / cannot read `.github/agents/` in sandbox | [Agent sandbox restrictions](build-and-env.md#agent-sandbox-restrictions) |

### [ZIO Backend, Magnum, zio-http & JSON](zio-backend.md)
| Symptom | Entry |
|---|---|
| A ZIO effect silently never runs (nested in `map`) | [Nested `ZIO[…, ZIO[…]]` in `map`](zio-backend.md#a-zio-effect-silently-never-runs-nested-in-map) |
| `No tests were executed` for a new `ZSpec` | [Declare `ZSpec` as `object`, not `class`](zio-backend.md#zio-test-no-tests-were-executed-for-a-new-spec) |
| Upload parts take seconds per MiB (`zio-http` `inStream[Byte]`) | [Use `.inStream[Chunk[Byte]]` with `ApiServer.octets`](zio-backend.md#upload-parts-take-seconds-per-mib-on-the-server-zio-http-instreambyte) |
| Plain `zio-http` route answers `500` for malformed path segment | [Decode path segments with `ApiServer.pathSegment`](zio-backend.md#a-plain-zio-http-route-answers-500-for-a-malformed-path-segment) |
| CORS preflight 405 or missing `Access-Control-Allow-Headers` | [CORS preflight & case-sensitive header matching](zio-backend.md#cors-preflight-405-or-missing-access-control-allow-headers) |
| `zio-schema` enum with constructor parameters round-trips wrongly | [Use `SchemaSupport.enumByName` + `JsonSupport.enumByName`](zio-backend.md#zio-schema-schema-an-enum-with-constructor-parameters-round-trips-wrongly) |
| `jsoniter` writes nested enum as `{"White":{}}` instead of `"White"` | [Declare explicit `given JsonValueCodec` for every enum](zio-backend.md#jsoniter-a-nested-enum-is-written-as-white-instead-of-white-or-the-other-way-round) |
| `jsoniter`: `constructor NonEmptyChunk cannot be accessed` / ignores `given` | [Import `JsonSupport.{*, given}`](zio-backend.md#jsoniter-constructor-nonemptychunk-cannot-be-accessed--a-codec-ignores-a-given-in-jsonsupport) |
| Endpoint body silently uses `zio-http`'s JSON instead of `jsoniter` | [Import `ApiServer.given` + add codec to `*ApiCodecs`](zio-backend.md#an-endpoint-body-silently-uses-zio-https-own-json-instead-of-jsoniter) |
| Magnum SQL regex matches wrong thing (`'\s+'`) | [Double backslashes inside Magnum `sql"…"`](zio-backend.md#magnum-a-regex-in-sql-matches-the-wrong-thing-s) |
| First order after restart fails unique violation / overwrites `ord-1` | [Facade IDs collide after restart (`IdSequence`)](zio-backend.md#facade-generated-ids-collide-after-a-server-restart) |
| Artwork upload silently rejected / "This file type is not accepted" | [Artwork upload sniffed by content (`FileFormat.sniff`)](zio-backend.md#artwork-upload-silently-rejected--this-file-type-is-not-accepted) |

### [Laminar UI & Scala.js](ui-and-scalajs.md)
| Symptom | Entry |
|---|---|
| `value encodeURIComponent is not a member of org.scalajs.dom.Window` | [Use `js.URIUtils.encodeURIComponent`](ui-and-scalajs.md#domwindowencodeuricomponent-not-available-in-scalajs) |
| ~180px blank gaps below form inputs (`mp-field`) | [`mp-field` flex-basis in a column](ui-and-scalajs.md#large-blank-gaps-under-form-inputs-mp-field-in-a-column) |
| Browser freezes on `\p{…}` regex (JVM tests pass) | [Scala.js ES2015 regex limitation](ui-and-scalajs.md#backoffice-freezes-when-a-view-runs-a-p-regex-scalajs-targets-es2015) |
| Configurator draft resets right after opening builder programmatically | [`hashchange` re-triggering builder init](ui-and-scalajs.md#configurator-draft-resets-right-after-opening-the-builder-programmatically) |

### [Domain & Pricing](domain-and-pricing.md)
| Symptom | Entry |
|---|---|
| Price doesn't change when selecting manufacturing speed | [Missing `ManufacturingSpeedSurcharge` across all pricelists](domain-and-pricing.md#price-doesnt-change-when-selecting-manufacturing-speed) |
| Sticker ink cost is silently zero for certain material/method combinations | [Ink-pricing basis mismatch](domain-and-pricing.md#sticker-ink-cost-is-silently-zero-for-certain-materialmethod-combinations) |
| `value X is not a member of FoldType / BindingMethod / ManufacturingSpeed` | [Exact enum variant names](domain-and-pricing.md#wrong-foldtype--bindingmethod--manufacturingspeed-enum-variant-names) |
| Sheet/base materials fall through to `NoSizeForAreaPricing` / `NoBasePriceForMaterial` | [`PriceCalculator` unreachable `case None` after wildcard `case _`](domain-and-pricing.md#pricecalculator-match-structure-produces-unreachable-case-for-sheetbase-pricing) |
| Selecting Scoring finish shows `MissingScoringPrice` in `pricelistCzkSheet` | [Missing `ScoringCountSurcharge` in sheet pricelist](domain-and-pricing.md#scoring-finish-causes-missingscoringprice-pricing-error-in-pricelistczksheet) |

---

## Entry Template

```markdown
### Short descriptive title

**Symptom:** Exact error message or unexpected behavior (keep searchable).

**Cause:** Why it happens (if known).

**Solution:** Concrete fix.

**Files:** Relevant file paths (optional).
```
