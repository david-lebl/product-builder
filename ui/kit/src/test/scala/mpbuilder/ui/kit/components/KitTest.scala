package mpbuilder.ui.kit.components

import kyo.*
import kyo.test.*
import mpbuilder.ui.kit.i18n.AppI18n

/** Renders kit components to HTML in English or Czech. */
trait KitTest extends Test[Any]:

  private val bundles: Dict[Locale, String] =
    Dict(Locale("en") -> "taken = Already used by { $who }\n", Locale("cs") -> "taken = Už používá { $who }\n")

  protected def initI18n: AppI18n[Locale] < Sync = AppI18n.init(bundles, Locale("en"), identity[Locale])

  protected def html(ui: UI)(using i18n: AppI18n[?]): String < Async =
    I18n.let(i18n.handle)(UI.runRender(ui).take(1).run.map(_.headMaybe.getOrElse("")))

  /** The opening tag of the element with this id. */
  protected def tag(html: String, id: String): String =
    s"""<[^>]* id="$id"[^>]*>""".r.findFirstIn(html).getOrElse(s"no element with id $id")
