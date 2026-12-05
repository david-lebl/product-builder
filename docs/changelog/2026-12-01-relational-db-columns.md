# 2026-12-01 — Relational Persistence for Transactional Contexts

**PR:** t3/relational-db-columns
**Author:** agent (Claude)
**Type:** refactoring

## Summary

The PostgreSQL adapters for **identity, customers, ordering, artwork and pricing promo codes** no longer store each aggregate
as a `doc JSONB` blob beside a few key columns. They now use ordinary relational tables: one column per
field, child tables for collections, and `CHECK` constraints for ADT invariants. **Catalog, pricelists, customer price agreements and cost
sheets** keep their JSONB configuration documents: they are versioned, deeply nested configuration trees that
are always read and written whole.

## Changes Made

- **`backend/platform`**: new `db/SqlColumns.scala`. `SqlColumns.text/numeric/int/enumName/decoded` build
  kyo-sql single-column codecs that read through the domain smart constructors. `SharedColumns` gives
  the shared-kernel ids, `NonEmptyString`, `EmailAddress`, `Money`, `TaxRate`, mm, `Quantity` and enums as
  columns. Deleted `db/Rows.scala` (`KeyedDoc`), which nothing uses now.
- **customers** (`V1__customers.sql` rewritten): `customers` (contact, company, billing address, payment
  terms + credit columns, `tags TEXT[]`) plus `shipping_addresses`, `additional_contacts`,
  `account_notes` and the append-only `audit_log`. IČO and DIČ lookups use expression indexes, so the
  redundant `*_normalized` columns are gone.
- **identity**: `password_credentials`, `otp_challenges` and `sessions`, each with the flattened
  `principal_*` column group (kind, ref, name, email, `roles TEXT[]`).
- **artwork**: `submissions` (owner, status + `status_note` / `approved_by` / `approved_at`),
  `revisions` (file metadata + extracted specs + `preflight_evaluated_at`) and `preflight_checks`.
- **ordering**: `carts` + `cart_lines` + `cart_line_artworks`; `orders` (customer snapshot, billing,
  delivery discriminator + courier columns, payment, totals, promo, status + reason, previous status)
  + `order_lines` + `order_line_artworks` + `order_status_events` (now with typed from/to/actor
  columns) + `order_internal_notes`. Delivery settings: `pickup_locations`, `courier_options` and
  `bank_accounts`, all as columns.
- **pricing**: `promo_codes` is relational: benefit discriminator + `benefit_*` columns, validity window,
  `max_uses` / `current_uses` (atomic `current_uses + 1` redemption), `minimum_order_net`, and the
  eligibility sets as `TEXT[]`, with a unique `upper(btrim(code))` index. The `code_upper` copy column is gone.
- **Search in SQL**: `OrderRepository` / `CustomerRepository` swap `listAll` (and `findByCustomer`) for
  `search(OrderFilter)` / `search(CustomerFilter)`. Filters and the free-text query run as `WHERE`
  conditions (case-insensitive `strpos(lower(…))` substring match, `EXISTS` sub-queries for tags and
  additional contacts), newest first. The services just map the results; the reference semantics moved to
  core `OrderSearch` / `CustomerSearch`, used by the in-memory adapters. New `platform` helper `db/SqlWhere`.
- All five `02-o-db` adapters are rewritten around private `*Row` case classes, using
  `given SqlNaming = SqlNaming.SnakeCase`.
- New contract cases: order and customer search agree with the reference filter semantics (same ids, same
  order) for status/payment/customer/segment/tier filters and free-text queries (case, padding, diacritics,
  `%`, tags, additional contacts).
- Further contract cases: carts with lines, artwork links and promo (then edit/remove); orders with promo,
  staff notes, spec notes and hold → cancel; artwork request-changes → new revision → re-preflight →
  approve, and reject; promo codes with every benefit kind and constraint.
- Docs: `CLAUDE.md` (persistence convention), `README.md`, `docs/backend-persistence-and-http-api.md` §4.

## Decisions & Rationale

- **Where JSONB stays.** Catalog/pricing configuration, plus two value types inside ordering:
  - The order line's `ProductSnapshot` (`product JSONB`). It is a frozen copy of the catalog
    configuration model (components, finish params, dimension ADTs, binding), is written once and is
    only read back whole. Normalising it would copy the catalog's schema into ordering for no query
    benefit.
  - `LocalizedString` display texts on delivery options (`{"En": …, "Cs": …}`).
- **Customer price agreements stay JSONB** on purpose: their discount maps hold `RateModel` ADTs and
  volume curves, the same configuration algebra as pricelists.
- **Mutable collections are replaced and audit trails are appended.** `save` upserts the parent row,
  then deletes and reinserts mutable children in the same transaction. `order_status_events` and
  `customers.audit_log` insert only the entries not stored yet (`ON CONFLICT DO NOTHING`).
- **Hydration** runs one query per child table (`WHERE parent_id = ANY($ids)`) and groups the results in
  Scala. This avoids N+1 queries for `listAll`.
- **Migrations were edited in place** (V1 per context), as allowed before the first deployment
  (`CLAUDE.md`).

## Issues Encountered

- `SqlSchema.Column.read` is `private[kyo]`. The custom codecs therefore read through the
  `SqlCodec.Reader` primitives (`r.string()`, `r.bigDecimal()`, `r.int()`) and write through the base
  column.

## Follow-up Items

- [ ] **Breaking for local DBs:** recreate dev databases (`docker compose down -v && docker compose up -d postgres`).
- [x] Push `OrderFilter` / customer search down into SQL.
- [ ] Optional: paginate `search` (`LIMIT`/keyset) and add trigram (`pg_trgm`) indexes once the lists grow.
