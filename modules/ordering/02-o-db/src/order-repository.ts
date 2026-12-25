import type { DeliverySelection, OrderActor, OrderStatus } from '@mpb/ordering-core'
import { Order, type OrderRepository, OrderSearch } from '@mpb/ordering-core/ports'
import type { Database, Sql } from '@mpb/platform-db'
import { col, loadLines, orderLineTable, promoColumns, promoValue, type Row, replaceLines } from './rows.ts'

type OrderRow = {
  id: string
  order_number: string
  status: string
  status_reason: string | null
  previous_status: string | null
  previous_status_reason: string | null
  placed_at: Date
  customer_note: string | null
  customer_id: string | null
  customer_segment: string
  customer_name: string
  customer_email: string
  customer_phone: string | null
  company_name: string | null
  company_reg_no: string | null
  company_vat_id: string | null
  customer_language: string
  billing_street: string
  billing_city: string
  billing_postal_code: string
  billing_country_code: string
  delivery_kind: DeliverySelection['_tag']
  pickup_location_id: string | null
  courier_service_id: string | null
  shipping_street: string | null
  shipping_city: string | null
  shipping_postal_code: string | null
  shipping_country_code: string | null
  shipping_fee_net: string | null
  shipping_tax_rate: string | null
  payment_method: string
  payment_status: string
  payment_reference: string | null
  payment_confirmed_at: Date | null
  currency: string
  lines_net_total: string
  shipping_net: string
  promo_discount_net: string
  tax_total: string
  grand_total_gross: string
  promo_code_id: string | null
  promo_code: string | null
  promo_discount_snapshot: string | null
  promo_free_delivery: boolean | null
  access_key: string | null
}
type EventRow = {
  order_id: string
  from_status: string | null
  from_reason: string | null
  to_status: string
  to_reason: string | null
  actor_kind: OrderActor['_tag']
  actor_ref: string | null
  actor_name: string | null
  note: string | null
  occurred_at: Date
}
type NoteRow = { order_id: string; author_id: string; author_name: string | null; text: string; created_at: Date }

// Rows become plain values which the `Order` schema decodes and validates as a whole.

const status = (kind: string | null, reason: string | null) =>
  kind === null ? undefined : { _tag: kind, reason: reason ?? undefined }

const delivery = (r: OrderRow) =>
  r.delivery_kind === 'ShopPickup'
    ? { _tag: 'ShopPickup', locationId: r.pickup_location_id }
    : {
        _tag: 'Courier',
        serviceId: r.courier_service_id,
        shippingAddress: {
          street: r.shipping_street,
          city: r.shipping_city,
          postalCode: r.shipping_postal_code,
          countryCode: r.shipping_country_code,
        },
        shippingFeeNet: r.shipping_fee_net,
        shippingTaxRate: r.shipping_tax_rate,
      }

const actor = (r: EventRow) => {
  const ref = r.actor_ref ?? undefined
  const name = r.actor_name ?? undefined
  switch (r.actor_kind) {
    case 'System':
      return { _tag: 'System' }
    case 'Customer':
      return { _tag: 'Customer', customerId: ref, name }
    case 'Employee':
      return { _tag: 'Employee', employeeId: ref, name }
  }
}

const statusEvent = (r: EventRow) => ({
  from: status(r.from_status, r.from_reason),
  to: status(r.to_status, r.to_reason),
  actor: actor(r),
  note: r.note ?? undefined,
  occurredAt: r.occurred_at.toISOString(),
})

const internalNote = (r: NoteRow) => ({
  authorId: r.author_id,
  authorName: r.author_name ?? undefined,
  text: r.text,
  createdAt: r.created_at.toISOString(),
})

