package mpbuilder.ui.kit.i18n

/** A Fluent locale, identified by its lower-case language code (`en`, `cs`). Hosts map their own language type to it
  * (see [[AppI18n]]), so the kit never depends on a domain language enum.
  */
final case class Locale private (code: String) derives CanEqual

object Locale:
  def apply(code: String): Locale = new Locale(code.trim.toLowerCase.takeWhile(c => c != '-' && c != '_'))
