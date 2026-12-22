# Adding a Product Category to the Catalog

Catalog, rules and prices are data. There are two ways to add a category:

- **At runtime**, in the backoffice (*Catalog*, *Pricing & Margin*). Changes one installation only.
- **In the seed**, as described here: every new database and the in-memory demo get it.

An existing database is seeded once, when it is empty. To see seed changes locally, use the in-memory server (`pnpm dev:server`) or
a fresh database.

## 1. Catalog

`apps/runtime/seed/src/data/catalog.json`, maps keyed by id:

| Map | Add |
|---|---|
| `categories` | `id` (`cat-…`), `name` (`En`, `Cs`), `components`, `specRequirements`, `allowedPrintingMethodIds` (empty = all), `presets`, `enabled` |
| `materials`, `finishes`, `printingMethods` | only what the catalog does not have yet (`mat-…`, `fin-…`, `pm-…`) |
| `showcases` | one per category (a test requires it): `group`, tagline, descriptions, `sortOrder`, `imageUrl` |

- Each component lists `allowedMaterialIds` and `allowedFinishIds`. Set `printable: false` for hardware (e.g. a roll-up stand).
- `specRequirements` says whether folded dimensions, binding or orientation are mandatory.
- Give the category at least one preset: the configurator, the product page and the assistant start from it.
- Optional EN/CS `description`s appear in the configurator.

The JSON is decoded through the Zod schemas of `@mpb/catalog-core`, so a wrong field fails at start. Add a named id to
`SampleCatalog` in `apps/runtime/seed/src/sample-catalog.ts` when tests or demo data refer to it.

A new enum value (material family, finish type, printing process, catalog group) belongs in `modules/catalog/01-c-core/src`. The
label and look tables are typed `Record`s, so `pnpm typecheck` lists every place to complete.

## 2. Compatibility rules

`apps/runtime/seed/src/data/ruleset.json`: at least the size limits, and combinations that cannot be produced **or have no price**.

```json
{
  "id": "rule-posters-dimensions",
  "scope": { "_tag": "Category", "categoryId": "cat-posters" },
  "severity": "Error",
  "when": { "_tag": "Always" },
  "mustHold": {
    "_tag": "DimensionCheck",
    "predicate": { "_tag": "MinSize", "minWidth": "200", "minHeight": "200" }
  },
  "reason": { "En": "Posters must be at least 200 × 200 mm.", "Cs": "Plakáty musí mít alespoň 200 × 200 mm." },
  "enabled": true
}
```

Predicates: `modules/catalog/01-c-core/src/rules.ts`.

## 3. Prices

Add entries to every pricelist: `pricelists-sheet-czk.json` and `pricelists-unit-czk.json` in the same folder (both contain the USD
list; keep the two copies identical). The model is described in [../features/pricing.md](../features/pricing.md).

- A material without a rate fails with `MissingMaterialRate`.
- A missing **ink** or **finish** rate is silent: the line is left out and the price is too low. Check each allowed method with
  every ink configuration it offers.
- `cost-sheets.json`: production costs for the margin check. `speed-policies.json`: Express limits.

## 4. Places that depend on the category

| Where | What to check |
|---|---|
| `modules/design/01-c-core/src/design-presets.ts` | `kindForCategory` finds the Design Studio product kind by keywords in the category id; anything else opens as `Custom` (or `PhotoBook` with more than 2 pages) |
| `modules/manufacturing/01-c-core/src/workflow-generator.ts` | only for a new printing process or finishing operation: its station |
| `toFinishingOperation`, `toPricingSubject` in `modules/storefront/01-c-core/src/translators.ts` | only for a new finish type or parameter |

The storefront, configurator, calculator and backoffice need no change: they render whatever the catalog contains.

## 5. Verify

```bash
pnpm typecheck
pnpm vitest run apps/runtime        # seed and showcase: every preset must configure and price
pnpm vitest run modules/catalog modules/pricing ui/storefront
```

`apps/runtime/seed/test/seed.test.ts` compares the seed with the golden files `getCatalog.json` (`fixtures/golden/storefront/facade`)
and `getRuleset.json` (`fixtures/golden/backoffice/facade`); update them together with the seed.

Then try it with `pnpm dev:web --mode demo`: showcase page, every preset, price in both currencies and languages, an invalid
combination, cart, Design Studio. Update
[../features/sample-catalog-price-list.md](../features/sample-catalog-price-list.md).