const decode = (r: OrderRow, lines: unknown[], events: EventRow[], notes: NoteRow[]): Order =>
  Order.parse({
    id: r.id,
    orderNumber: r.order_number,
    customer: {
      customerId: r.customer_id ?? undefined,
      segment: r.customer_segment,
      fullName: r.customer_name,
      email: r.customer_email,
      phone: r.customer_phone ?? undefined,
      companyName: r.company_name ?? undefined,
      companyRegNo: r.company_reg_no ?? undefined,
      vatId: r.company_vat_id ?? undefined,
      language: r.customer_language,
    },
    billingAddress: {
      street: r.billing_street,
      city: r.billing_city,
      postalCode: r.billing_postal_code,
      countryCode: r.billing_country_code,
    },
    delivery: delivery(r),
    payment: {
      method: r.payment_method,
      status: r.payment_status,
      externalReference: r.payment_reference ?? undefined,
      confirmedAt: r.payment_confirmed_at?.toISOString(),
    },
    status: status(r.status, r.status_reason),
    lines,
    totals: {
      linesNetTotal: r.lines_net_total,
      shippingNet: r.shipping_net,
      taxTotal: r.tax_total,
      grandTotalGross: r.grand_total_gross,
      currency: r.currency,
      promoDiscountNet: r.promo_discount_net,
    },
    customerNote: r.customer_note ?? undefined,
    placedAt: r.placed_at.toISOString(),
    appliedPromo: promoValue(r.promo_code_id, r.promo_code, r.promo_discount_snapshot, r.promo_free_delivery),
    statusHistory: events.map(statusEvent),
    internalNotes: notes.map(internalNote),
    previousStatusBeforeHold: status(r.previous_status, r.previous_status_reason),
    accessKey: r.access_key ?? undefined,
  })

const reasonOf = (s: OrderStatus | undefined) => (s && 'reason' in s ? s.reason : null)

const orderRow = (o: Order): Row => {
  const { customer: c, billingAddress: b, totals: t, payment: p, appliedPromo: promo } = o
  const courier = o.delivery._tag === 'Courier' ? o.delivery : undefined
  const ship = courier?.shippingAddress
  return {
    id: o.id,
    order_number: o.orderNumber,
    status: o.status._tag,
    status_reason: reasonOf(o.status),
    previous_status: col(o.previousStatusBeforeHold?._tag),
    previous_status_reason: reasonOf(o.previousStatusBeforeHold),
    placed_at: o.placedAt,
    customer_note: col(o.customerNote),
    customer_id: col(c.customerId),
    customer_segment: c.segment,
    customer_name: c.fullName,
    customer_email: c.email,
    customer_phone: col(c.phone),
    company_name: col(c.companyName),
    company_reg_no: col(c.companyRegNo),
    company_vat_id: col(c.vatId),
    customer_language: c.language,
    billing_street: b.street,
    billing_city: b.city,
    billing_postal_code: b.postalCode,
    billing_country_code: b.countryCode,
    delivery_kind: o.delivery._tag,
    pickup_location_id: o.delivery._tag === 'ShopPickup' ? o.delivery.locationId : null,
    courier_service_id: col(courier?.serviceId),
    shipping_street: col(ship?.street),
    shipping_city: col(ship?.city),
    shipping_postal_code: col(ship?.postalCode),
    shipping_country_code: col(ship?.countryCode),
    shipping_fee_net: col(courier?.shippingFeeNet),
    shipping_tax_rate: col(courier?.shippingTaxRate),
    payment_method: p.method,
    payment_status: p.status,
    payment_reference: col(p.externalReference),
    payment_confirmed_at: col(p.confirmedAt),
    currency: t.currency,
    lines_net_total: col(t.linesNetTotal),
    shipping_net: col(t.shippingNet),
    promo_discount_net: col(t.promoDiscountNet),
    tax_total: col(t.taxTotal),
    grand_total_gross: col(t.grandTotalGross),
    ...promoColumns(promo),
    promo_discount_snapshot: col(promo?.discountNet),
    access_key: col(o.accessKey),
  }
}

const actorColumns = (a: OrderActor): Row => {
  switch (a._tag) {
    case 'System':
      return { actor_kind: 'System', actor_ref: null, actor_name: null }
    case 'Customer':
      return { actor_kind: 'Customer', actor_ref: col(a.customerId), actor_name: a.name }
    case 'Employee':
      return { actor_kind: 'Employee', actor_ref: a.employeeId, actor_name: col(a.name) }
  }
}

