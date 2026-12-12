package mpbuilder.ui.kit.i18n

import com.raquo.laminar.api.L.Signal
import mpbuilder.ui.kit.reactive.VarRef
import zio.*

/** A language of the UI, by its code (`en`, `cs`). Picks a Fluent bundle and the kit's built-in [[KitLabels]]. */
final case class Locale(code: String) derives CanEqual

/** Reactive multi-language runtime over Fluent bundles (the interpolation-only subset, see [[Ftl]]).
  *
  * Generic in the host's language type `L` (the app maps it to a [[Locale]] with `localeOf`), so the kit never
  * depends on a domain language enum. A key that is missing (or defined but empty) renders as its miss marker
  * `‹key›`, never as a silent fallback to another locale.
  */
final class AppI18n[L] private (bundles: Map[Locale, Ftl.Bundle], val language: VarRef[L], localeOf: L => Locale):

  def setLanguage(lang: L): UIO[Unit] = language.set(lang)

  def currentLanguage: UIO[L] = language.get

  /** The current locale, derived from [[language]] (drives the kit components' built-in labels). */
  def locale: Signal[Locale] = language.map(localeOf)

  /** The translation of `key`, re-rendered on every language change (and on every change of a `Signal[String]`
    * argument). Other arguments (`String`, numbers, `Boolean`) are formatted with `toString`.
    */
  def t(key: String, args: Map[String, Any] = Map.empty): Signal[String] =
    val signals = args.toList.collect { case (name, s: Signal[?]) => name -> s.asInstanceOf[Signal[String]] }
    if signals.isEmpty then locale.map(loc => lookup(loc, key, args))
    else
      Signal
        .combineSeq(signals.map(_._2))
        .combineWithFn(locale)((values, loc) => lookup(loc, key, args ++ signals.map(_._1).zip(values)))

  /** The translation of `key` in the current language, read once (for values that must not re-translate later). */
  def now(key: String, args: Map[String, Any] = Map.empty): UIO[String] =
    language.get.map(lang => lookup(localeOf(lang), key, args))

  /** [[now]], synchronously (render code, event handlers). */
  def nowSync(key: String, args: Map[String, Any] = Map.empty): String =
    lookup(localeOf(language.now()), key, args)

  /** The translation of `key` in `locale`. */
  def lookup(locale: Locale, key: String, args: Map[String, Any] = Map.empty): String =
    bundles.get(locale).flatMap(_.get(key)) match
      case Some(message) => message.render(args.view.mapValues(_.toString).toMap)
      case None          => s"${AppI18n.MissOpen}$key${AppI18n.MissClose}"

object AppI18n:

  val MissOpen: Char  = '‹'
  val MissClose: Char = '›'

  /** A runtime over `bundles` (FTL source per locale, see [[I18nBundles.compose]]). */
  def make[L](bundles: Map[Locale, String], initial: L, localeOf: L => Locale): UIO[AppI18n[L]] =
    ZIO.succeed(unsafeMake(bundles, initial, localeOf))

  /** [[make]], synchronously (boot code). */
  def unsafeMake[L](bundles: Map[Locale, String], initial: L, localeOf: L => Locale): AppI18n[L] =
    new AppI18n(bundles.map((loc, ftl) => loc -> Ftl.parse(ftl)), VarRef(initial), localeOf)

/** Composition of Fluent bundles contributed by several UI libraries (each owns the keys its components use). */
object I18nBundles:

  /** Concatenates the FTL sources of every locale, in argument order. A locale missing from one bundle simply gets
    * no keys from it (lookups then show a miss marker), so callers keep each bundle complete per locale.
    */
  def compose(bundles: Map[Locale, String]*): Map[Locale, String] =
    val locales = bundles.flatMap(_.keys).distinct
    locales.map(l => l -> bundles.flatMap(_.get(l)).mkString("\n")).toMap

/** The interpolation-only subset of Fluent (`.ftl`): `id = pattern` messages, indented continuation lines joined
  * with a space, `#` comments and blank lines skipped; within a pattern only `{ $name }` placeholders are
  * recognized (any other brace stays literal text). Lines outside the subset are reported on the console.
  */
object Ftl:

  enum Part derives CanEqual:
    case Literal(text: String)
    case VarRef(name: String)

  /** A parsed message; a reference with no matching argument renders as `{$name}`, visibly. */
  final case class Message(parts: List[Part]):
    def render(args: Map[String, String]): String =
      parts.map {
        case Part.Literal(text) => text
        case Part.VarRef(name)  => args.getOrElse(name, s"{$$$name}")
      }.mkString

  type Bundle = Map[String, Message]

  private val KeyLine = "^([A-Za-z][A-Za-z0-9_-]*)[ \\t]*=[ \\t]*(.*)$".r

  def parse(ftl: String): Bundle =
    val done          = scala.collection.mutable.LinkedHashMap.empty[String, String]
    val ignored       = scala.collection.mutable.ListBuffer.empty[String]
    var key           = Option.empty[String]
    var buf           = ""
    def flush(): Unit =
      key.filter(_ => buf.trim.nonEmpty).foreach(k => done.update(k, buf))
      key = None
      buf = ""
    ftl.linesIterator.zipWithIndex.foreach { (line, index) =>
      if line.isBlank || line.trim.startsWith("#") then flush()
      else
        line match
          case KeyLine(k, value) =>
            flush()
            key = Some(k)
            buf = value
          case _ if key.isDefined && (line.startsWith(" ") || line.startsWith("\t")) =>
            buf = s"$buf ${line.trim}"
          case _ =>
            flush()
            ignored += s"${index + 1}: ${line.trim}"
    }
    flush()
    if ignored.nonEmpty then
      org.scalajs.dom.console.warn(
        s"i18n: ignored ${ignored.size} line(s) outside the supported Fluent subset: ${ignored.take(5).mkString("; ")}"
      )
    done.view.mapValues(v => Message(parsePattern(v))).toMap

  private def parsePattern(raw: String): List[Part] =
    @scala.annotation.tailrec
    def loop(i: Int, acc: Vector[Part]): Vector[Part] =
      if i >= raw.length then acc
      else
        val open = raw.indexOf('{', i)
        if open < 0 then acc :+ Part.Literal(raw.substring(i))
        else
          val close = raw.indexOf('}', open)
          if close < 0 then acc :+ Part.Literal(raw.substring(i))
          else
            val inner = raw.substring(open + 1, close).trim
            if inner.startsWith("$") && isIdent(inner.drop(1)) then
              val lit = if open > i then Vector(Part.Literal(raw.substring(i, open))) else Vector.empty
              loop(close + 1, (acc ++ lit) :+ Part.VarRef(inner.drop(1)))
            else loop(open + 1, acc :+ Part.Literal(raw.substring(i, open + 1)))
    loop(0, Vector.empty).toList

  private def isIdent(s: String): Boolean =
    s.nonEmpty && s.head.isLetter && s.forall(c => c.isLetterOrDigit || c == '_' || c == '-')
