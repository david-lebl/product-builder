import type { Database } from '@mpb/platform-db'
import { type PromoBenefit, PromoCode } from '@mpb/pricing-core'
import type { PromoCodeRepository } from '@mpb/pricing-core/ports'

type PromoRow = {
  id: string
  code: string
  is_active: boolean
  benefit_kind: PromoBenefit['_tag']
  benefit_percent: string | null
  benefit_amount: string | null
  benefit_currency: string | null
  valid_from: Date | null
  valid_until: Date | null
  max_uses: number | null
  current_uses: number
  minimum_order_net: string | null
  allowed_categories: string[]
  allowed_segments: string[]
  allowed_customer_ids: string[]
  created_at: Date
}

const benefitOf = (r: PromoRow) => {
  switch (r.benefit_kind) {
    case 'PercentageOff':
      return { _tag: r.benefit_kind, percent: r.benefit_percent }
    case 'FixedAmountOff':
      return { _tag: r.benefit_kind, amount: { amount: r.benefit_amount, currency: r.benefit_currency } }
    case 'FreeDelivery':
      return { _tag: r.benefit_kind }
  }
}

const toDomain = (r: PromoRow): PromoCode =>
  PromoCode.parse({
    id: r.id,
    code: r.code,
    benefit: benefitOf(r),
    constraints: {
      validFrom: r.valid_from?.toISOString(),
      validUntil: r.valid_until?.toISOString(),
      maxUses: r.max_uses ?? undefined,
      currentUses: r.current_uses,
      minimumOrderNet: r.minimum_order_net ?? undefined,
      allowedCategories: r.allowed_categories,
      allowedSegments: r.allowed_segments,
      allowedCustomerIds: r.allowed_customer_ids,
    },
    isActive: r.is_active,
    createdAt: r.created_at.toISOString(),
  })

const benefitColumns = (b: PromoBenefit) => ({
  benefit_kind: b._tag,
  benefit_percent: b._tag === 'PercentageOff' ? b.percent.toString() : null,
  benefit_amount: b._tag === 'FixedAmountOff' ? b.amount.amount.toString() : null,
  benefit_currency: b._tag === 'FixedAmountOff' ? b.amount.currency : null,
})

/** Promo codes are transactional records (redemption counter), stored relationally. */
export function createPostgresPromoCodeRepository(db: Database): PromoCodeRepository {
  return {
    findByCode: async code => {
      const rows = await db.run(
        sql => sql<PromoRow[]>`
          SELECT * FROM pricing.promo_codes WHERE upper(btrim(code)) = ${PromoCode.normalize(code)}`,
      )
      return rows.map(toDomain)[0]
    },
    findById: async id => {
      const rows = await db.run(sql => sql<PromoRow[]>`SELECT * FROM pricing.promo_codes WHERE id = ${id}`)
      return rows.map(toDomain)[0]
    },
    listAll: async () =>
      (await db.run(sql => sql<PromoRow[]>`SELECT * FROM pricing.promo_codes ORDER BY upper(btrim(code))`)).map(
        toDomain,
      ),
    save: p =>
      db.tx(async sql => {
        const c = p.constraints
        const row = {
          id: p.id,
          code: p.code,
          is_active: p.isActive,
          ...benefitColumns(p.benefit),
          valid_from: c.validFrom ?? null,
          valid_until: c.validUntil ?? null,
          max_uses: c.maxUses ?? null,
          current_uses: c.currentUses,
          minimum_order_net: c.minimumOrderNet?.toString() ?? null,
          allowed_categories: c.allowedCategories.toSorted(),
          allowed_segments: c.allowedSegments.toSorted(),
          allowed_customer_ids: c.allowedCustomerIds.toSorted(),
          created_at: p.createdAt,
        }
        await sql`
          DELETE FROM pricing.promo_codes WHERE id = ${p.id} OR upper(btrim(code)) = ${PromoCode.normalize(p.code)}`
        await sql`INSERT INTO pricing.promo_codes ${sql(row)}`
      }),
    delete: async id => {
      await db.run(sql => sql`DELETE FROM pricing.promo_codes WHERE id = ${id}`)
    },
    incrementUsage: async id => {
      await db.run(
        sql => sql`
          UPDATE pricing.promo_codes SET current_uses = current_uses + 1, updated_at = now() WHERE id = ${id}`,
      )
    },
  }
}
