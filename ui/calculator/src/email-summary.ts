import { InkConfiguration, ProductDimensions } from '@mpb/catalog-core'
import { type Currency, type Language, LocalizedString, type Money } from '@mpb/shared'
import type { ProductBuilderQuoteResult } from '@mpb/storefront-api'
import type { DraftConfig } from '@mpb/ui-configurator'
import { formatDimension, formatMoney, speedLabel } from '@mpb/ui-shared'

/** The configured product and its price as plain text, for the quote request e-mail. */
export function formatEmailSummary(
  draft: DraftConfig,
  quote: ProductBuilderQuoteResult,
  currency: Currency,
  lang: Language,
): string {
  const { product } = quote.configuration
  const { specs } = product
  const { netTotal, grossTotal } = quote.pricing.effectiveQuote
  const text = (s: LocalizedString) => LocalizedString.text(s, lang)
  const money = (amount: Money) => formatMoney(amount, currency, lang)
  const component = (c: (typeof product.components)[number]) => {
    const print = c.print ? [`${text(c.print.printingMethod.name)} (${InkConfiguration.notation(c.print.ink)})`] : []
    return `  - ${c.key}: ${[text(c.material.name), ...print, ...c.finishes.map(f => text(f.finish.name))].join(', ')}`
  }
  return [
    `Product: ${text(product.categoryName)}`,
    `Dimensions: ${formatDimension(ProductDimensions.finishedBoundingBox(specs.dimensions))}`,
    `Quantity: ${specs.quantity} pcs (Versions: ${specs.versionCount})`,
    `Speed: ${speedLabel(draft.speed, lang)}`,
    'Components:',
    ...product.components.map(component),
    'Price Breakdown:',
    ...quote.localizedBreakdown.map(line => `  - ${line.label}: ${money(line.total)}`),
    `Net Total: ${money(netTotal)}`,
    `Gross Total (incl. VAT): ${money(grossTotal)}`,
  ].join('\n')
}

export type EmailSender = { name: string; email: string; note: string }

/** The e-mail's text: the sender's details (those filled in), then the summary. */
export function formatEmailBody(sender: EmailSender, summary: string): string {
  const line = (label: string, value: string) => (value.trim() ? [`${label}: ${value.trim()}`] : [])
  const header = [...line('From', sender.name), ...line('Reply-To', sender.email), ...line('Note', sender.note)]
  return header.length > 0 ? `${header.join('\n')}\n\n${summary}` : summary
}
