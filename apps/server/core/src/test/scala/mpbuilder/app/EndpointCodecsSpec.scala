package mpbuilder.app

import io.circe.syntax.*
import mpbuilder.app.http.{ApiHttpServer, SystemRoutes, Throttles}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.backoffice.http.BackofficeRoutes
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.BlobStorage
import mpbuilder.storefront.http.StorefrontRoutes
import mpbuilder.testkit.ZSpec
import sttp.apispec.openapi.circe.*
import zio.*

/** Verifies that all shared Tapir endpoints (Storefront, Backoffice, System) are registered
  * and produce a complete OpenAPI document.
  */
object EndpointCodecsSpec extends ZSpec:

  "Tapir endpoints & OpenAPI" - {
    "all Storefront, Backoffice and System endpoints generate a valid OpenAPI document" in {
      for
        rt    <- SampleShowcaseRuntime.make()
        blobs <- BlobStorage.inMemory
      yield
        val part      = ArtworkStoragePolicy.default.uploadPartSize
        val sf        = StorefrontRoutes(rt.storefront, Throttles.off.uploads, Throttles.off.guestSessions, part)
        val bo        = BackofficeRoutes(rt.backoffice, Throttles.off.uploads, part)
        val system    = new SystemRoutes(blobs, "memory", "test", ZIO.unit)
        val endpoints = sf.endpoints ++ bo.endpoints ++ system.endpoints
        val doc       = ApiHttpServer.openApiDocument(endpoints)
        val json      = doc.asJson.noSpaces
        assert(endpoints.size > 100)
        assert(doc.paths.pathItems.contains("/api/v1/storefront/catalog"))
        assert(doc.paths.pathItems.contains("/api/v1/storefront/designs/assets/{assetId}"))
        assert(doc.paths.pathItems.contains("/api/v1/admin/orders/search"))
        assert(doc.paths.pathItems.contains("/api/v1/admin/production-outputs/{outputId}/files/{role}"))
        assert(doc.paths.pathItems.contains("/healthz"))
        assert(doc.paths.pathItems.contains("/readyz"))
        assert(json.contains(ApiHttpServer.ApiTitle))
    }
  }
