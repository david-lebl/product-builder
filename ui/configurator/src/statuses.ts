import { type CatalogError, RuleId } from '@mpb/catalog-core'
import type { OrderLineId } from '@mpb/ordering-core'
import { type AsyncResult, LocalizedString, type Result } from '@mpb/shared'
import type { PriceMatrix, ProductBuilderQuoteResult, StorefrontError } from '@mpb/storefront-api'
import { isAbort } from '@mpb/ui-kit'
import type { PriceMatrixStatus } from '@mpb/ui-shared'

export type QuoteStatus =
  | { _tag: 'Loading' }
  | { _tag: 'Ready'; result: ProductBuilderQuoteResult }
  | { _tag: 'Failed'; error: StorefrontError }

/** Where the shopper goes once an edited cart line is saved. */
export type CartLineReturn = 'CartDrawer' | 'Checkout'

/** A cart line re-opened in the configurator. `Edit` saves back into the line; `Copy` adds the result as a new line (a
 * slight alternative), leaving the source line untouched.
 */
export type CartLineMode =
  { _tag: 'Edit'; editedLineId: OrderLineId; returnTo: CartLineReturn } | { _tag: 'Copy'; sourceLineId: OrderLineId }
export const CartLineMode = {
  /** The cart line this mode was opened from. */
  lineId: (mode: CartLineMode): OrderLineId => (mode._tag === 'Edit' ? mode.editedLineId : mode.sourceLineId),
}

/** Feedback phase of the "Add to cart" button (idle → adding → added ✓ → idle). */
export type CartFeedback = 'Idle' | 'Adding' | 'Added'

/** A failed call as an error to show, tagged with the call's `ruleId`: a crash or a lost connection must not leave the
 * shopper with an endless "Calculating…".
 */
async function outcome<A>(call: AsyncResult<A, StorefrontError>, ruleId: string): AsyncResult<A, StorefrontError> {
  try {
    return await call
  } catch (e) {
    if (isAbort(e)) throw e
    console.error(`Call failed (${ruleId}):`, e)
    const reason = LocalizedString.make((e instanceof Error && e.message) || 'Unexpected error')
    const error: CatalogError = { _tag: 'RuleViolation', ruleId: RuleId.unsafe(ruleId), reason }
    return { ok: false, error: { _tag: 'CatalogFailure', error } } satisfies Result<A, StorefrontError>
  }
}

/** The outcome of a quote call as a status (see `outcome` for `ruleId`). */
export async function quoteStatusOf(
  call: AsyncResult<ProductBuilderQuoteResult, StorefrontError>,
  ruleId: string,
): Promise<QuoteStatus> {
  const r = await outcome(call, ruleId)
  return r.ok ? { _tag: 'Ready', result: r.value } : { _tag: 'Failed', error: r.error }
}

/** The outcome of a price-matrix call as a status (see `outcome` for `ruleId`). */
export async function matrixStatusOf(
  call: AsyncResult<PriceMatrix, StorefrontError>,
  ruleId: string,
): Promise<PriceMatrixStatus> {
  const r = await outcome(call, ruleId)
  return r.ok ? { _tag: 'Ready', matrix: r.value } : { _tag: 'Failed', error: r.error }
}
