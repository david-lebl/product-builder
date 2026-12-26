# Troubleshooting

> Known build, backend, UI, pricing, and environment issues with solutions.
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
| Git push fails / cannot read `.github/agents/` in sandbox | [Agent sandbox restrictions](build-and-env.md#agent-sandbox-restrictions) |

### [Kyo Backend, SQL & HTTP](kyo-backend.md)
| Symptom | Entry |
|---|---|
| State disappears (`CartNotFound`, undelivered OTP) while code compiles | [Discarded Kyo effect (`Unit < Async`)](kyo-backend.md#kyo-effect-silently-never-runs-unit--async-method-body-discards-an-effect) |
| `This method requires a ConcreteTag, but the type … has type parameters` | [kyo-http `.error` generic envelope](kyo-backend.md#this-method-requires-a-concretetag-but-the-type--has-type-parameters-kyo-http-error) |
| `Method too large: …BackofficeRoutes.<init>` | [Too many inline kyo-http routes in one `Seq`](kyo-backend.md#method-too-large-backofficeroutesinit-when-compiling-kyo-http-routes) |
| `value flatMap is not a member of A \| Nothing < Abort[E]` | [Mixed pure/effect branch in `for` comprehension](kyo-backend.md#kyo-for-comprehension-value-flatmap-is-not-a-member-of-a--nothing--aborte) |
| Cross-origin SPA fails with `OPTIONS` **405** / CORS preflight error | [CORS preflight 405](kyo-backend.md#frontend-on-another-origin-cant-load-data-from-the-api-cors-preflight-405) |
| First order after restart fails unique violation / overwrites `ord-1` | [Facade IDs collide after restart (`IdSequence`)](kyo-backend.md#facade-generated-ids-collide-after-a-server-restart) |
| Artwork upload silently rejected / "This file type is not accepted" | [Artwork upload sniffed by content (`FileFormat.sniff`)](kyo-backend.md#artwork-upload-silently-rejected--this-file-type-is-not-accepted) |

### [Kyo UI & Scala.js](kyo-ui-and-scalajs.md)
| Symptom | Entry |
|---|---|
| Every click freezes for seconds after opening a product page (real backend) | [Event handler blocking Kyo UI drain fiber (`Loaders`)](kyo-ui-and-scalajs.md#every-click-freezes-for-seconds-after-opening-a-product-page-real-backend-only) |
| `value encodeURIComponent is not a member of org.scalajs.dom.Window` | [Use `js.URIUtils.encodeURIComponent`](kyo-ui-and-scalajs.md#domwindowencodeuricomponent-not-available-in-scalajs) |
| ~180px blank gaps below form inputs | [`mp-field` flex-basis in a column](kyo-ui-and-scalajs.md#large-blank-gaps-under-form-inputs-mp-field-in-a-column) |
| Media-query `Style.row` does not unhide `Style.displayNone` | [`Style.row` only sets `flex-direction`](kyo-ui-and-scalajs.md#media-query-override-of-a-displaynone-rule-has-no-effect-stylerow) |
| `<select>` snaps back to first option after a change | [Mark `option.selected(v == current)`](kyo-ui-and-scalajs.md#kyo-ui-select-snaps-back-to-its-first-option-after-a-change) |
| `Found: List[Div] / Seq[UI], Required: Seq[HtmlChildVal]` or `HtmlContent` | [Use `UI.fragment(list*)` and `: UI` ascription](kyo-ui-and-scalajs.md#kyo-ui-htmlchildval--htmlcontent-compile-errors-when-splatting-or-branching) |
| Browser freezes on `\p{…}` regex (JVM tests pass) | [Scala.js ES2015 regex limitation](kyo-ui-and-scalajs.md#backoffice-freezes-when-a-view-runs-a-p-regex-scalajs-targets-es2015) |
| Configurator draft resets right after opening builder programmatically | [`hashchange` re-triggering builder init](kyo-ui-and-scalajs.md#configurator-draft-resets-right-after-opening-the-builder-programmatically) |
| `.value(SignalRef)` input drops characters under fast automated typing | [Two-way binding write-back lag](kyo-ui-and-scalajs.md#kyo-ui-a-valuesignalref-input-drops-characters-under-fast-automated-typing) |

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
