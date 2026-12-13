package mpbuilder.api

import io.circe.*
import io.circe.derivation.{Configuration, ConfiguredCodec}
import mpbuilder.json.JsonSupport

/** Codecs shared by every BFF contract: all domain codecs plus the kernel's own wire types. */
object ApiKernelCodecs:
  export mpbuilder.json.DomainCodecs.given

  given Codec[HealthStatus]       = ConfiguredCodec.derived
  given Codec[BeginUploadRequest] = ConfiguredCodec.derived

  /** Flat objects tagged by `kind`. */
  private def tagged(names: (String, String)*): Configuration =
    val byCase = names.toMap
    JsonSupport.given_Configuration.withDiscriminator("kind").withTransformConstructorNames(n => byCase.getOrElse(n, n))

  given Codec[UploadInstruction] =
    ConfiguredCodec.derived(using tagged("Parts" -> "parts", "Single" -> "single"))
  given Codec[UploadReceipt] =
    ConfiguredCodec.derived(using tagged("PartStored" -> "partStored", "Complete" -> "complete"))
  given apiErrorCodec[E: Encoder: Decoder]: Codec[ApiError[E]] = ConfiguredCodec.derived
