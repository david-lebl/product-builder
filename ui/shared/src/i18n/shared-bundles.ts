import type { I18nBundle } from '@mpb/ui-kit'
import cs from './cs.ftl.ts'
import en from './en.ftl.ts'

/** EN & CS Fluent keys of the domain widgets shared by several apps: brand, network activity, artwork upload, company
 * lookup, production notes, price matrix, order labels, …
 */
export const sharedBundles: I18nBundle = { en, cs }
