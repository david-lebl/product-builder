package mpbuilder.ui.kit.i18n

import com.raquo.airstream.core.Signal
import kyo.{<, Frame, Sync}
import mpbuilder.ui.kit.state.Ref

/** Reactive multi-language runtime over Fluent bundles ([[Fluent]]).
  *
  * Generic in the host's language type `L` (mapped to a [[Locale]] with `localeOf`), so the kit never depends on a
  * domain language enum. Switching [[language]] re-renders every [[t]] leaf.
  */
final class AppI18n[L] private (
    bundles: Map[Locale, Fluent.Bundle],
    val language: Ref[L],
    val localeOf: L => Locale
):
  def setLanguage(lang: L)(using Frame): Unit < Sync = language.set(lang)

  def currentLanguage(using Frame): L < Sync = language.get

  /** The current Fluent locale, derived from [[language]] (drives the kit components' built-in labels). */
  def locale: Signal[Locale] = language.signal.map(localeOf)

  /** The message `key` in the current language, re-rendered when the language changes. */
  def t(key: String, args: Map[String, Any] = Map.empty): Signal[String] =
    language.signal.map(lang => format(localeOf(lang), key, args))

  /** The message `key` in the current language, read once (inside a Kyo workflow). */
  def now(key: String, args: Map[String, Any] = Map.empty)(using Frame): String < Sync =
    language.get.map(lang => format(localeOf(lang), key, args))

  /** The message `key` in the current language, read once (inside a view or boot code). */
  def string(key: String, args: Map[String, Any] = Map.empty): String =
    format(localeOf(language.now()), key, args)

  /** The message `key` in `locale`. */
  def format(locale: Locale, key: String, args: Map[String, Any] = Map.empty): String =
    bundles.get(locale) match
      case Some(bundle) => bundle.format(key, args.view.mapValues(_.toString).toMap)
      case None         => s"${Fluent.MissOpen}$key${Fluent.MissClose}"

  /** Every key of `locale`'s bundle (bundle completeness checks). */
  def keys(locale: Locale): Set[String] = bundles.get(locale).fold(Set.empty)(_.messages.keySet)

object AppI18n:

  /** A runtime over `bundles` (FTL source per locale, see [[I18nBundles.compose]]). Lines outside the Fluent subset
    * are reported on the console.
    */
  def make[L](bundles: Map[Locale, String], initial: L, localeOf: L => Locale): AppI18n[L] =
    val parsed = bundles.map { (locale, ftl) =>
      val (bundle, ignored) = Fluent.parse(ftl)
      if ignored.nonEmpty then
        System.err.println(
          s"i18n (${locale.code}): ignored ${ignored.size} line(s) outside the Fluent subset: ${ignored.take(5).mkString("; ")}"
        )
      locale -> bundle
    }
    new AppI18n(parsed, Ref.make(initial), localeOf)

  def init[L](bundles: Map[Locale, String], initial: L, localeOf: L => Locale)(using Frame): AppI18n[L] < Sync =
    Sync.defer(make(bundles, initial, localeOf))

/** Composition of Fluent bundles contributed by several UI libraries (each owns the keys its components use). */
object I18nBundles:

  /** Concatenates the FTL sources of every locale, in argument order. A locale missing from one bundle simply gets
    * no keys from it (a missing-key marker then shows), so callers keep each bundle complete per locale.
    */
  def compose(bundles: Map[Locale, String]*): Map[Locale, String] =
    val locales = bundles.flatMap(_.keys).distinct
    locales.map(l => l -> bundles.flatMap(_.get(l)).mkString("\n")).toMap
