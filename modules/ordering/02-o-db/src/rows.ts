import type { AppliedPromoSnapshot, CartLine, OrderLine } from '@mpb/ordering-core'
import type { Sql } from '@mpb/platform-db'

/** Row values as the driver binds them. */
type Column = string | number | boolean | null | ReturnType<Sql['json']>
export type Row = Record<string, Column>

/** Numbers, decimals and strings as column values (decimals travel as text); absent = `NULL`. */
export const col = (x: { toString(): string } | string | number | undefined): string | null => x?.toString() ?? null

/** A domain value as JSONB (decimals become strings, absent fields vanish). */
export const jsonb = (sql: Sql, x: unknown): Column => sql.json(x as never)

type LineRow = {
  parent_id: string
  line_id: string
  product: unknown
  run_quantity: number
  version_count: number
  speed: string
  copies: number
  weight_grams: string | null
  spec_note?: string | null
  production_note: string | null
  quote_id: string
  pricelist_id: string
  pricelist_version: string
  price_currency: string
  unit_net: string
  tax_rate: string
  unit_tax: string
  unit_gross: string
}

type LineTable = { readonly lines: string; readonly artworks: string; readonly parent: string }
export const cartLineTable: LineTable = {
  lines: 'ordering.cart_lines',
  artworks: 'ordering.cart_line_artworks',
  parent: 'cart_key',
}
export const orderLineTable: LineTable = {
  lines: 'ordering.order_lines',
  artworks: 'ordering.order_line_artworks',
  parent: 'order_id',
}

const lineKey = (parent: string, line: string) => JSON.stringify([parent, line])

/** The lines of the given parents (carts / orders) in line order, as values for the domain schemas to decode. */
export async function loadLines(sql: Sql, t: LineTable, parents: string[]): Promise<Map<string, unknown[]>> {
  const parent = sql(t.parent)
  const rows = await sql<LineRow[]>`
    SELECT *, ${parent} AS parent_id FROM ${sql(t.lines)}
    WHERE ${parent} = ANY(${parents}) ORDER BY ${parent}, position`
  const links = await sql<{ parent_id: string; line_id: string; component_key: string; artwork_id: string }[]>`
    SELECT ${parent} AS parent_id, line_id, component_key, artwork_id FROM ${sql(t.artworks)}
    WHERE ${parent} = ANY(${parents}) ORDER BY component_key`
  const artworks = Map.groupBy(links, l => lineKey(l.parent_id, l.line_id))
  const line = (r: LineRow) => ({
    lineId: r.line_id,
    product: r.product,
    runQuantity: r.run_quantity,
    versionCount: r.version_count,
    speed: r.speed,
    price: {
      quoteId: r.quote_id,
      pricelistId: r.pricelist_id,
      pricelistVersion: r.pricelist_version,
      currency: r.price_currency,
      netAmount: r.unit_net,
      taxRate: r.tax_rate,
      taxAmount: r.unit_tax,
      grossAmount: r.unit_gross,
    },
    artworkIds: Object.fromEntries(
      (artworks.get(lineKey(r.parent_id, r.line_id)) ?? []).map(l => [l.component_key, l.artwork_id]),
    ),
    copies: r.copies,
    weightGrams: r.weight_grams ?? undefined,
    specNote: r.spec_note ?? undefined,
    productionNote: r.production_note ?? undefined,
  })
  return new Map([...Map.groupBy(rows, r => r.parent_id)].map(([k, rs]) => [k, rs.map(line)]))
}

/** Replaces all lines (and artwork links) of one parent. */
export async function replaceLines(
  sql: Sql,
  t: LineTable,
  parentId: string,
  lines: readonly (CartLine | OrderLine)[],
): Promise<void> {
  await sql`DELETE FROM ${sql(t.lines)} WHERE ${sql(t.parent)} = ${parentId}`
  const rows = lines.map(
    (l, position): Row => ({
      [t.parent]: parentId,
      line_id: l.lineId,
      position,
      product: jsonb(sql, l.product),
      run_quantity: l.runQuantity,
      version_count: l.versionCount,
      speed: l.speed,
      copies: l.copies,
      weight_grams: col(l.weightGrams),
      ...(t === orderLineTable && { spec_note: ('specNote' in l && l.specNote) || null }),
      production_note: col(l.productionNote),
      quote_id: l.price.quoteId,
      pricelist_id: l.price.pricelistId,
      pricelist_version: l.price.pricelistVersion,
      price_currency: l.price.currency,
      unit_net: col(l.price.netAmount),
      tax_rate: col(l.price.taxRate),
      unit_tax: col(l.price.taxAmount),
      unit_gross: col(l.price.grossAmount),
    }),
  )
  await sql`INSERT INTO ${sql(t.lines)} ${sql(rows)}`
  const links = lines.flatMap(l =>
    Object.entries(l.artworkIds).map(([component_key, artwork_id]) => ({
      [t.parent]: parentId,
      line_id: l.lineId,
      component_key,
      artwork_id,
    })),
  )
  if (links.length > 0) await sql`INSERT INTO ${sql(t.artworks)} ${sql(links)}`
}

/** The promo columns, all set or all `NULL`. */
export const promoValue = (
  codeId: string | null,
  code: string | null,
  discountNet: string | null,
  freeDelivery: boolean | null,
) => (codeId === null ? undefined : { codeId, code, discountNet, freeDelivery })
export const promoColumns = (promo: AppliedPromoSnapshot | undefined) => ({
  promo_code_id: col(promo?.codeId),
  promo_code: col(promo?.code),
  promo_free_delivery: promo?.freeDelivery ?? null,
})
