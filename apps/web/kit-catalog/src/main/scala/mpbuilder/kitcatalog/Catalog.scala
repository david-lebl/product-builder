package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.ToastState
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.reactive.UiRuntime

/** The languages of the catalog's own copy. */
enum Lang(val code: String) derives CanEqual:
  case En extends Lang("en")
  case Cs extends Lang("cs")

object Lang:
  def fromCode(raw: String): Lang = if raw.trim.toLowerCase.startsWith("cs") then Cs else En

  def locale(lang: Lang): Locale = Locale(lang.code)

type I18n = AppI18n[Lang]

/** One page section of the catalog. Add a section by writing an object extending this and listing it in [[Sections]].
  *
  * Copy lives in [[CatalogTranslations]]: the section's title is the key `section-<id>`, its intro `section-<id>-intro`.
  * Element ids inside a section start with `catalog-<id>-`.
  */
trait CatalogSection:

  /** Anchor of the section (`#inputs`). */
  def id: String

  def icon: Icon

  /** The live demos, built once when the page mounts. */
  def demos(using I18n): Seq[HtmlElement]

  final def view(using i18n: I18n): HtmlElement =
    sectionTag(
      idAttr := id,
      cls    := "kc-section",
      div(
        cls := "kc-section-head",
        h2(cls := "kc-section-title", child.text <-- i18n.t(s"section-$id")),
        p(cls  := "kc-section-intro", child.text <-- i18n.t(s"section-$id-intro"))
      ),
      demos
    )

/** The toasts of the whole page; [[CatalogApp]] mounts their stack once, any demo may show into it. */
object CatalogToasts:
  lazy val state: ToastState = UiRuntime.runNow(ToastState.init())

/** Every section of the catalog, in page order. */
object Sections:

  val all: List[CatalogSection] =
    List(
      InputsSection,
      ChoicesSection,
      ButtonsSection,
      FormsSection,
      OverlaysSection,
      FeedbackSection,
      ComponentsSection,
      IconsSection
    )
