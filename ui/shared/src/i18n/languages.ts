import { Language } from '@mpb/shared'
import { AppI18n, type I18nBundle, I18nBundles } from '@mpb/ui-kit'
import { sharedBundles } from './shared-bundles.ts'

/** Maps the domain `Language` onto Fluent locales and builds the app runtimes: every app's `AppI18n` is the shared
 * bundle plus the bundles of the UI libraries it renders.
 */
export const Languages = {
  toLocale: (lang: Language) => Language.code(lang),
  /** Options of the kit's `<LanguageSwitch>`. */
  switchOptions: [
    { value: 'En', label: 'EN' },
    { value: 'Cs', label: 'CS' },
  ] as const,
  /** `AppI18n` over the shared bundle followed by `bundles` (configurator, storefront, backoffice, …). */
  init: (initial: Language, ...bundles: I18nBundle[]): AppI18n<Language> =>
    new AppI18n(I18nBundles.compose(sharedBundles, ...bundles), initial, Languages.toLocale),
}
