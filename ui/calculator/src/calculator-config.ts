import { CategoryId, type Currency, type Language, Result } from '@mpb/shared'

export type CalculatorConfig = {
  initialLanguage: Language
  initialCurrency: Currency
  initialCategoryId?: CategoryId | undefined
  orderEmail?: string | undefined
}

/** The host page's `options` object: untrusted, every option optional. */
export type CalculatorOptions = Readonly<Record<string, unknown>> | null | undefined

/** A non-blank string option of the host's `options` object. */
export function stringOption(options: CalculatorOptions, name: string): string | undefined {
  const value = options?.[name]
  return value === undefined || value === null ? undefined : String(value).trim() || undefined
}

/** `lang` (`"en"` | `"cs"`), `currency` (`"CZK"` | `"EUR"`), `category` (a `CategoryId`) and `orderEmail`. */
export function parseConfig(options: CalculatorOptions): CalculatorConfig {
  const category = stringOption(options, 'category')
  return {
    initialLanguage: stringOption(options, 'lang')?.toLowerCase() === 'cs' ? 'Cs' : 'En',
    initialCurrency: stringOption(options, 'currency')?.toUpperCase() === 'EUR' ? 'EUR' : 'CZK',
    initialCategoryId: category === undefined ? undefined : Result.toOption(CategoryId.of(category)),
    orderEmail: stringOption(options, 'orderEmail'),
  }
}
