import type { Language } from '@mpb/shared'
import { configuratorBundles } from '@mpb/ui-configurator'
import type { AppI18n, I18nBundle } from '@mpb/ui-kit'
import { Languages } from '@mpb/ui-shared'
import cs from './cs.ftl.ts'
import en from './en.ftl.ts'

/** EN & CS Fluent keys of the storefront: navigation, catalog, product detail, cart, checkout, account. */
export const storefrontBundles: I18nBundle = { en, cs }

/** The app's `AppI18n`: the shared bundle plus every bundle this library renders. */
export const storefrontI18n = (initial: Language): AppI18n<Language> =>
  Languages.init(initial, configuratorBundles, storefrontBundles)
