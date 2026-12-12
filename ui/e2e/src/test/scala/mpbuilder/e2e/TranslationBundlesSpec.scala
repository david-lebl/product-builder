package mpbuilder.e2e

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.editor.i18n.EditorTranslations
import mpbuilder.ui.calculator.i18n.CalculatorTranslations
import mpbuilder.ui.configurator.i18n.ConfiguratorTranslations
import mpbuilder.ui.shared.i18n.{Languages, SharedTranslations}
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import mpbuilder.testkit.CESpec

/** Every UI library's Fluent bundle is complete in EN & CS, and every key has exactly one owner. */
class TranslationBundlesSpec extends CESpec:

  private val bundles: Seq[(String, Map[Locale, String])] = Seq(
    "shared"       -> SharedTranslations.bundles,
    "configurator" -> ConfiguratorTranslations.bundles,
    "storefront"   -> StorefrontTranslations.bundles,
    "calculator"   -> CalculatorTranslations.bundles,
    "backoffice"   -> AdminTranslations.bundles,
    "studio"       -> EditorTranslations.bundles
  )

  private val KeyLine = """^([a-z0-9][a-z0-9-]*)\s*=.*""".r

  private def keys(ftl: String): Seq[String] =
    ftl.linesIterator.collect { case KeyLine(key) => key }.toSeq

  "Fluent bundles" - {
    "define the same keys in EN and CS, without duplicates" in {
      bundles.foreach { case (name, b) =>
        val en = keys(b(Languages.enLocale))
        val cs = keys(b(Languages.csLocale))
        assert(en.nonEmpty, s"$name: empty EN bundle")
        assert(en.toSet == cs.toSet, s"$name: EN/CS differ in ${(en.toSet diff cs.toSet) ++ (cs.toSet diff en.toSet)}")
        assert(en.distinct.size == en.size, s"$name: duplicate EN keys ${en.diff(en.distinct)}")
      }
      succeed
    }

    "never define one key in two bundles (each key lives in the lowest library that uses it)" in {
      val owners = bundles.flatMap((name, b) => keys(b(Languages.enLocale)).map(_ -> name)).groupMap(_._1)(_._2)
      val shared = owners.filter(_._2.size > 1)
      assert(shared.isEmpty, s"keys defined by several bundles: $shared")
    }
  }
