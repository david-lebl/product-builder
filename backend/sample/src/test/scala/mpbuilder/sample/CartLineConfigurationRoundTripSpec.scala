package mpbuilder.sample

import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontTranslators
import kyo.*
import kyo.test.*
import ShowcaseTestEnv.*

/** A frozen cart-line product must translate back into a configuration that reproduces it exactly, otherwise
  * "Edit" / "Copy as alternative" in the cart would silently change what the customer ordered.
  */
class CartLineConfigurationRoundTripSpec extends Test[Any]:

  "CartLineConfigurationRoundTripSpec" - {
    "every sample preset survives snapshot → configuration → snapshot unchanged" in {
      for
        catalog <- Env.use[CatalogService](_.getCatalog)
        pairs <- Effects.traverse(catalog.categories.values.toList.sortBy(_.id.value)) { cat =>
                   Effects.traverse(cat.presets) { preset =>
                     val cmd = StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-a"), cat.id, preset)
                     for
                       first   <- Env.use[CatalogService](_.configure(cmd))
                       snapshot = StorefrontTranslators.toProductSnapshot(first.product)
                       back     = StorefrontTranslators.toConfigureCmd(
                                    ConfigurationId.unsafe("cfg-b"),
                                    snapshot,
                                    first.product.specs.quantity,
                                    first.product.specs.versionCount,
                                  )
                       second  <- Env.use[CatalogService](_.configure(back))
                     yield (preset.id, snapshot, StorefrontTranslators.toProductSnapshot(second.product))
                   }
                 }
        flat = pairs.flatten
      yield
        assert(flat.size >= 20)
        flat.foreach { case (presetId, original, reopened) =>
          assert(original == reopened, s"preset ${presetId.value} changed when re-opened")
        }
        succeed
    }.provideCatalog

    "ink keeps CMYK and spot colours apart even though both notate as 4" in {
      val pms4 = InkConfiguration(SideInk.pms(4), SideInk.blank)
      val cmyk = InkConfiguration.cmyk4_0
      val snapPms  = StorefrontTranslators.toInkSnapshot(pms4)
      val snapCmyk = StorefrontTranslators.toInkSnapshot(cmyk)
      assert(snapPms.notation == "4/0" && snapCmyk.notation == "4/0")
      assert(StorefrontTranslators.fromInkSnapshot(snapPms) == pms4)
      assert(StorefrontTranslators.fromInkSnapshot(snapCmyk) == cmyk)
      val special = InkConfiguration(SideInk.cmykWhite, SideInk(ProcessInk.CMYK, specialInks = Set(SpecialInk.MetallicGold)))
      assert(StorefrontTranslators.toInkSnapshot(special).notation == special.notation)
      assert(StorefrontTranslators.fromInkSnapshot(StorefrontTranslators.toInkSnapshot(special)) == special)
    }
  }
