package mpbuilder.app

import kyo.*
import kyo.test.*
import mpbuilder.api.server.{UploadRateLimit, UploadRateLimiter}
import mpbuilder.artwork.ArtworkStoragePolicy

class UploadLimitsSpec extends Test[Any]:

  "Upload limits" - {
    "the HTTP body limit derives from the policy's largest upload" in {
      for cfg <- AppConfig.load(Nil)
      yield assert(cfg.http.maxRequestBytes.toLong == ArtworkStoragePolicy.default.maxUploadRequestBytes)
    }

    "per-client and global budgets reset with the window; proxy headers are ignored unless trusted" in {
      var now = 0L
      val limiter = UploadRateLimiter(
        UploadRateLimit(perClientMaxRequests = 1, globalMaxRequests = 3, windowSeconds = 10, trustProxyHeaders = true),
        () => now,
      )
      val a      = HttpHeaders.empty.add("X-Forwarded-For", "1.1.1.1, 10.0.0.1")
      val b      = HttpHeaders.empty.add("X-Real-IP", "2.2.2.2")
      val first  = limiter.allow(a)
      val second = limiter.allow(a)
      val other  = limiter.allow(b)
      now = 10_000L
      val afterWindow = limiter.allow(a)
      val untrusted   = UploadRateLimiter(UploadRateLimit.default.copy(trustProxyHeaders = false))
      assert(first && !second && other && afterWindow)
      assert(limiter.clientKey(a).contains("1.1.1.1"))
      assert(untrusted.clientKey(a).isEmpty)
    }
  }
