package mpbuilder.ui.kit.i18n

import kyo.*

/** Reactive multi-language runtime backed by `kyo-i18n` Fluent bundles.
  *
  * Generic in the host's language type `L` (the app maps it to a kyo [[Locale]] with `localeOf`), so the kit never
  * depends on a domain language enum: the app keeps its own `language` signal in lockstep with the Fluent locale.
  */
final case class AppI18n[L](
    handle: I18n,
    language: SignalRef[L],
    localeOf: L => Locale
):
  def setLanguage(lang: L): Unit < Sync =
    for
      _ <- language.set(lang)
      _ <- handle.setLocale(localeOf(lang))
    yield ()

  def currentLanguage: L < Sync = language.get

  /** The current Fluent locale, derived from [[language]] (drives the kit components' built-in labels). */
  def locale: Signal[Locale] = language.map(localeOf)

  def t(key: String, args: I18n.Args = Dict.empty): Signal[String] =
    I18n.t(key, args)

  def now(key: String, args: I18n.Args = Dict.empty): String < Sync =
    I18n.now(key, args)

object AppI18n:

  /** In-memory runtime over `bundles` (FTL source per locale, see [[I18nBundles.compose]]). */
  def init[L](bundles: Dict[Locale, String], initial: L, localeOf: L => Locale): AppI18n[L] < Sync =
    for
      handle <- I18n.initInMemory(bundles, localeOf(initial))
      ref    <- Signal.initRef(initial)
    yield AppI18n(handle, ref, localeOf)

/** Composition of Fluent bundles contributed by several UI libraries (each owns the keys its components use). */
object I18nBundles:

  /** Concatenates the FTL sources of every locale, in argument order. A locale missing from one bundle simply gets
    * no keys from it (Fluent then shows a missing-key marker), so callers keep each bundle complete per locale.
    */
  def compose(bundles: Dict[Locale, String]*): Dict[Locale, String] =
    val locales = bundles.flatMap(_.toMap.keys).distinct
    Dict.from(locales.map(l => l -> bundles.flatMap(_.toMap.get(l)).mkString("\n")).toMap)
