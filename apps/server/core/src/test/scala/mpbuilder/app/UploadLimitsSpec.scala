package mpbuilder.app

import mpbuilder.api.server.{RateLimit, RateLimiter}
import mpbuilder.app.http.ApiHttpServer
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.testkit.OxSpec
import sttp.model.Header

class UploadLimitsSpec extends OxSpec:

  "Upload limits" - {
    "the HTTP body limit is one upload part plus headroom, far below the largest file" in {
      val policy = ArtworkStoragePolicy.default
      val limit  = ApiHttpServer.maxRequestBytes(policy).toLong
      assert(limit == (policy.uploadPartSize + ApiHttpServer.RequestHeadroom).toBytes)
      assert(limit < policy.b2b.maxFileBytes.toBytes / 5)
    }

    "per-client and global budgets reset with the window; proxy headers are ignored unless trusted" in {
      var now     = 0L
      val limiter = RateLimiter(
        RateLimit(perClientMaxRequests = 1, globalMaxRequests = 3, windowSeconds = 10, trustProxyHeaders = true),
        () => now
      )
      val a      = List(Header("X-Forwarded-For", "1.1.1.1, 10.0.0.1"))
      val b      = List(Header("X-Real-IP", "2.2.2.2"))
      val first  = limiter.allow(a)
      val second = limiter.allow(a)
      val other  = limiter.allow(b)
      now = 10_000L
      val afterWindow = limiter.allow(a)
      val untrusted   = RateLimiter(RateLimit.uploads.copy(trustProxyHeaders = false))
      assert(first && !second && other && afterWindow)
      assert(limiter.clientKey(a).contains("1.1.1.1"))
      assert(untrusted.clientKey(a).isEmpty)
    }
  }
