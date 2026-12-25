import { FluentBundle, FluentResource } from '@fluent/bundle'
import { untrack } from 'solid-js'
import { type Ref, ref } from '../reactive/ref.ts'

/** A language of the UI by its code (`en`, `cs`). Picks a Fluent bundle and the kit's built-in `KitLabels`. */
export type Locale = string

/** FTL source per locale. */
export type I18nBundle = Readonly<Record<Locale, string>>

export type I18nArgs = Readonly<Record<string, { toString(): string }>>

export const MISS_OPEN = '‹'
export const MISS_CLOSE = '›'

/** Composition of Fluent bundles contributed by several UI libraries (each owns the keys its components use). */
export const I18nBundles = {
  /** Concatenates the FTL sources of every locale, in argument order (a later definition of a key wins). A locale
   * missing from one bundle gets no keys from it, so callers keep each bundle complete per locale.
   */
  compose(...bundles: readonly I18nBundle[]): I18nBundle {
    const locales = new Set(bundles.flatMap(b => Object.keys(b)))
    return Object.fromEntries([...locales].map(l => [l, bundles.flatMap(b => b[l] ?? []).join('\n')]))
  },
}

function parse(locale: Locale, ftl: string): FluentBundle {
  // Copy goes into plain text nodes and attributes: no bidi isolation characters, wrapped lines joined with a space.
  const bundle = new FluentBundle(locale, { useIsolating: false, transform: text => text.replace(/\s*\n\s*/g, ' ') })
  bundle.addResource(new FluentResource(ftl), { allowOverrides: true })
  return bundle
}

/** Reactive multi-language runtime over Fluent bundles.
 *
 * Generic in the host's language type `L` (mapped to a locale by `localeOf`), so the kit never depends on a domain
 * language type. A missing key renders as its miss marker `‹key›`, never as a silent fallback to another locale; a
 * missing argument renders as `{$name}`.
 */
export class AppI18n<L> {
  readonly language: Ref<L>
  readonly #bundles: ReadonlyMap<Locale, FluentBundle>
  readonly #localeOf: (language: L) => Locale

  constructor(bundles: I18nBundle, initial: L, localeOf: (language: L) => Locale) {
    this.#bundles = new Map(Object.entries(bundles).map(([locale, ftl]) => [locale, parse(locale, ftl)]))
    this.#localeOf = localeOf
    this.language = ref(initial)
  }

  setLanguage(language: L): void {
    this.language.set(language)
  }

  /** The current locale (drives the kit components' built-in labels); tracked. */
  locale(): Locale {
    return this.#localeOf(this.language())
  }

  /** The translation of `key` in the current language; tracked, so views re-translate on a language change. */
  t(key: string, args?: I18nArgs): string {
    return this.lookup(this.locale(), key, args)
  }

  /** `t` without tracking, for values that must not re-translate later. */
  now(key: string, args?: I18nArgs): string {
    return untrack(() => this.t(key, args))
  }

  /** The translation of `key` in `locale`. */
  lookup(locale: Locale, key: string, args: I18nArgs = {}): string {
    const bundle = this.#bundles.get(locale)
    const pattern = bundle?.getMessage(key)?.value
    if (!bundle || !pattern) return `${MISS_OPEN}${key}${MISS_CLOSE}`
    // Arguments are formatted by the caller: as strings they bypass Fluent's locale number formatting.
    const texts = Object.fromEntries(
      Object.entries(args).flatMap(([name, value]) => (value === undefined ? [] : [[name, String(value)]])),
    )
    return bundle.formatPattern(pattern, texts, [])
  }
}
