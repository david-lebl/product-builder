package mpbuilder.app

import zio.*
import mpbuilder.testkit.ZSpec
import mpbuilder.app.http.HttpConfig
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.platform.db.PostgresTestSupport
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontTranslators

import java.nio.file.Files

/** Verifies the production composition root: seeds ONLY catalog & pricing when empty, never demo users/orders. */
object ProdRuntimeSpec extends ZSpec:

  "PostgresRuntime.prod" - {
    "bootstraps catalog and pricing on an empty DB without seeding demo users or staff credentials".timeout(
      5.minutes
    ) in {
      for
        dbCfg   <- PostgresTestSupport.freshDatabaseConfig
        blobDir <- ZIO.succeed(Files.createTempDirectory("prod-blobs-"))
        cfg = ProdConfig(
          http = HttpConfig(host = "127.0.0.1", port = 0),
          db = dbCfg,
          blobs = BlobConfig(mode = BlobStorageMode.File(blobDir)),
          mail = MailConfig(ProdMailMode.Log),
          branding = BrandingSettings()
        )
        _ <- ZIO.scoped {
          for
            rt  <- PostgresRuntime.prod(cfg)
            cat <- rt.storefront.getCatalog
            bcCat = cat.categories(SampleCatalog.businessCardsId)
            cmd   = StorefrontTranslators.presetToConfigureCmd(
              ConfigurationId.unsafe("cfg-prod"),
              bcCat.id,
              bcCat.presets.head
            )
            quote <- rt.storefront.configureAndQuote(
              cmd,
              Currency.CZK,
              ManufacturingSpeed.Standard,
              None,
              None,
              Language.En
            )
            // Demo staff login must NOT exist in a production database
            demoStaff <- rt.backoffice
              .loginStaff(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
              .either
            // Demo customer login must NOT exist in a production database
            guest    <- rt.storefront.startSession
            demoCust <- rt.storefront
              .loginWithPassword(
                guest.token,
                EmailAddress.unsafe("jan@printshoppro.cz"),
                NonEmptyString.unsafe("demo1234")
              )
              .either
          yield
            assert(cat.categories.nonEmpty)
            assert(quote.pricing.effectiveQuote.netTotal.value > BigDecimal(0))
            assert(demoStaff.isLeft)
            assert(demoCust.isLeft)
        }
      yield ()
    }
  }
