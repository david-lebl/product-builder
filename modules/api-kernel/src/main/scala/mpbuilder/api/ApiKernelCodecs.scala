package mpbuilder.api

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import com.github.plokhotnyuk.jsoniter_scala.macros.{CodecMakerConfig, JsonCodecMaker}
import mpbuilder.json.JsonSupport.*

/** Codecs shared by every BFF contract: all domain codecs plus the kernel's own wire types. */
object ApiKernelCodecs:
  export mpbuilder.json.DomainCodecs.given

  given JsonValueCodec[HealthStatus]       = derived
  given JsonValueCodec[BeginUploadRequest] = derived

  /** Flat objects tagged by `kind` (`parts` / `single`, `partStored` / `complete`). */
  given JsonValueCodec[UploadInstruction] = JsonCodecMaker.make(
    CodecMakerConfig
      .withDiscriminatorFieldName(Some("kind"))
      .withRequireDiscriminatorFirst(false)
      .withAdtLeafClassNameMapper(n =>
        JsonCodecMaker.simpleClassName(n) match
          case "Parts"  => "parts"
          case "Single" => "single"
          case other    => other
      )
  )

  given JsonValueCodec[UploadReceipt] = JsonCodecMaker.make(
    CodecMakerConfig
      .withDiscriminatorFieldName(Some("kind"))
      .withRequireDiscriminatorFirst(false)
      .withAdtLeafClassNameMapper(n =>
        JsonCodecMaker.simpleClassName(n) match
          case "PartStored" => "partStored"
          case "Complete"   => "complete"
          case other        => other
      )
  )

  given apiErrorCodec[E](using JsonValueCodec[E]): JsonValueCodec[ApiError[E]] =
    JsonCodecMaker.make(CodecMakerConfig.withRequireDiscriminatorFirst(false))
