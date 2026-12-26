# Troubleshooting

> Known build, cats-effect backend, Laminar/Scala.js, pricing, and environment issues with solutions.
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
| `Cannot run program "node"` / `Cannot find module 'jsdom'` | [Scala.js UI tests require Node + `npm ci`](build-and-env.md#ui-tests-cannot-run-program-node--cannot-find-module-jsdom) |
| UI tests crash with `ECONNREFUSED` (jsdom fetching `<img>`/`<iframe>`) | [jsdom resource loader setup (`ui/jsdom-setup.js`)](build-and-env.md#ui-tests-crash-with-econnrefused-jsdom-fetching-img--iframe-sources) |
| Git push fails / cannot read `.github/agents/` in sandbox | [Agent sandbox restrictions](build-and-env.md#agent-sandbox-restrictions) |

### [Backend, SQL & HTTP](cats-backend.md)
| Symptom | Entry |
|---|---|
| Cross-origin SPA fails with `OPTIONS` **405** / CORS preflight error | [CORS preflight 405](cats-backend.md#frontend-on-another-origin-cant-load-data-from-the-api-cors-preflight-405) |
| First order after restart fails unique violation / overwrites `ord-1` | [Facade IDs collide after restart (`IdSequence`)](cats-backend.md#facade-generated-ids-collide-after-a-server-restart) |
| Artwork upload silently rejected / "This file type is not accepted" | [Artwork upload sniffed by content (`FileFormat.sniff`)](cats-backend.md#artwork-upload-silently-rejected--this-file-type-is-not-accepted) |

### [Laminar UI & Scala.js](ui-and-scalajs.md)
| Symptom | Entry |
|---|---|
| A reactive region turns up empty after its view is mounted again | [Use `signal.render(f)` (`onMountInsert`), not bare `child <--`](ui-and-scalajs.md#a-reactive-region-turns-up-empty-after-its-view-is-mounted-again) |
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