type Fragment = ReturnType<Sql>

/** Orders are stored relationally: the order row, its lines (+ artwork links), staff notes and an insert-only
 * `order_status_events` table that is the source of truth for the audit timeline.
 */
export function createPostgresOrderRepository(db: Database): OrderRepository {
  const load = (condition: (sql: Sql) => Fragment): Promise<Order[]> =>
    db.run(async sql => {
      const rows = await sql<OrderRow[]>`
        SELECT * FROM ordering.orders WHERE ${condition(sql)} ORDER BY placed_at DESC, id COLLATE "C" DESC`
      if (rows.length === 0) return []
      const ids = rows.map(r => r.id)
      const lines = await loadLines(sql, orderLineTable, ids)
      const events = Map.groupBy(
        await sql<EventRow[]>`
          SELECT * FROM ordering.order_status_events WHERE order_id = ANY(${ids}) ORDER BY order_id, seq`,
        e => e.order_id,
      )
      const notes = Map.groupBy(
        await sql<NoteRow[]>`
          SELECT * FROM ordering.order_internal_notes WHERE order_id = ANY(${ids}) ORDER BY order_id, position`,
        n => n.order_id,
      )
      return rows.map(r => decode(r, lines.get(r.id) ?? [], events.get(r.id) ?? [], notes.get(r.id) ?? []))
    })

  return {
    findById: async id => (await load(sql => sql`id = ${id}`))[0],
    findByAccessKey: async key => (await load(sql => sql`access_key = ${key}`))[0],

    search: filter =>
      load(sql => {
        // `strpos`, unlike `LIKE`, needs no escaping of `%` and `_`.
        const q = OrderSearch.needle(filter)
        // Never empty: the driver would bind an empty list as a parameter.
        const conditions = [
          sql`TRUE`,
          filter.statuses.length > 0 && sql`AND status = ANY(${filter.statuses})`,
          filter.paymentStatus && sql`AND payment_status = ${filter.paymentStatus}`,
          filter.customerId && sql`AND customer_id = ${filter.customerId}`,
          q &&
            sql`AND (strpos(lower(order_number), ${q}) > 0 OR strpos(lower(customer_name), ${q}) > 0
              OR strpos(lower(customer_email), ${q}) > 0 OR strpos(lower(company_name), ${q}) > 0
              OR strpos(lower(company_reg_no), ${q}) > 0)`,
        ].filter(c => typeof c === 'object')
        return sql`${conditions}`
      }),

    save: order =>
      db.tx(async sql => {
        const row = orderRow(order)
        await sql`
          INSERT INTO ordering.orders ${sql(row)}
          ON CONFLICT (id) DO UPDATE SET ${sql(row)}, updated_at = now()`
        // Lines are editable by staff until dispatch: replace them wholesale.
        await replaceLines(sql, orderLineTable, order.id, order.lines)
        await sql`DELETE FROM ordering.order_internal_notes WHERE order_id = ${order.id}`
        const notes = order.internalNotes.map((n, position) => ({
          order_id: order.id,
          position,
          author_id: n.authorId,
          author_name: col(n.authorName),
          text: n.text,
          created_at: n.createdAt,
        }))
        if (notes.length > 0) await sql`INSERT INTO ordering.order_internal_notes ${sql(notes)}`
        // Append only the status events not yet persisted (history is immutable).
        const [persisted] = await sql<{ n: number }[]>`
          SELECT count(*) AS n FROM ordering.order_status_events WHERE order_id = ${order.id}`
        const events = order.statusHistory
          .map(
            (e, seq): Row => ({
              order_id: order.id,
              seq,
              from_status: col(e.from?._tag),
              from_reason: reasonOf(e.from),
              to_status: e.to._tag,
              to_reason: reasonOf(e.to),
              ...actorColumns(e.actor),
              note: col(e.note),
              occurred_at: e.occurredAt,
            }),
          )
          .slice(persisted!.n)
        if (events.length > 0)
          await sql`INSERT INTO ordering.order_status_events ${sql(events)} ON CONFLICT (order_id, seq) DO NOTHING`
      }),
  }
}
