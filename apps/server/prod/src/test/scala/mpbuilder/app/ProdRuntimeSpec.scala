package mpbuilder.app

import mpbuilder.app.http.HttpConfig
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.db.PostgresTestSupport
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontTranslators
import mpbuilder.testkit.OxSpec
import ox.supervised

import java.nio.file.Files
import scala.concurrent.duration.*

/** Verifies the production composition root: seeds ONLY catalog & pricing when empty, never demo users/orders. */
class ProdRuntimeSpec extends OxSpec:

  "PostgresRuntime.prod" - {
    "bootstraps catalog and pricing on an empty DB without seeding demo users or staff credentials".timeout(
      5.minutes
    ) in {
      val dbCfg   = PostgresTestSupport.freshDatabaseConfig()
      val blobDir = Files.createTempDirectory("prod-blobs-")
      val cfg     = ProdConfig(
        http = HttpConfig(host = "127.0.0.1", port = 0),
        db = dbCfg,
        blobs = BlobConfig(mode = BlobStorageMode.File(blobDir)),
        mail = MailConfig(ProdMailMode.Log),
        branding = BrandingSettings()
      )
      supervised {
        val rt    = PostgresRuntime.prod(cfg).orDieAny
        val cat   = rt.storefront.getCatalog
        val bcCat = cat.categories(SampleCatalog.businessCardsId)
        val cmd   = StorefrontTranslators.presetToConfigureCmd(
          ConfigurationId.unsafe("cfg-prod"),
          bcCat.id,
          bcCat.presets.head
        )
        val quote = rt.storefront
          .configureAndQuote(
            cmd,
            Currency.CZK,
            ManufacturingSpeed.Standard,
            None,
            None,
            Language.En
          )
          .orDieAny
        // Demo staff login must NOT exist in a production database
        val demoStaff = rt.backoffice
          .loginStaff(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
        // Demo customer login must NOT exist in a production database
        val guest    = rt.storefront.startSession
        val demoCust = rt.storefront
          .loginWithPassword(
            guest.token,
            EmailAddress.unsafe("jan@printshoppro.cz"),
            NonEmptyString.unsafe("demo1234")
          )
        assert(cat.categories.nonEmpty)
        assert(quote.pricing.effectiveQuote.netTotal.value > BigDecimal(0))
        assert(demoStaff.isLeft)
        assert(demoCust.isLeft)
      }
    }
  }
