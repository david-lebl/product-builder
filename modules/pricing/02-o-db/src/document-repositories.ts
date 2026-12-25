import type { Database, Sql } from '@mpb/platform-db'
import { AgreementTarget, CustomerPriceAgreement, Pricelist, ProductionCostSheet } from '@mpb/pricing-core'
import type { CostSheetRepository, CustomerAgreementRepository, PricelistRepository } from '@mpb/pricing-core/ports'
import type { Currency } from '@mpb/shared'

/** Pricelists, agreements and cost sheets are stored whole as JSONB documents. */
type DocRow = { doc: unknown }

/** Binds a domain value as JSONB (decimals print as strings). */
const document = (sql: Sql, value: Pricelist | CustomerPriceAgreement | ProductionCostSheet) =>
  sql.json(value as unknown as Parameters<Sql['json']>[0])

export function createPostgresPricelistRepository(db: Database): PricelistRepository {
  const decode = (r: DocRow) => Pricelist.parse(r.doc)
  return {
    findActive: async currency => {
      const rows = await db.run(sql => sql<DocRow[]>`SELECT doc FROM pricing.pricelists WHERE currency = ${currency}`)
      return rows.map(decode)[0]
    },
    listAll: async () =>
      (await db.run(sql => sql<DocRow[]>`SELECT doc FROM pricing.pricelists ORDER BY currency`)).map(decode),
    save: async p => {
      await db.run(
        sql => sql`
          INSERT INTO pricing.pricelists (currency, id, version, doc)
          VALUES (${p.currency}, ${p.id}, ${p.version}, ${document(sql, p)})
          ON CONFLICT (currency) DO UPDATE SET
            id = EXCLUDED.id, version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()`,
      )
    },
  }
}

export function createPostgresCustomerAgreementRepository(db: Database): CustomerAgreementRepository {
  const decode = (r: DocRow) => CustomerPriceAgreement.parse(r.doc)
  const find = async (target: AgreementTarget, currency: Currency) => {
    const rows = await db.run(
      sql => sql<DocRow[]>`
        SELECT doc FROM pricing.customer_agreements
        WHERE target_kind = ${target._tag} AND target_ref = ${AgreementTarget.ref(target)} AND currency = ${currency}`,
    )
    return rows.map(decode)[0]
  }
  return {
    findForCustomer: (customerId, currency) => find(AgreementTarget.customer(customerId), currency),
    findForTier: (tier, currency) => find(AgreementTarget.tier(tier), currency),
    listAll: async () =>
      (await db.run(sql => sql<DocRow[]>`SELECT doc FROM pricing.customer_agreements ORDER BY position`)).map(decode),
    save: async a => {
      await db.run(
        sql => sql`
          INSERT INTO pricing.customer_agreements (target_kind, target_ref, currency, doc)
          VALUES (${a.target._tag}, ${AgreementTarget.ref(a.target)}, ${a.currency}, ${document(sql, a)})
          ON CONFLICT (target_kind, target_ref, currency) DO UPDATE SET doc = EXCLUDED.doc, updated_at = now()`,
      )
    },
    delete: async (target, currency) => {
      await db.run(
        sql => sql`
          DELETE FROM pricing.customer_agreements
          WHERE target_kind = ${target._tag} AND target_ref = ${AgreementTarget.ref(target)} AND currency = ${currency}`,
      )
    },
  }
}

export function createPostgresCostSheetRepository(db: Database): CostSheetRepository {
  const decode = (r: DocRow) => ProductionCostSheet.parse(r.doc)
  return {
    findActive: async currency => {
      const rows = await db.run(sql => sql<DocRow[]>`SELECT doc FROM pricing.cost_sheets WHERE currency = ${currency}`)
      return rows.map(decode)[0]
    },
    listAll: async () =>
      (await db.run(sql => sql<DocRow[]>`SELECT doc FROM pricing.cost_sheets ORDER BY currency`)).map(decode),
    save: async s => {
      await db.run(
        sql => sql`
          INSERT INTO pricing.cost_sheets (currency, doc) VALUES (${s.currency}, ${document(sql, s)})
          ON CONFLICT (currency) DO UPDATE SET doc = EXCLUDED.doc, updated_at = now()`,
      )
    },
  }
}
