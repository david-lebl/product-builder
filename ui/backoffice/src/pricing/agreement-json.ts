import { CustomerPriceAgreement } from '@mpb/pricing-core'
import { err, ok, type Result } from '@mpb/shared'

/** JSON mode of the agreement editor: the exact wire / JSONB shape of `CustomerPriceAgreement`. Decoding goes through
 * the domain schema, so percentages, ids and tier lists are validated exactly like by the HTTP API and the database.
 */
export const AgreementJson = {
  encode: (agreement: CustomerPriceAgreement): string => JSON.stringify(agreement, null, 2),

  decode: (json: string): Result<CustomerPriceAgreement, string> => {
    if (!json.trim()) return err('JSON is empty')
    let raw: unknown
    try {
      raw = JSON.parse(json)
    } catch (e) {
      return err(e instanceof Error ? e.message : String(e))
    }
    const parsed = CustomerPriceAgreement.safeParse(raw)
    if (parsed.success) return ok(parsed.data)
    return err(parsed.error.issues.map(i => (i.path.length ? `${i.path.join('.')}: ` : '') + i.message).join('; '))
  },
}
