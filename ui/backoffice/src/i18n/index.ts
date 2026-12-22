import type { Language } from '@mpb/shared'
import type { AppI18n, I18nBundle } from '@mpb/ui-kit'
import { Languages } from '@mpb/ui-shared'
import cs from './cs.ftl.ts'
import en from './en.ftl.ts'

/** EN & CS Fluent keys of the staff backoffice. The unified demo composes them with the storefront bundles into one `AppI18n`. */
export const adminBundles: I18nBundle = { en, cs }

/** The app's `AppI18n`: the shared bundle plus every bundle this library renders. */
export const adminI18n = (initial: Language): AppI18n<Language> => Languages.init(initial, adminBundles)
