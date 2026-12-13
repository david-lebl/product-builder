package mpbuilder.app

import mpbuilder.api.server.ApiServer.JsoniterBinaryCodec
import mpbuilder.app.http.{SystemRoutes, Throttles}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.backoffice.http.BackofficeRoutes
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.BlobStorage
import mpbuilder.storefront.http.StorefrontRoutes
import mpbuilder.testkit.ZSpec
import zio.*
import zio.http.codec.{BinaryCodecWithSchema, CodecConfig}
import zio.http.endpoint.Endpoint
import zio.schema.{Schema, StandardType}

import scala.collection.mutable

/** Every JSON body of every documented endpoint is read and written by its jsoniter codec. A route module missing a
  * `JsonValueCodec` (or the `ApiServer.given` import) still compiles — zio-http then falls back to its own codec built
  * from the `Schema` — so this spec is what catches it.
  */
object EndpointCodecsSpec extends ZSpec:

  /** The body codecs inside an endpoint, found by walking its codec trees (not into Schemas, which may be cyclic). */
  private def bodyCodecs(root: Any): List[BinaryCodecWithSchema[?]] =
    val found              = mutable.ListBuffer.empty[BinaryCodecWithSchema[?]]
    val seen               = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap[Any, java.lang.Boolean])
    def walk(x: Any): Unit = x match
      case null                          => ()
      case _ if !seen.add(x)             => ()
      case _: Schema[?]                  => ()
      case b: BinaryCodecWithSchema[?]   => found += b
      case m: scala.collection.Map[?, ?] => m.valuesIterator.foreach(walk)
      case i: Iterable[?]                => i.foreach(walk)
      case p: Product                    => p.productIterator.foreach(walk)
      case _                             => ()
    walk(root)
    found.toList

  /** The request, response and error bodies of `ep` (not zio-http's own codec-error answers). */
  private def bodies(ep: Endpoint[?, ?, ?, ?, ?]): List[BinaryCodecWithSchema[?]] =
    bodyCodecs(ep.input) ++ bodyCodecs(ep.output) ++ bodyCodecs(ep.error)

  /** Bodies that are not JSON: raw upload bytes (`ApiServer.octets`) and empty `204` answers. */
  private def isExempt(b: BinaryCodecWithSchema[?]): Boolean = b.schema match
    case Schema.Primitive(StandardType.BinaryType, _) => true
    case Schema.Primitive(StandardType.UnitType, _)   => true
    case _                                            => false

  private def offenders(endpoints: List[Endpoint[?, ?, ?, ?, ?]]): List[String] =
    for
      ep    <- endpoints
      codec <- bodies(ep)
      if !isExempt(codec) && !codec.codec(CodecConfig.defaultConfig).isInstanceOf[JsoniterBinaryCodec[?]]
    yield s"${ep.route}: ${codec.schema}".take(200)

  "endpoint bodies" - {
    "every documented endpoint encodes JSON with jsoniter" in {
      for
        rt    <- SampleShowcaseRuntime.make()
        blobs <- BlobStorage.inMemory
      yield
        val part      = ArtworkStoragePolicy.default.uploadPartSize
        val sf        = StorefrontRoutes(rt.storefront, Throttles.off.uploads, Throttles.off.guestSessions, part)
        val bo        = BackofficeRoutes(rt.backoffice, Throttles.off.uploads, part)
        val system    = new SystemRoutes(blobs, "memory", "test", ZIO.unit)
        val endpoints = sf.endpoints ++ bo.endpoints ++ system.endpoints
        val bad       = offenders(endpoints)
        assert(endpoints.size > 100)
        assert(endpoints.forall(ep => bodies(ep).nonEmpty))
        assert(bad.isEmpty, bad.mkString("\n"))
    }
  }
